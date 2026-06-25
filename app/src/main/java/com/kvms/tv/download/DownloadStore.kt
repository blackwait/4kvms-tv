package com.kvms.tv.download

import android.content.Context
import org.json.JSONArray
import java.io.File

class DownloadStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun list(): List<DownloadItem> {
        val array = JSONArray(prefs.getString(KEY_ITEMS, "[]") ?: "[]")
        val items = mutableListOf<DownloadItem>()
        for (i in 0 until array.length()) {
            items.add(DownloadItem.fromJson(array.optJSONObject(i) ?: continue))
        }
        return items.sortedByDescending { it.updatedAt }
    }

    @Synchronized
    fun get(id: String): DownloadItem? = list().firstOrNull { it.id == id }

    @Synchronized
    fun upsert(item: DownloadItem) {
        val items = list().filterNot { it.id == item.id }.toMutableList()
        items.add(0, item)
        save(items)
    }

    @Synchronized
    fun update(id: String, transform: (DownloadItem) -> DownloadItem) {
        val item = get(id) ?: return
        upsert(transform(item))
    }

    @Synchronized
    fun delete(id: String) {
        val item = get(id) ?: return
        // 物理删除文件
        try {
            val file = File(item.filePath)
            if (file.exists()) file.delete()
        } catch (_: Exception) {}
        // 从存储中移除
        val items = list().filterNot { it.id == id }
        save(items)
    }

    @Synchronized
    fun deleteByPlayId(playId: String) {
        val toDelete = list().filter { it.playId == playId }
        toDelete.forEach { item ->
            try {
                val file = File(item.filePath)
                if (file.exists()) file.delete()
            } catch (_: Exception) {}
        }
        val items = list().filterNot { it.playId == playId }
        save(items)
    }

    fun groupedByVideo(): List<VideoGroup> {
        val items = list()
        return items.groupBy { it.playId }
            .map { (playId, eps) ->
                val title = eps.firstOrNull()?.title ?: "未知"
                val cover = eps.firstOrNull()?.cover ?: ""
                val totalSize = eps.filter { it.status == DownloadItem.STATUS_COMPLETED }
                    .sumOf { try { File(it.filePath).length() } catch (_: Exception) { 0L } }
                VideoGroup(
                    playId = playId,
                    title = title,
                    cover = cover,
                    episodes = eps.sortedBy { it.episodeNumber },
                    totalSizeBytes = totalSize
                )
            }
            .sortedByDescending { it.episodes.maxOfOrNull { ep -> ep.updatedAt } ?: 0L }
    }

    private fun save(items: List<DownloadItem>) {
        val array = JSONArray()
        items.forEach { array.put(it.toJson()) }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "downloads"
        private const val KEY_ITEMS = "items"
    }
}

data class VideoGroup(
    val playId: String,
    val title: String,
    val cover: String,
    val episodes: List<DownloadItem>,
    val totalSizeBytes: Long
) {
    val completedCount: Int get() = episodes.count { it.status == DownloadItem.STATUS_COMPLETED }
    val totalCount: Int get() = episodes.size
    val totalSizeMB: String get() = "%.1f".format(totalSizeBytes / 1024f / 1024f)
}
