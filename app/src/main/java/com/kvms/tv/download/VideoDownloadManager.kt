package com.kvms.tv.download

import android.content.Context
import com.kvms.tv.api.ApiClient
import com.kvms.tv.model.Episode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.Collections
import java.util.concurrent.TimeUnit

object VideoDownloadManager {

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val IEND = byteArrayOf(0x49, 0x45, 0x4E, 0x44)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runningIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun enqueue(
        context: Context,
        playId: String,
        title: String,
        cover: String,
        episode: Episode
    ): DownloadItem {
        val appContext = context.applicationContext
        val store = DownloadStore(appContext)
        val id = DownloadItem.id(playId, episode.n)
        val existing = store.get(id)
        if (existing?.status == DownloadItem.STATUS_COMPLETED && File(existing.filePath).exists()) {
            return existing
        }

        val file = File(downloadDir(appContext), "${safeFileName("$title-第${episode.n}集")}.ts")
        val item = DownloadItem(
            id = id,
            playId = playId,
            title = title,
            cover = cover,
            episodeNumber = episode.n,
            dataId = episode.dataid,
            episodePlayId = episode.playId,
            filePath = file.absolutePath,
            status = DownloadItem.STATUS_QUEUED,
            progress = 0,
            totalSegments = existing?.totalSegments ?: 0,
            downloadedSegments = 0,
            error = "",
            updatedAt = System.currentTimeMillis()
        )
        store.upsert(item)
        start(appContext, item.id)
        return item
    }

    fun start(context: Context, id: String) {
        val appContext = context.applicationContext
        if (!runningIds.add(id)) return
        scope.launch {
            try {
                download(appContext, id)
            } finally {
                runningIds.remove(id)
            }
        }
    }

    private suspend fun download(context: Context, id: String) {
        val store = DownloadStore(context)
        val item = store.get(id) ?: return
        val outputFile = File(item.filePath)
        val tempFile = File(outputFile.parentFile, "${outputFile.name}.part")
        try {
            outputFile.parentFile?.mkdirs()
            store.upsert(
                item.copy(
                    status = DownloadItem.STATUS_DOWNLOADING,
                    progress = 0,
                    downloadedSegments = 0,
                    error = "",
                    updatedAt = System.currentTimeMillis()
                )
            )

            val playResult = ApiClient.play(item.dataId, item.episodePlayId)
            val mediaUrl = playResult.qualities.firstOrNull()?.url
                ?: throw IllegalStateException("无可下载播放源")
            val playlistText = fetchBytes(mediaUrl).toString(Charsets.UTF_8)
            val segments = parseSegments(mediaUrl, playlistText)
            if (segments.isEmpty()) throw IllegalStateException("未解析到下载分片")

            withContext(Dispatchers.IO) {
                FileOutputStream(tempFile, false).use { output ->
                    segments.forEachIndexed { index, segmentUrl ->
                        val segmentBytes = stripPngHeader(fetchBytes(segmentUrl))
                        output.write(segmentBytes)
                        val downloaded = index + 1
                        val progress = (downloaded * 100 / segments.size).coerceIn(0, 100)
                        store.update(id) {
                            it.copy(
                                status = DownloadItem.STATUS_DOWNLOADING,
                                progress = progress,
                                totalSegments = segments.size,
                                downloadedSegments = downloaded,
                                updatedAt = System.currentTimeMillis()
                            )
                        }
                    }
                }
                if (outputFile.exists()) outputFile.delete()
                if (!tempFile.renameTo(outputFile)) {
                    tempFile.copyTo(outputFile, overwrite = true)
                    tempFile.delete()
                }
            }

            store.update(id) {
                it.copy(
                    status = DownloadItem.STATUS_COMPLETED,
                    progress = 100,
                    totalSegments = segments.size,
                    downloadedSegments = segments.size,
                    error = "",
                    updatedAt = System.currentTimeMillis()
                )
            }
        } catch (e: Exception) {
            tempFile.delete()
            store.update(id) {
                it.copy(
                    status = DownloadItem.STATUS_FAILED,
                    error = e.message ?: e.javaClass.simpleName,
                    updatedAt = System.currentTimeMillis()
                )
            }
        }
    }

    private fun fetchBytes(url: String): ByteArray {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}: $url")
            }
            return response.body?.bytes() ?: ByteArray(0)
        }
    }

    private fun parseSegments(playlistUrl: String, playlistText: String): List<String> {
        return playlistText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { segment -> resolveUrl(playlistUrl, segment) }
            .toList()
    }

    private fun resolveUrl(baseUrl: String, url: String): String {
        return try {
            URI(baseUrl).resolve(url).toString()
        } catch (_: Exception) {
            url
        }
    }

    private fun stripPngHeader(data: ByteArray): ByteArray {
        if (!startsWithPngSignature(data)) return data
        val iendIndex = indexOfIend(data)
        return if (iendIndex >= 0) data.copyOfRange(iendIndex + 8, data.size) else data
    }

    private fun startsWithPngSignature(data: ByteArray): Boolean {
        if (data.size < PNG_SIG.size) return false
        for (i in PNG_SIG.indices) {
            if (data[i] != PNG_SIG[i]) return false
        }
        return true
    }

    private fun indexOfIend(data: ByteArray): Int {
        for (i in 8 until data.size - 7) {
            if (data[i] == IEND[0] && data[i + 1] == IEND[1] &&
                data[i + 2] == IEND[2] && data[i + 3] == IEND[3]) {
                return i
            }
        }
        return -1
    }

    private fun downloadDir(context: Context): File {
        return File(context.getExternalFilesDir(null) ?: context.filesDir, "downloads")
    }

    private fun safeFileName(name: String): String {
        return name.replace(Regex("""[\\/:*?"<>|]"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .ifEmpty { "video" }
    }
}
