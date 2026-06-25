package com.kvms.tv.download

import org.json.JSONObject

data class DownloadItem(
    val id: String,
    val playId: String,
    val title: String,
    val cover: String,
    val episodeNumber: Int,
    val dataId: String,
    val episodePlayId: String,
    val filePath: String,
    val status: String,
    val progress: Int,
    val totalSegments: Int,
    val downloadedSegments: Int,
    val error: String,
    val updatedAt: Long
) {
    val displayName: String
        get() = "$title-第${episodeNumber}集"

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("playId", playId)
        .put("title", title)
        .put("cover", cover)
        .put("episodeNumber", episodeNumber)
        .put("dataId", dataId)
        .put("episodePlayId", episodePlayId)
        .put("filePath", filePath)
        .put("status", status)
        .put("progress", progress)
        .put("totalSegments", totalSegments)
        .put("downloadedSegments", downloadedSegments)
        .put("error", error)
        .put("updatedAt", updatedAt)

    companion object {
        const val STATUS_QUEUED = "queued"
        const val STATUS_DOWNLOADING = "downloading"
        const val STATUS_COMPLETED = "completed"
        const val STATUS_FAILED = "failed"

        fun id(playId: String, episodeNumber: Int): String = "${playId}_${episodeNumber}"

        fun fromJson(json: JSONObject): DownloadItem {
            return DownloadItem(
                id = json.optString("id"),
                playId = json.optString("playId"),
                title = json.optString("title"),
                cover = json.optString("cover"),
                episodeNumber = json.optInt("episodeNumber"),
                dataId = json.optString("dataId"),
                episodePlayId = json.optString("episodePlayId"),
                filePath = json.optString("filePath"),
                status = json.optString("status"),
                progress = json.optInt("progress"),
                totalSegments = json.optInt("totalSegments"),
                downloadedSegments = json.optInt("downloadedSegments"),
                error = json.optString("error"),
                updatedAt = json.optLong("updatedAt")
            )
        }
    }
}
