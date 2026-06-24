package com.kvms.tv.ui.search

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.kvms.tv.R
import com.kvms.tv.api.ApiClient
import com.kvms.tv.ui.browse.CardAdapter
import com.kvms.tv.ui.detail.DetailActivity
import kotlinx.coroutines.*

class SearchActivity : AppCompatActivity() {

    private val scope = MainScope()
    private lateinit var input: EditText
    private lateinit var grid: RecyclerView
    private lateinit var adapter: CardAdapter
    private lateinit var loading: ProgressBar
    private lateinit var empty: TextView
    private var searchJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_search)

        input = findViewById(R.id.searchInput)
        grid = findViewById(R.id.grid)
        loading = findViewById(R.id.loading)
        empty = findViewById(R.id.emptyText)

        adapter = CardAdapter { item ->
            startActivity(Intent(this, DetailActivity::class.java).putExtra("playId", item.id))
        }
        grid.layoutManager = GridLayoutManager(this, 5)
        grid.adapter = adapter

        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim() ?: ""
                searchJob?.cancel()
                if (q.isEmpty()) { adapter.submitList(emptyList()); empty.visibility = View.GONE; return }
                searchJob = scope.launch {
                    delay(400)
                    doSearch(q)
                }
            }
            override fun beforeTextChanged(s: CharSequence?, p1: Int, p2: Int, p3: Int) {}
            override fun onTextChanged(s: CharSequence?, p1: Int, p2: Int, p3: Int) {}
        })
        input.requestFocus()
    }

    private suspend fun doSearch(q: String) {
        loading.visibility = View.VISIBLE
        empty.visibility = View.GONE
        grid.visibility = View.GONE
        try {
            val items = ApiClient.search(q)
            adapter.submitList(items)
            loading.visibility = View.GONE
            if (items.isEmpty()) { empty.visibility = View.VISIBLE; empty.text = "无搜索结果" }
            else grid.visibility = View.VISIBLE
        } catch (e: Exception) {
            loading.visibility = View.GONE
            empty.visibility = View.VISIBLE
            empty.text = "搜索失败：${e.message}"
        }
    }

    override fun onDestroy() { super.onDestroy(); scope.cancel() }
}
