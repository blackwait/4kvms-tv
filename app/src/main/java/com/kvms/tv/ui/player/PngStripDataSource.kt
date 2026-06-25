package com.kvms.tv.ui.player

import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * HLS 分片数据源：4kvms 的分片是 1x1 PNG 头 + IEND 之后的 MPEG-TS 数据。
 * 分片 range/seek 时也从资源起点进入剥离流程，避免绕过 TS 起始上下文。
 */
class PngStripDataSource(userAgent: String) : BaseDataSource(true) {

    private val httpFactory = DefaultHttpDataSource.Factory()
        .setUserAgent(userAgent)
        .setConnectTimeoutMs(15000)
        .setReadTimeoutMs(20000)
        .setAllowCrossProtocolRedirects(true)

    private val http = httpFactory.createDataSource()

    private var pendingBytes = ByteArray(0)
    private var pendingPosition = 0
    private var uri: android.net.Uri? = null
    private var opened = false
    private var bytesRemaining = C.LENGTH_UNSET.toLong()

    companion object {
        private const val MAX_PNG_HEADER_SCAN_BYTES = 64 * 1024
        private const val MAX_H264_CONFIG_SCAN_BYTES = 128 * 1024
        private const val TS_PACKET_SIZE = 188
        private const val H264_STREAM_TYPE = 0x1B
        private val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        private val IEND = byteArrayOf(0x49, 0x45, 0x4E, 0x44)
        private val payloadOffsetCache = ConcurrentHashMap<String, Long>()
        private val segmentPlaylistCache = ConcurrentHashMap<String, String>()
        private val playlistH264ConfigCache = ConcurrentHashMap<String, ByteArray>()
        private val h264ConfigInjectionBudget = AtomicInteger(0)

        fun requestH264ConfigInjection(segmentBudget: Int = 3) {
            h264ConfigInjectionBudget.set(segmentBudget.coerceAtLeast(1))
        }

        private fun startsWithPngSignature(data: ByteArray, length: Int): Boolean {
            if (length < PNG_SIG.size) return false
            for (i in PNG_SIG.indices) {
                if (data[i] != PNG_SIG[i]) return false
            }
            return true
        }

        private fun indexOfIend(data: ByteArray, length: Int = data.size): Int {
            for (i in 8 until length - 7) {
                if (data[i] == IEND[0] && data[i+1] == IEND[1] &&
                    data[i+2] == IEND[2] && data[i+3] == IEND[3]) {
                    return i
                }
            }
            return -1
        }
    }

