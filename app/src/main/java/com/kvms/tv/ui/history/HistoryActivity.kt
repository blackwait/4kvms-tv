package com.kvms.tv.ui.history

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.kvms.tv.R
import com.kvms.tv.history.WatchHistoryStore
import com.kvms.tv.ui.detail.DetailActivity

class HistoryActivity : AppCompatActivity() {

    private lateinit var historyStore: WatchHistoryStore
    private lateinit var adapter: HistoryAdapter
    private lateinit var list: RecyclerView
    private lateinit var emptyText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)

        historyStore = WatchHistoryStore(this)
        list = findViewById(R.id.historyList)
        emptyText = findViewById(R.id.emptyText)
        adapter = HistoryAdapter { item ->
            startActivity(
                Intent(this, DetailActivity::class.java)
                    .putExtra("playId", item.playId)
                    .putExtra("autoPlayFromHistory", true)
            )
        }
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        val items = historyStore.list()
        adapter.submitList(items)
        emptyText.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        list.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
    }
}
