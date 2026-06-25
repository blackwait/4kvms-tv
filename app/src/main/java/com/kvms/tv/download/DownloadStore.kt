package com.kvms.tv.download

import android.content.Context
import org.json.JSONArray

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
