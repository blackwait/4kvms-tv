package com.kvms.tv.history

import android.content.Context
import org.json.JSONArray

class WatchHistoryStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun list(): List<WatchHistory> {
        val array = JSONArray(prefs.getString(KEY_ITEMS, "[]") ?: "[]")
        val items = mutableListOf<WatchHistory>()
        for (i in 0 until array.length()) {
            val item = WatchHistory.fromJson(array.optJSONObject(i) ?: continue)
            if (item.playId.isNotEmpty()) items.add(item)
        }
        return items.sortedByDescending { it.updatedAt }
    }

    fun get(playId: String): WatchHistory? {
        return list().firstOrNull { it.playId == playId }
    }

    fun upsert(history: WatchHistory) {
        val merged = mutableListOf(history)
        list()
            .filter { it.playId != history.playId }
            .take(MAX_ITEMS - 1)
            .forEach { merged.add(it) }
        save(merged)
    }

    fun remove(playId: String) {
        save(list().filter { it.playId != playId })
    }

    private fun save(items: List<WatchHistory>) {
        val array = JSONArray()
        items.take(MAX_ITEMS).forEach { array.put(it.toJson()) }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "watch_history"
        private const val KEY_ITEMS = "items"
        private const val MAX_ITEMS = 100
    }
}