    private data class H264VideoStart(
        val packetOffset: Int,
        val pid: Int,
        val continuityCounter: Int,
        val pesHeader: ByteArray,
        val esPrefix: ByteArray,
        val hasConfigBeforeIdr: Boolean,
        val configBeforeIdr: ByteArray?
    )

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        return try {
            val logicalPosition = dataSpec.position
            val isBoundedRange = dataSpec.length != C.LENGTH_UNSET.toLong()
            val shouldReadFromStart = shouldReadSegmentFromStart(dataSpec)
            val shouldOpenAtPayload = !shouldReadFromStart && (logicalPosition > 0 || isBoundedRange)
            val payloadOffset = if (shouldOpenAtPayload) {
                probePngPayloadOffset(dataSpec)
            } else {
                0L
            }
            val httpDataSpec = dataSpec.buildUpon()
                .setPosition(if (shouldReadFromStart) 0L else logicalPosition + payloadOffset)
                .setLength(if (shouldReadFromStart) C.LENGTH_UNSET.toLong() else dataSpec.length)
                .build()
            val rawLength = http.open(httpDataSpec)
            uri = http.uri
            opened = true
            transferStarted(dataSpec)

            if (shouldNormalizeHlsPlaylist(dataSpec)) {
                pendingBytes = normalizeHlsPlaylist(dataSpec, readAllFromHttp())
                pendingPosition = 0
                bytesRemaining = pendingBytes.size.toLong()
                payloadOffsetCache[dataSpec.uri.toString()] = 0L
                return bytesRemaining
            }

            val strippedHeaderBytes = if (!shouldOpenAtPayload) {
                readAndStripPngHeader(dataSpec)
            } else {
                0L
            }
            val injectedBytes = if (!shouldOpenAtPayload && logicalPosition == 0L) {
                cacheOrInjectH264Config(dataSpec)
            } else {
                0L
            }
            val skippedBytes = if (shouldReadFromStart) skipLogicalBytes(logicalPosition) else logicalPosition
            val calculatedRemaining = if (rawLength != C.LENGTH_UNSET.toLong()) {
                (rawLength - strippedHeaderBytes - skippedBytes + injectedBytes).coerceAtLeast(0L)
            } else {
                C.LENGTH_UNSET.toLong()
            }
            bytesRemaining = when {
                isBoundedRange -> {
                    val requestedLength = dataSpec.length + injectedBytes
                    if (shouldReadFromStart && calculatedRemaining != C.LENGTH_UNSET.toLong()) {
                        minOf(requestedLength, calculatedRemaining)
                    } else {
                        requestedLength
                    }
                }
                shouldOpenAtPayload -> rawLength
                calculatedRemaining != C.LENGTH_UNSET.toLong() -> calculatedRemaining
                else -> C.LENGTH_UNSET.toLong()
            }
            bytesRemaining
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (bytesRemaining == 0L) return -1
        val allowedLength = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(length.toLong(), bytesRemaining).toInt()
        }
        val pendingRemaining = pendingBytes.size - pendingPosition
        if (pendingRemaining > 0) {
            val bytesToRead = minOf(allowedLength, pendingRemaining)
            System.arraycopy(pendingBytes, pendingPosition, buffer, offset, bytesToRead)
            pendingPosition += bytesToRead
            decreaseBytesRemaining(bytesToRead)
            bytesTransferred(bytesToRead)
            return bytesToRead
        }

