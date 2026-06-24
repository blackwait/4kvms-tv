package com.kvms.tv.api

import android.annotation.SuppressLint
import com.kvms.tv.model.CardItem
import com.kvms.tv.model.Detail
import com.kvms.tv.model.Models
import com.kvms.tv.model.PlayResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 直接请求 4kvms.com，通过 WebView 运行 wasm 完成播放源签名。
 * 无需后端 server.js，Android TV 独立运行。
 */
object ApiClient {

    const val BASE = "https://www.4kvms.com"
    private const val UA = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private fun fetchText(url: String, referer: String = "$BASE/"): String {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Referer", referer)
            .build()
        client.newCall(req).execute().use { resp ->
            return resp.body?.string() ?: ""
        }
    }

    private fun unesc(s: String): String =
        s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").trim()

    // ---- HTML 解析 ----
    private val cardRegex = Regex("""<a href="/play/([a-z0-9]+)" class="block">([\s\S]*?)</a>""")

    fun parseCards(html: String): List<CardItem> {
        val items = mutableListOf<CardItem>()
        for (m in cardRegex.findAll(html)) {
            val id = m.groupValues[1]
            val inner = m.groupValues[2]
            val title = Regex("""alt="([^"]+)"""").find(inner)?.groupValues?.get(1) ?: ""
            val cover = (Regex("""data-src="([^"]+)"""").find(inner)?.groupValues?.get(1)
                ?: Regex("""src="([^"]+)"""").find(inner)?.groupValues?.get(1) ?: "").let { unesc(it) }
            val badge = Regex("""<span class="badge[^"]*">([^<]+)</span>""").find(inner)?.groupValues?.get(1)?.trim() ?: ""
            val rating = Regex("""(\d+\.\d)\s*</span>""").find(inner)?.groupValues?.get(1) ?: ""
            val status = Regex("""class="[^"]*text-gray[^"]*"[^>]*>(更新至[^<]*|全\d+集[^<]*)<""").find(inner)?.groupValues?.get(1)?.trim() ?: ""
            if (id.isNotEmpty()) items.add(CardItem(id, unesc(title), cover, badge, status, rating))
        }
        return items
    }

    private fun parseMaxPage(html: String): Int {
        Regex("""共\s*(\d+)\s*页""").find(html)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        val pages = Regex("""page=(\d+)""").findAll(html).map { it.groupValues[1].toInt() }.toList()
        return if (pages.isNotEmpty()) pages.max() else 1
    }

    data class ListResult(val items: List<CardItem>, val page: Int, val maxPage: Int)

    suspend fun list(classify: String, types: String, areas: String, years: String, page: Int): ListResult = withContext(Dispatchers.IO) {
        val qs = StringBuilder()
        if (classify.isNotEmpty()) qs.append("&classify=$classify")
        if (types.isNotEmpty()) qs.append("&types=$types")
        if (areas.isNotEmpty()) qs.append("&areas=$areas")
        if (years.isNotEmpty()) qs.append("&years=$years")
        qs.append("&page=$page")
        val html = fetchText("$BASE/filter?${qs.toString().removePrefix("&")}")
        ListResult(parseCards(html), page, parseMaxPage(html))
    }

    suspend fun search(q: String): List<CardItem> = withContext(Dispatchers.IO) {
        val html = fetchText("$BASE/search?q=" + java.net.URLEncoder.encode(q, "UTF-8"))
        parseCards(html)
    }

    private fun field(html: String, label: String): String {
        val re = Regex("""<div class="col-span-1 text-gray-500">$label</div>\s*<div class="col-span-2 text-gray-300">([\s\S]*?)</div>""")
        return unesc(re.find(html)?.groupValues?.get(1) ?: "")
    }

    suspend fun detail(playId: String): Detail = withContext(Dispatchers.IO) {
        val html = fetchText("$BASE/play/$playId")
        val title = unesc(Regex("""<h2 class="text-xl font-bold text-white">([\s\S]*?)</h2>""").find(html)?.groupValues?.get(1)
            ?: Regex("""<title>([^<]+)</title>""").find(html)?.groupValues?.get(1)?.split(" - ")?.firstOrNull() ?: "")
        val cover = unesc(Regex("""<meta property="og:image" content="([^"]+)"""").find(html)?.groupValues?.get(1) ?: "")
        val rating = Regex("""<span class="text-sm">(\d+\.\d)</span>""").find(html)?.groupValues?.get(1) ?: ""
        val status = unesc(Regex("""<p class="text-xs text-gray-500">([^<]*集[^<]*)</p>""").find(html)?.groupValues?.get(1) ?: "")
        val desc = unesc(Regex("""剧情简介[\s\S]*?<p class="text-xs text-gray-300 leading-relaxed">([\s\S]*?)</p>""").find(html)?.groupValues?.get(1) ?: "")

        // 集数
        val eps = mutableListOf<Episode2>()
        for (blk in html.split("<a ")) {
            val hm = Regex("""href="/play/([a-z0-9]+)"""").find(blk)
            val dm = Regex("""dataid="(\d+)"""").find(blk)
            val em = Regex("""data-episode="(\d+)"""").find(blk)
            if (hm != null && dm != null && em != null) {
                eps.add(Episode2(em.groupValues[1].toInt(), dm.groupValues[1], hm.groupValues[1]))
            }
        }
        eps.sortBy { it.n }

        Detail(
            playId = playId, title = title, cover = cover, rating = rating, status = status,
            description = desc, director = field(html, "导演"), actors = field(html, "主演"),
            type = field(html, "类型"), area = field(html, "地区"),
            releaseDate = field(html, "上映"), duration = field(html, "片长"),
            episodes = eps.map { com.kvms.tv.model.Episode(it.n, it.dataid, it.playId) },
            related = parseCards(html).filter { it.id != playId }.take(12)
        )
    }

    private data class Episode2(val n: Int, val dataid: String, val playId: String)

    // ---- 播放源（通过 WebView 拦截网站签名请求）----
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun play(dataid: String, playId: String, quality: String = "1080"): PlayResult = withContext(Dispatchers.IO) {
        // 1. 通过 WebView 加载播放页，拦截 /video/play 获取签名URL
        val signedUrl = WasmSigner.getSignedUrl(dataid, playId, quality)
        val playUrl = if (signedUrl.startsWith("http")) signedUrl else "$BASE$signedUrl"

        // 2. 请求签名后的 URL 获取 m3u8
        val respJson = fetchText(playUrl, "$BASE/play/$playId")
        val json = JSONObject(respJson)
        if (json.optInt("code") != 200) throw RuntimeException(json.optString("message", "获取播放地址失败"))
        Models.parsePlayResult(json.getJSONObject("data"))
    }
}
