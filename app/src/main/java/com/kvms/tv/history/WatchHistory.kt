package com.kvms.tv.history

import org.json.JSONObject

data class WatchHistory(
    val playId: String,
    val title: String,
    val cover: String,
    val status: String,
    val episodeNumber: Int,
    val dataId: String,
    val episodePlayId: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long
) {
    fun toJson(): JSONObject {
        return JSONObject().apply {
            put("playId", playId)
            put("title", title)
            put("cover", cover)
            put("status", status)
            put("episodeNumber", episodeNumber)
            put("dataId", dataId)
            put("episodePlayId", episodePlayId)
            put("positionMs", positionMs)
            put("durationMs", durationMs)
            put("updatedAt", updatedAt)
        }
    }

    companion object {
        fun fromJson(json: JSONObject): WatchHistory {
            return WatchHistory(
                playId = json.optString("playId"),
                title = json.optString("title"),
                cover = json.optString("cover"),
                status = json.optString("status"),
                episodeNumber = json.optInt("episodeNumber", 1),
                dataId = json.optString("dataId"),
                episodePlayId = json.optString("episodePlayId"),
                positionMs = json.optLong("positionMs", 0L),
                durationMs = json.optLong("durationMs", 0L),
                updatedAt = json.optLong("updatedAt", 0L)
            )
        }
    }
}
