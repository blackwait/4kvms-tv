package com.kvms.tv.ui.browse

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.kvms.tv.R
import com.kvms.tv.api.ApiClient
import com.kvms.tv.model.CardItem
import com.kvms.tv.ui.detail.DetailActivity
import com.kvms.tv.ui.download.DownloadActivity
import com.kvms.tv.ui.history.HistoryActivity
import com.kvms.tv.ui.search.SearchActivity
import kotlinx.coroutines.*

class MainActivity : AppCompatActivity() {

    private val scope = MainScope()
    private lateinit var grid: RecyclerView
    private lateinit var adapter: CardAdapter
    private lateinit var loadingView: ProgressBar
    private lateinit var errorView: LinearLayout
    private lateinit var pageLabel: TextView
    private lateinit var pagePrev: Button
    private lateinit var pageNext: Button

    private var classify = ""
    private var types = ""
    private var areas = ""
    private var years = ""
    private var page = 1
    private var maxPage = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        grid = findViewById(R.id.grid)
        loadingView = findViewById(R.id.loading)
        errorView = findViewById(R.id.errorView)
        pageLabel = findViewById(R.id.pageLabel)
        pagePrev = findViewById(R.id.pagePrev)
        pageNext = findViewById(R.id.pageNext)

        adapter = CardAdapter { item -> openDetail(item.id) }
        grid.layoutManager = GridLayoutManager(this, 5)
        grid.adapter = adapter

        // 分类 tabs
        val tabs = listOf(
            "" to "全部", "3" to "动漫", "2" to "电视剧", "1" to "电影", "4" to "综艺"
        )
        val tabContainer = findViewById<LinearLayout>(R.id.tabs)
        tabs.forEach { (v, t) ->
            val btn = Button(this).apply {
                text = t
                isAllCaps = false
                background = resources.getDrawable(R.drawable.selector_tab_bg, theme)
                setTextColor(getColorStateList(R.color.text_sub))
                setPadding(60, 20, 60, 20)
                textSize = 14f
                isFocusable = true
                isFocusableInTouchMode = true
                setOnFocusChangeListener { view, hasFocus ->
                    view.scaleX = if (hasFocus) 1.1f else 1f
                    view.scaleY = if (hasFocus) 1.1f else 1f
                    view.elevation = if (hasFocus) 8f else 0f
                    if (hasFocus) selectClassify(v)
                }
                setOnClickListener { selectClassify(v) }
            }
            tabContainer.addView(btn)
        }

        // 筛选下拉
        setupSpinners()

        pagePrev.setOnClickListener { if (page > 1) { page--; loadData() } }
        pageNext.setOnClickListener { if (page < maxPage) { page++; loadData() } }

        // 搜索按钮
        findViewById<Button>(R.id.btnSearch).setOnClickListener {
            startActivity(Intent(this, SearchActivity::class.java))
        }
        findViewById<Button>(R.id.btnHistory).setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        findViewById<Button>(R.id.btnDownloads).setOnClickListener {
            startActivity(Intent(this, DownloadActivity::class.java))
        }

        loadData()
    }

    private fun selectClassify(value: String) {
        if (classify == value) return
        classify = value
        page = 1
        updateTabs()
        loadData()
    }

    private fun setupSpinners() {
        val typesArr = arrayOf("", "1", "11", "12", "5", "6", "10", "14", "31", "27")
        val typesLabel = arrayOf("全部类型", "剧情", "动画", "奇幻", "喜剧", "爱情", "动作", "科幻", "武侠", "古装")
        val areasArr = arrayOf("", "52", "11", "12", "5", "14", "21", "30", "33", "7")
        val areasLabel = arrayOf("全部地区", "中国大陆", "日本", "韩国", "美国", "中国香港", "中国台湾", "英国", "泰国", "中国")
        val yearsArr = arrayOf("", "3", "4", "56", "13", "2", "6", "8", "9", "12")
        val yearsLabel = arrayOf("全部年份", "2025", "2024", "2023", "2022", "2021", "2020", "2019", "2018", "2017")

        bindSpinner(R.id.spType, typesArr, typesLabel) { types = it; page = 1; loadData() }
        bindSpinner(R.id.spArea, areasArr, areasLabel) { areas = it; page = 1; loadData() }
        bindSpinner(R.id.spYear, yearsArr, yearsLabel) { years = it; page = 1; loadData() }
    }

    private fun bindSpinner(spinnerId: Int, values: Array<String>, labels: Array<String>, onChange: (String) -> Unit) {
        val sp = findViewById<Spinner>(spinnerId)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val prev = when (spinnerId) { R.id.spType -> types; R.id.spArea -> areas; R.id.spYear -> years; else -> "" }
                if (prev != values[pos]) { onChange(values[pos]) }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun updateTabs() {
        val tabContainer = findViewById<LinearLayout>(R.id.tabs)
        val tabTexts = mapOf("" to "全部", "3" to "动漫", "2" to "电视剧", "1" to "电影", "4" to "综艺")
        val activeText = tabTexts[classify]
        for (i in 0 until tabContainer.childCount) {
            val btn = tabContainer.getChildAt(i) as Button
            val isActive = btn.text == activeText
            btn.isSelected = isActive
            btn.setTextColor(if (isActive) getColor(R.color.white) else getColor(R.color.text_sub))
        }
    }

    private fun loadData() {
        loadingView.visibility = View.VISIBLE
        errorView.visibility = View.GONE
        grid.visibility = View.GONE
        scope.launch {
            try {
                val res = ApiClient.list(classify, types, areas, years, page)
                maxPage = res.maxPage
                adapter.submitList(res.items)
                pageLabel.text = "$page / $maxPage"
                pagePrev.isEnabled = page > 1
                pageNext.isEnabled = page < maxPage
                loadingView.visibility = View.GONE
                grid.visibility = if (res.items.isEmpty()) View.GONE else View.VISIBLE
                if (res.items.isEmpty()) showError("暂无数据")
            } catch (e: Exception) {
                loadingView.visibility = View.GONE
                showError(e.message ?: "加载失败")
            }
        }
    }

    private fun showError(msg: String) {
        errorView.visibility = View.VISIBLE
        findViewById<TextView>(R.id.errorText).text = msg
        findViewById<Button>(R.id.btnRetry).setOnClickListener { loadData() }
    }

    private fun openDetail(playId: String) {
        startActivity(Intent(this, DetailActivity::class.java).putExtra("playId", playId))
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}
