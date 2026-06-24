package com.kvms.tv.ui.player

import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource

/**
 * HLS 分片数据源：4kvms 的分片是 1x1 PNG 头 + IEND 之后的 MPEG-TS 数据。
 * 加载完整分片后剥离 PNG 头，只返回 TS 部分。
 */
class PngStripDataSource(userAgent: String) : BaseDataSource(true) {

    private val http = DefaultHttpDataSource.Factory()
        .setUserAgent(userAgent)
        .setConnectTimeoutMs(15000)
        .setReadTimeoutMs(20000)
        .createDataSource()

    private var bytes: ByteArray? = null
    private var pos = 0
    private var remaining = 0
    private var uri: android.net.Uri? = null

    companion object {
        private val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        private val IEND = byteArrayOf(0x49, 0x45, 0x4E, 0x44)

        fun stripPng(data: ByteArray): ByteArray {
            if (data.size < 16) return data
            if (data[0] != PNG_SIG[0] || data[1] != PNG_SIG[1] ||
                data[2] != PNG_SIG[2] || data[3] != PNG_SIG[3]) return data
            for (i in 8 until data.size - 7) {
                if (data[i] == IEND[0] && data[i+1] == IEND[1] &&
                    data[i+2] == IEND[2] && data[i+3] == IEND[3]) {
                    val start = i + 8
                    return data.copyOfRange(start, data.size)
                }
            }
            return data
        }
    }

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        // 用 http 打开，读取全部数据到内存
        val expectedLen = http.open(dataSpec)
        uri = http.uri
        transferStarted(dataSpec)

        val buf = java.io.ByteArrayOutputStream()
        val tmp = ByteArray(16384)
        var n: Int
        while (true) {
            n = http.read(tmp, 0, tmp.size)
            if (n == -1) break
            buf.write(tmp, 0, n)
        }
        http.close()

        val raw = buf.toByteArray()
        val stripped = stripPng(raw)
        bytes = stripped
        pos = 0
        remaining = stripped.size
        return remaining.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (remaining == 0) return -1
        val toRead = minOf(length, remaining)
        System.arraycopy(bytes, pos, buffer, offset, toRead)
        pos += toRead
        remaining -= toRead
        bytesTransferred(toRead)
        return toRead
    }

    override fun getUri() = uri

    override fun close() {
        try { http.close() } catch (_: Exception) {}
        bytes = null
        pos = 0
        remaining = 0
    }

    class Factory(private val userAgent: String) : DataSource.Factory {
        override fun createDataSource(): PngStripDataSource = PngStripDataSource(userAgent)
    }
}