        val bytesRead = http.read(buffer, offset, allowedLength)
        if (bytesRead > 0) {
            decreaseBytesRemaining(bytesRead)
            bytesTransferred(bytesRead)
        }
        return bytesRead
    }

    override fun getUri() = uri

    override fun close() {
        try { http.close() } catch (_: Exception) {}
        if (opened) {
            opened = false
            transferEnded()
        }
        pendingBytes = ByteArray(0)
        pendingPosition = 0
        bytesRemaining = C.LENGTH_UNSET.toLong()
    }

    private fun readAndStripPngHeader(dataSpec: DataSpec): Long {
        val firstBytes = readFromHttp(PNG_SIG.size)
        if (!startsWithPngSignature(firstBytes, firstBytes.size)) {
            payloadOffsetCache[dataSpec.uri.toString()] = 0L
            pendingBytes = firstBytes
            pendingPosition = 0
            return 0L
        }

        val headerBuffer = ByteArrayOutputStream()
        headerBuffer.write(firstBytes)
        while (headerBuffer.size() < MAX_PNG_HEADER_SCAN_BYTES) {
            val currentBytes = headerBuffer.toByteArray()
            val iendIndex = indexOfIend(currentBytes)
            if (iendIndex >= 0) {
                val payloadStart = iendIndex + 8
                payloadOffsetCache[dataSpec.uri.toString()] = payloadStart.toLong()
                pendingBytes = currentBytes.copyOfRange(payloadStart, currentBytes.size)
                pendingPosition = 0
                return payloadStart.toLong()
            }

            val chunk = readFromHttp(4096)
            if (chunk.isEmpty()) break
            headerBuffer.write(chunk)
        }

        // 找不到 IEND 时按原始数据返回，避免误删合法内容。
        payloadOffsetCache[dataSpec.uri.toString()] = 0L
        pendingBytes = headerBuffer.toByteArray()
        pendingPosition = 0
        return 0L
    }

    private fun readFromHttp(maxLength: Int): ByteArray {
        val buffer = ByteArray(maxLength)
        val bytesRead = http.read(buffer, 0, buffer.size)
        return if (bytesRead <= 0) ByteArray(0) else buffer.copyOf(bytesRead)
    }

    private fun readAllFromHttp(): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val bytesRead = http.read(buffer, 0, buffer.size)
            if (bytesRead <= 0) break
            output.write(buffer, 0, bytesRead)
        }
        return output.toByteArray()
    }

    private fun decreaseBytesRemaining(bytesRead: Int) {
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining = (bytesRemaining - bytesRead).coerceAtLeast(0L)
        }
    }

    private fun skipLogicalBytes(bytesToSkip: Long): Long {
        var skippedBytes = 0L
        val pendingRemaining = pendingBytes.size - pendingPosition
        if (pendingRemaining > 0) {
            val skipFromPending = minOf(bytesToSkip, pendingRemaining.toLong()).toInt()
            pendingPosition += skipFromPending
            skippedBytes += skipFromPending
        }

        val discardBuffer = ByteArray(16 * 1024)
        while (skippedBytes < bytesToSkip) {
            val needBytes = minOf(discardBuffer.size.toLong(), bytesToSkip - skippedBytes).toInt()
            val bytesRead = http.read(discardBuffer, 0, needBytes)
            if (bytesRead <= 0) break
            skippedBytes += bytesRead
        }
        return skippedBytes
    }

    private fun shouldReadSegmentFromStart(dataSpec: DataSpec): Boolean {
        if (dataSpec.position <= 0L && dataSpec.length == C.LENGTH_UNSET.toLong()) return false
        val uriText = dataSpec.uri.toString()
        return isLikelyHlsMediaSegment(uriText) || segmentPlaylistCache.containsKey(uriText)
    }

    private fun isLikelyHlsMediaSegment(uriText: String): Boolean {
        val lower = uriText.lowercase()
        if (lower.contains(".m3u8") || lower.contains("/m3u8/")) return false
        return lower.contains("/ets/") ||
            lower.endsWith(".ts") ||
            lower.endsWith(".png") ||
            segmentPlaylistCache.containsKey(uriText)
    }

    private fun shouldNormalizeHlsPlaylist(dataSpec: DataSpec): Boolean {
        if (dataSpec.position != 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) return false
        val uriText = dataSpec.uri.toString().lowercase()
        return uriText.contains(".m3u8") || uriText.contains("/m3u8/")
    }

    private fun normalizeHlsPlaylist(dataSpec: DataSpec, data: ByteArray): ByteArray {
        val text = data.toString(Charsets.UTF_8)
        if (!text.trimStart().startsWith("#EXTM3U") || !text.contains("#EXTINF")) return data
        if (text.contains("#EXT-X-STREAM-INF")) return data
        cachePlaylistSegments(dataSpec.uri.toString(), text)

        var normalized = text.replace("\r\n", "\n")
        if (!normalized.contains("#EXT-X-PLAYLIST-TYPE")) {
            normalized = normalized.replaceFirst("#EXTM3U\n", "#EXTM3U\n#EXT-X-PLAYLIST-TYPE:VOD\n")
        }
        if (!normalized.contains("#EXT-X-ENDLIST")) {
            normalized = normalized.trimEnd() + "\n#EXT-X-ENDLIST\n"
        }
        return normalized.toByteArray(Charsets.UTF_8)
    }

    private fun cachePlaylistSegments(playlistUri: String, text: String) {
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .forEach { segment ->
                segmentPlaylistCache[resolvePlaylistUri(playlistUri, segment)] = playlistUri
            }
    }

    private fun resolvePlaylistUri(playlistUri: String, segmentUri: String): String {
        return try {
            URI(playlistUri).resolve(segmentUri).toString()
        } catch (_: Exception) {
            segmentUri
        }
    }

    private fun cacheOrInjectH264Config(dataSpec: DataSpec): Long {
        val videoStart = findFirstH264VideoStart(pendingBytes) ?: return 0L
        val playlistKey = segmentPlaylistCache[dataSpec.uri.toString()] ?: return 0L

        videoStart.configBeforeIdr?.let {
            playlistH264ConfigCache[playlistKey] = it
            return 0L
        }
        if (videoStart.hasConfigBeforeIdr || h264ConfigInjectionBudget.get() <= 0) return 0L

        val cachedConfig = playlistH264ConfigCache[playlistKey] ?: return 0L
        val configPacket = buildH264ConfigPacket(videoStart, cachedConfig) ?: return 0L
        pendingBytes = insertBytes(pendingBytes, videoStart.packetOffset, configPacket)
        h264ConfigInjectionBudget.decrementAndGet()
        return configPacket.size.toLong()
    }

    private fun findFirstH264VideoStart(data: ByteArray): H264VideoStart? {
        if (data.size < TS_PACKET_SIZE || data[0] != 0x47.toByte()) return null
        var pmtPid: Int? = null
        var videoPid: Int? = null
        var offset = 0

        while (offset + TS_PACKET_SIZE <= data.size) {
            if (data[offset] != 0x47.toByte()) return null
            val pid = (((data[offset + 1].toInt() and 0x1F) shl 8) or
                (data[offset + 2].toInt() and 0xFF))
            val payloadUnitStart = (data[offset + 1].toInt() and 0x40) != 0
            val payloadStart = getTsPayloadStart(data, offset)
            if (payloadStart >= 0) {
                when {
                    pid == 0 && payloadUnitStart -> pmtPid = parsePatForPmtPid(data, payloadStart)
                    pmtPid != null && pid == pmtPid && payloadUnitStart -> {
                        videoPid = parsePmtForVideoPid(data, payloadStart)
                    }
                    videoPid != null && pid == videoPid && payloadUnitStart -> {
                        return parseH264VideoStart(data, offset, payloadStart, pid)
                    }
                }
            }
            offset += TS_PACKET_SIZE
        }
        return null
    }

    private fun getTsPayloadStart(data: ByteArray, packetOffset: Int): Int {
        val adaptationFieldControl = (data[packetOffset + 3].toInt() shr 4) and 0x03
        if (adaptationFieldControl == 0 || adaptationFieldControl == 2) return -1
        var payloadStart = packetOffset + 4
        if (adaptationFieldControl == 3) {
            if (payloadStart >= data.size) return -1
            payloadStart += 1 + (data[payloadStart].toInt() and 0xFF)
        }
        return if (payloadStart < packetOffset + TS_PACKET_SIZE && payloadStart < data.size) payloadStart else -1
    }

    private fun parsePatForPmtPid(data: ByteArray, payloadStart: Int): Int? {
        if (payloadStart >= data.size) return null
        val sectionStart = payloadStart + 1 + (data[payloadStart].toInt() and 0xFF)
        if (sectionStart + 12 >= data.size || data[sectionStart] != 0x00.toByte()) return null
        val sectionLength = (((data[sectionStart + 1].toInt() and 0x0F) shl 8) or
            (data[sectionStart + 2].toInt() and 0xFF))
        var position = sectionStart + 8
        val sectionEnd = minOf(sectionStart + 3 + sectionLength - 4, data.size)
        while (position + 4 <= sectionEnd) {
            val programNumber = ((data[position].toInt() and 0xFF) shl 8) or
                (data[position + 1].toInt() and 0xFF)
            val pid = (((data[position + 2].toInt() and 0x1F) shl 8) or
                (data[position + 3].toInt() and 0xFF))
            if (programNumber != 0) return pid
            position += 4
        }
        return null
    }

    private fun parsePmtForVideoPid(data: ByteArray, payloadStart: Int): Int? {
        if (payloadStart >= data.size) return null
        val sectionStart = payloadStart + 1 + (data[payloadStart].toInt() and 0xFF)
        if (sectionStart + 12 >= data.size || data[sectionStart] != 0x02.toByte()) return null
        val sectionLength = (((data[sectionStart + 1].toInt() and 0x0F) shl 8) or
            (data[sectionStart + 2].toInt() and 0xFF))
        val programInfoLength = (((data[sectionStart + 10].toInt() and 0x0F) shl 8) or
            (data[sectionStart + 11].toInt() and 0xFF))
        var position = sectionStart + 12 + programInfoLength
        val sectionEnd = minOf(sectionStart + 3 + sectionLength - 4, data.size)
        while (position + 5 <= sectionEnd) {
            val streamType = data[position].toInt() and 0xFF
            val elementaryPid = (((data[position + 1].toInt() and 0x1F) shl 8) or
                (data[position + 2].toInt() and 0xFF))
            val esInfoLength = (((data[position + 3].toInt() and 0x0F) shl 8) or
                (data[position + 4].toInt() and 0xFF))
            if (streamType == H264_STREAM_TYPE) return elementaryPid
            position += 5 + esInfoLength
        }
        return null
    }

    private fun parseH264VideoStart(
        data: ByteArray,
        packetOffset: Int,
        payloadStart: Int,
        pid: Int
    ): H264VideoStart? {
        if (payloadStart + 9 >= data.size) return null
        if (data[payloadStart] != 0x00.toByte() ||
            data[payloadStart + 1] != 0x00.toByte() ||
            data[payloadStart + 2] != 0x01.toByte()) {
            return null
        }
        val pesHeaderLength = data[payloadStart + 8].toInt() and 0xFF
        val esStart = payloadStart + 9 + pesHeaderLength
        if (esStart >= data.size) return null
        val pesHeader = data.copyOfRange(payloadStart, esStart)
        val esPrefix = collectH264EsPrefix(data, packetOffset, pid, esStart)
        val config = extractH264ConfigBeforeIdr(esPrefix)
        return H264VideoStart(
            packetOffset = packetOffset,
            pid = pid,
            continuityCounter = data[packetOffset + 3].toInt() and 0x0F,
            pesHeader = pesHeader,
            esPrefix = esPrefix,
            hasConfigBeforeIdr = config != null,
            configBeforeIdr = config
        )
    }

    private fun collectH264EsPrefix(
        data: ByteArray,
        firstPacketOffset: Int,
        pid: Int,
        firstEsStart: Int
    ): ByteArray {
        val output = ByteArrayOutputStream()
        var offset = firstPacketOffset
        var firstPacket = true

        while (offset + TS_PACKET_SIZE <= data.size && output.size() < MAX_H264_CONFIG_SCAN_BYTES) {
            if (data[offset] != 0x47.toByte()) break
            val currentPid = (((data[offset + 1].toInt() and 0x1F) shl 8) or
                (data[offset + 2].toInt() and 0xFF))
            if (currentPid == pid) {
                val payloadUnitStart = (data[offset + 1].toInt() and 0x40) != 0
                if (!firstPacket && payloadUnitStart && output.size() > 0) break
                val payloadStart = if (firstPacket) firstEsStart else getTsPayloadStart(data, offset)
                val packetEnd = minOf(offset + TS_PACKET_SIZE, data.size)
                if (payloadStart >= 0 && payloadStart < packetEnd) {
                    val bytesToWrite = minOf(packetEnd - payloadStart, MAX_H264_CONFIG_SCAN_BYTES - output.size())
                    output.write(data, payloadStart, bytesToWrite)
                }
                firstPacket = false
            }
            offset += TS_PACKET_SIZE
        }

        return output.toByteArray()
    }

    private fun extractH264ConfigBeforeIdr(esData: ByteArray): ByteArray? {
        val output = ByteArrayOutputStream()
        var hasSps = false
        var hasPps = false
        val nalStarts = findNalStarts(esData)
        for (index in nalStarts.indices) {
            val start = nalStarts[index]
            val nextStart = if (index + 1 < nalStarts.size) nalStarts[index + 1] else esData.size
            val headerIndex = start + startCodeLength(esData, start)
            if (headerIndex >= esData.size) continue
            when (esData[headerIndex].toInt() and 0x1F) {
                5 -> break
                7 -> {
                    output.write(esData, start, nextStart - start)
                    hasSps = true
                }
                8 -> {
                    output.write(esData, start, nextStart - start)
                    hasPps = true
                }
            }
        }
        return if (hasSps && hasPps) output.toByteArray() else null
    }

    private fun findNalStarts(data: ByteArray): List<Int> {
        val starts = mutableListOf<Int>()
        var index = 0
        while (index + 3 < data.size) {
            val isThreeByteStart = data[index] == 0x00.toByte() &&
                data[index + 1] == 0x00.toByte() &&
                data[index + 2] == 0x01.toByte()
            val isFourByteStart = index + 4 < data.size &&
                data[index] == 0x00.toByte() &&
                data[index + 1] == 0x00.toByte() &&
                data[index + 2] == 0x00.toByte() &&
                data[index + 3] == 0x01.toByte()
            if (isThreeByteStart || isFourByteStart) {
                starts.add(index)
                index += if (isFourByteStart) 4 else 3
            } else {
                index++
            }
        }
        return starts
    }

    private fun startCodeLength(data: ByteArray, start: Int): Int {
        return if (start + 3 < data.size &&
            data[start] == 0x00.toByte() &&
            data[start + 1] == 0x00.toByte() &&
            data[start + 2] == 0x00.toByte() &&
            data[start + 3] == 0x01.toByte()) {
            4
        } else {
            3
        }
    }

    private fun buildH264ConfigPacket(videoStart: H264VideoStart, h264Config: ByteArray): ByteArray? {
        val pes = ByteArrayOutputStream().apply {
            write(videoStart.pesHeader)
            write(h264Config)
        }.toByteArray()
        if (pes.size > TS_PACKET_SIZE - 5) return null

        val packet = ByteArray(TS_PACKET_SIZE) { 0xFF.toByte() }
        val continuityCounter = (videoStart.continuityCounter + 15) and 0x0F
        packet[0] = 0x47
        packet[1] = (0x40 or ((videoStart.pid shr 8) and 0x1F)).toByte()
        packet[2] = (videoStart.pid and 0xFF).toByte()
        packet[3] = (0x30 or continuityCounter).toByte()

        val adaptationFieldLength = TS_PACKET_SIZE - 5 - pes.size
        packet[4] = adaptationFieldLength.toByte()
        if (adaptationFieldLength > 0) {
            packet[5] = 0x00
        }
        val payloadOffset = 5 + adaptationFieldLength
        System.arraycopy(pes, 0, packet, payloadOffset, pes.size)
        return packet
    }

    private fun insertBytes(source: ByteArray, offset: Int, bytesToInsert: ByteArray): ByteArray {
        val output = ByteArray(source.size + bytesToInsert.size)
        System.arraycopy(source, 0, output, 0, offset)
        System.arraycopy(bytesToInsert, 0, output, offset, bytesToInsert.size)
        System.arraycopy(source, offset, output, offset + bytesToInsert.size, source.size - offset)
        return output
    }

    private fun probePngPayloadOffset(dataSpec: DataSpec): Long {
        val cacheKey = dataSpec.uri.toString()
        payloadOffsetCache[cacheKey]?.let { return it }

        val probeHttp = httpFactory.createDataSource()
        val probeDataSpec = dataSpec.buildUpon()
            .setPosition(0)
            .setLength(MAX_PNG_HEADER_SCAN_BYTES.toLong())
            .build()
        val buffer = ByteArray(MAX_PNG_HEADER_SCAN_BYTES)
        var totalBytes = 0

        return try {
            probeHttp.open(probeDataSpec)
            while (totalBytes < buffer.size) {
                val bytesRead = probeHttp.read(buffer, totalBytes, buffer.size - totalBytes)
                if (bytesRead <= 0) break
                totalBytes += bytesRead

                if (totalBytes >= PNG_SIG.size && !startsWithPngSignature(buffer, totalBytes)) {
                    payloadOffsetCache[cacheKey] = 0L
                    return 0L
                }

                val iendIndex = indexOfIend(buffer, totalBytes)
                if (iendIndex >= 0) {
                    val payloadOffset = iendIndex + 8L
                    payloadOffsetCache[cacheKey] = payloadOffset
                    return payloadOffset
                }
            }
            payloadOffsetCache[cacheKey] = 0L
            0L
        } finally {
            try { probeHttp.close() } catch (_: Exception) {}
        }
    }

    class Factory(private val userAgent: String) : DataSource.Factory {
        override fun createDataSource(): PngStripDataSource = PngStripDataSource(userAgent)
    }
}
