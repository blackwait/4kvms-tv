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
import com.kvms.tv.search.SearchHistoryStore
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
    private lateinit var tagContainer: LinearLayout
    private lateinit var historyStore: SearchHistoryStore
    private var searchJob: Job? = null
    private var suppressTextWatcher = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_search)

        input = findViewById(R.id.searchInput)
        grid = findViewById(R.id.grid)
        loading = findViewById(R.id.loading)
        empty = findViewById(R.id.emptyText)
        tagContainer = findViewById(R.id.searchTags)
        historyStore = SearchHistoryStore(this)

        adapter = CardAdapter { item ->
            startActivity(Intent(this, DetailActivity::class.java).putExtra("playId", item.id))
        }
        grid.layoutManager = GridLayoutManager(this, 5)
        grid.adapter = adapter

        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                if (suppressTextWatcher) return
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
        input.setOnEditorActionListener { _, _, _ ->
            val q = input.text.toString().trim()
            if (q.isNotEmpty()) searchNow(q)
            true
        }
        renderHistoryTags()
        val lastKeyword = historyStore.lastKeyword()
        if (lastKeyword.isNotEmpty()) {
            input.setText(lastKeyword)
            input.setSelection(lastKeyword.length)
        }
        input.requestFocus()
    }

    private fun searchNow(q: String) {
        searchJob?.cancel()
        searchJob = scope.launch { doSearch(q) }
    }

    private fun selectHistoryKeyword(keyword: String) {
        suppressTextWatcher = true
        input.setText(keyword)
        input.setSelection(keyword.length)
        suppressTextWatcher = false
        searchNow(keyword)
    }

    private fun renderHistoryTags(items: List<String> = historyStore.list()) {
        tagContainer.removeAllViews()
        items.forEach { keyword ->
            val btn = Button(this).apply {
                text = keyword
                isAllCaps = false
                textSize = 14f
                minWidth = 0
                minHeight = 0
                setTextColor(getColorStateList(R.color.selector_btn_text))
                background = getDrawable(R.drawable.selector_btn_bg)
                setPadding(22, 6, 22, 6)
                isFocusable = true
                isFocusableInTouchMode = true
                setOnClickListener { selectHistoryKeyword(keyword) }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(36)
            ).apply {
                marginEnd = dp(10)
            }
            tagContainer.addView(btn, lp)
        }
    }

    private suspend fun doSearch(q: String) {
        val normalized = q.trim()
        if (normalized.isEmpty()) return
        loading.visibility = View.VISIBLE
        empty.visibility = View.GONE
        grid.visibility = View.GONE
        try {
            val items = ApiClient.search(normalized)
            adapter.submitList(items)
            renderHistoryTags(historyStore.record(normalized))
            loading.visibility = View.GONE
            if (items.isEmpty()) { empty.visibility = View.VISIBLE; empty.text = "无搜索结果" }
            else grid.visibility = View.VISIBLE
        } catch (e: Exception) {
            loading.visibility = View.GONE
            empty.visibility = View.VISIBLE
            empty.text = "搜索失败：${e.message}"
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() { super.onDestroy(); scope.cancel() }
}
