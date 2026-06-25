package com.kvms.tv.search

import android.content.Context
import org.json.JSONArray

class SearchHistoryStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun list(): List<String> {
        val array = JSONArray(prefs.getString(KEY_ITEMS, "[]") ?: "[]")
        return buildList {
            for (i in 0 until array.length()) {
                val keyword = array.optString(i).trim()
                if (keyword.isNotEmpty()) add(keyword)
            }
        }
    }

    fun lastKeyword(): String = prefs.getString(KEY_LAST, "") ?: ""

    fun record(keyword: String): List<String> {
        val normalized = keyword.trim()
        if (normalized.isEmpty()) return list()
        val items = mutableListOf(normalized)
        list().filterTo(items) { !it.equals(normalized, ignoreCase = true) }
        val limited = items.take(MAX_ITEMS)
        save(limited)
        prefs.edit().putString(KEY_LAST, normalized).apply()
        return limited
    }

    private fun save(items: List<String>) {
        val array = JSONArray()
        items.take(MAX_ITEMS).forEach { array.put(it) }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "search_history"
        private const val KEY_ITEMS = "items"
        private const val KEY_LAST = "last_keyword"
        private const val MAX_ITEMS = 10
    }
}
