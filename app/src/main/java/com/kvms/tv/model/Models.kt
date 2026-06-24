package com.kvms.tv.model

import org.json.JSONObject

data class CardItem(
    val id: String,
    val title: String,
    val cover: String,
    val badge: String = "",
    val status: String = "",
    val rating: String = ""
)

data class Episode(
    val n: Int,
    val dataid: String,
    val playId: String
)

data class Detail(
    val playId: String,
    val title: String,
    val cover: String,
    val rating: String,
    val status: String,
    val description: String,
    val director: String,
    val actors: String,
    val type: String,
    val area: String,
    val releaseDate: String,
    val duration: String,
    val episodes: List<Episode>,
    val related: List<CardItem>
)

data class Quality(
    val title: String,
    val description: String,
    val url: String,
    val locked: Boolean,
    val isvip: Boolean
)

data class PlayResult(
    val playId: String,
    val qualities: List<Quality>
)

object Models {
    fun parseCardItem(obj: JSONObject): CardItem {
        return CardItem(
            id = obj.optString("id"),
            title = obj.optString("title"),
            cover = obj.optString("cover"),
            badge = obj.optString("badge"),
            status = obj.optString("status"),
            rating = obj.optString("rating")
        )
    }

    fun parseDetail(d: JSONObject): Detail {
        val epsArr = d.optJSONArray("episodes")
        val eps = mutableListOf<Episode>()
        if (epsArr != null) {
            for (i in 0 until epsArr.length()) {
                val e = epsArr.getJSONObject(i)
                eps.add(Episode(e.optInt("n"), e.optString("dataid"), e.optString("playId")))
            }
        }
        val relArr = d.optJSONArray("related")
        val rel = mutableListOf<CardItem>()
        if (relArr != null) {
            for (i in 0 until relArr.length()) {
                rel.add(parseCardItem(relArr.getJSONObject(i)))
            }
        }
        return Detail(
            playId = d.optString("playId"),
            title = d.optString("title"),
            cover = d.optString("cover"),
            rating = d.optString("rating"),
            status = d.optString("status"),
            description = d.optString("description"),
            director = d.optString("director"),
            actors = d.optString("actors"),
            type = d.optString("type"),
            area = d.optString("area"),
            releaseDate = d.optString("releaseDate"),
            duration = d.optString("duration"),
            episodes = eps,
            related = rel
        )
    }

    fun parsePlayResult(d: JSONObject): PlayResult {
        val qArr = d.optJSONArray("quality_urls") ?: d.optJSONArray("qualities")
        val qs = mutableListOf<Quality>()
        if (qArr != null) {
            for (i in 0 until qArr.length()) {
                val q = qArr.getJSONObject(i)
                val url = q.optString("url")
                if (url.isNotEmpty() && url != "1") {
                    qs.add(Quality(
                        title = q.optString("title"),
                        description = q.optString("description"),
                        url = url,
                        locked = q.optBoolean("locked"),
                        isvip = q.optBoolean("isvip")
                    ))
                }
            }
        }
        val playId = d.optString("playId").ifEmpty { d.optString("play_id") }
        return PlayResult(playId, qs)
    }
}
