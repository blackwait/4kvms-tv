package com.kvms.tv.ui.detail

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.kvms.tv.R
import com.kvms.tv.api.ApiClient
import com.kvms.tv.download.VideoDownloadManager
import com.kvms.tv.history.WatchHistoryStore
import com.kvms.tv.model.Detail
import com.kvms.tv.model.Episode
import com.kvms.tv.ui.browse.CardAdapter
import com.kvms.tv.ui.player.PlayerActivity
import kotlinx.coroutines.*

class DetailActivity : AppCompatActivity() {

    private val scope = MainScope()
    private lateinit var detail: Detail
    private lateinit var episodeGrid: RecyclerView
    private lateinit var episodeAscBtn: Button
    private lateinit var episodeDescBtn: Button
    private lateinit var historyStore: WatchHistoryStore
    private var episodeSortDescending = false
    private var autoPlayFromHistory = false
    private var currentHistoryEpisodeNumber: Int? = null
    private var shouldFocusHistoryEpisodeOnResume = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)
        historyStore = WatchHistoryStore(this)

        val playId = intent.getStringExtra("playId") ?: return finish()
        autoPlayFromHistory = intent.getBooleanExtra("autoPlayFromHistory", false)
        loadDetail(playId)
    }

    private fun loadDetail(playId: String) {
        scope.launch {
            try {
                detail = ApiClient.detail(playId)
                bindDetail()
                if (autoPlayFromHistory) {
                    autoPlayHistory()
                }
            } catch (e: Exception) {
                Toast.makeText(this@DetailActivity, "加载失败：${e.message}", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    private fun bindDetail() {
        findViewById<TextView>(R.id.title).text = detail.title
        findViewById<TextView>(R.id.meta).text = listOf(detail.rating, detail.releaseDate, detail.area, detail.type)
            .filter { it.isNotEmpty() }.joinToString("  ·  ")
        findViewById<TextView>(R.id.desc).text = detail.description
        findViewById<TextView>(R.id.info).text = buildString {
            if (detail.director.isNotEmpty()) append("导演: ${detail.director}\n")
            if (detail.actors.isNotEmpty()) append("主演: ${detail.actors}\n")
            if (detail.duration.isNotEmpty()) append("片长: ${detail.duration}")
        }
        Glide.with(this).load(detail.cover).into(findViewById(R.id.cover))

        // 集数
        episodeGrid = findViewById(R.id.episodes)
        episodeAscBtn = findViewById(R.id.episodeAscBtn)
        episodeDescBtn = findViewById(R.id.episodeDescBtn)
        episodeGrid.layoutManager = GridLayoutManager(this, 10)
        setupEpisodeSortButtons()
        currentHistoryEpisodeNumber = historyStore.get(detail.playId)?.episodeNumber
        renderEpisodes(false)

        // 相关推荐
        if (detail.related.isNotEmpty()) {
            findViewById<TextView>(R.id.relatedTitle).visibility = View.VISIBLE
            val relGrid = findViewById<RecyclerView>(R.id.related)
            relGrid.visibility = View.VISIBLE
            relGrid.layoutManager = GridLayoutManager(this, 5)
            val relAdapter = CardAdapter { item ->
                startActivity(Intent(this, DetailActivity::class.java).putExtra("playId", item.id))
            }
            relGrid.adapter = relAdapter
            relAdapter.submitList(detail.related)
        }

        // 播放按钮
        val actionBar = findViewById<LinearLayout>(R.id.actionBar)
        val playBtn = findViewById<Button>(R.id.playBtn)
        val downloadBtn = findViewById<Button>(R.id.downloadBtn)
        actionBar.visibility = View.VISIBLE
        playBtn.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && event.action == KeyEvent.ACTION_DOWN) {
                episodeAscBtn.requestFocus()
                return@setOnKeyListener true
            }
            false
        }
        downloadBtn.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && event.action == KeyEvent.ACTION_DOWN) {
                episodeAscBtn.requestFocus()
                return@setOnKeyListener true
            }
            false
        }
        playBtn.setOnClickListener {
            val history = historyStore.get(detail.playId)
            val episode = preferredEpisode()
            episode?.let { playEpisode(it, history?.positionMs ?: 0L) }
        }
        downloadBtn.setOnClickListener {
            showBatchDownloadDialog()
        }
    }

    private fun showBatchDownloadDialog() {
        val episodes = detail.episodes
        if (episodes.isEmpty()) return

        val episodeLabels = episodes.map { "第${it.n}集" }.toTypedArray()
        val checkedItems = BooleanArray(episodes.size)

        AlertDialog.Builder(this)
            .setTitle("选择要下载的集数")
            .setMultiChoiceItems(episodeLabels, checkedItems) { _, which, isChecked ->
                checkedItems[which] = isChecked
            }
            .setPositiveButton("下载选中") { _, _ ->
                val selected = episodes.filterIndexed { index, _ -> checkedItems[index] }
                if (selected.isEmpty()) {
                    Toast.makeText(this, "未选择任何集数", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                selected.forEach { ep ->
                    VideoDownloadManager.enqueue(this, detail.playId, detail.title, detail.cover, ep)
                }
                Toast.makeText(this, "已加入 ${selected.size} 集下载", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("全选下载") { _, _ ->
                episodes.forEach { ep ->
                    VideoDownloadManager.enqueue(this, detail.playId, detail.title, detail.cover, ep)
                }
                Toast.makeText(this, "已加入全部 ${episodes.size} 集下载", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("取消", null)
            .show()
    }

    private fun preferredEpisode(): Episode? {
        val history = historyStore.get(detail.playId)
        return history?.let { h -> detail.episodes.firstOrNull { it.n == h.episodeNumber } }
            ?: currentEpisodes().firstOrNull()
    }

    private fun autoPlayHistory() {
        val history = historyStore.get(detail.playId) ?: return
        val episode = detail.episodes.firstOrNull { it.n == history.episodeNumber } ?: return
        playEpisode(episode, history.positionMs)
        autoPlayFromHistory = false
    }

    private fun setupEpisodeSortButtons() {
        episodeAscBtn.setOnClickListener { changeEpisodeSort(false) }
        episodeDescBtn.setOnClickListener { changeEpisodeSort(true) }
        episodeAscBtn.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    episodeDescBtn.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    focusFirstEpisode()
                    true
                }
                else -> false
            }
        }
        episodeDescBtn.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    episodeAscBtn.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    focusFirstEpisode()
                    true
                }
                else -> false
            }
        }
        updateEpisodeSortButtons()
    }

    private fun changeEpisodeSort(descending: Boolean) {
        if (episodeSortDescending == descending) return
        episodeSortDescending = descending
        renderEpisodes(true)
    }

    private fun renderEpisodes(scrollToTop: Boolean) {
        episodeGrid.adapter = EpisodeAdapter(currentEpisodes(), currentHistoryEpisodeNumber) { ep ->
            currentHistoryEpisodeNumber = ep.n
            playEpisode(ep)
        }
        updateEpisodeSortButtons()
        if (scrollToTop) {
            episodeGrid.post { episodeGrid.scrollToPosition(0) }
        }
    }

    private fun currentEpisodes(): List<Episode> {
        return if (episodeSortDescending) {
            detail.episodes.sortedByDescending { it.n }
        } else {
            detail.episodes.sortedBy { it.n }
        }
    }

    private fun updateEpisodeSortButtons() {
        episodeAscBtn.isSelected = !episodeSortDescending
        episodeDescBtn.isSelected = episodeSortDescending
    }

    private fun focusFirstEpisode() {
        episodeGrid.scrollToPosition(0)
        episodeGrid.post {
            episodeGrid.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                ?: episodeGrid.layoutManager?.findViewByPosition(0)?.requestFocus()
        }
    }

    private fun refreshHistoryEpisodeFocus(requestFocus: Boolean) {
        if (!::detail.isInitialized || !::episodeGrid.isInitialized) return
        val historyEpisodeNumber = historyStore.get(detail.playId)?.episodeNumber ?: return
        if (currentHistoryEpisodeNumber != historyEpisodeNumber) {
            currentHistoryEpisodeNumber = historyEpisodeNumber
            renderEpisodes(false)
        }
        val targetPosition = currentEpisodes().indexOfFirst { it.n == historyEpisodeNumber }
        if (targetPosition < 0) return

        episodeGrid.scrollToPosition(targetPosition)
        if (!requestFocus) return
        episodeGrid.post {
            episodeGrid.findViewHolderForAdapterPosition(targetPosition)?.itemView?.requestFocus()
                ?: episodeGrid.layoutManager?.findViewByPosition(targetPosition)?.requestFocus()
        }
    }

    private fun playEpisode(ep: Episode, resumePositionMs: Long = 0L) {
        shouldFocusHistoryEpisodeOnResume = true
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra("playId", detail.playId)
            putExtra("title", detail.title)
            putExtra("cover", detail.cover)
            putExtra("status", detail.status)
            putExtra("dataid", ep.dataid)
            putExtra("epPlayId", ep.playId)
            putExtra("epNum", ep.n)
            putExtra("resumePositionMs", resumePositionMs)
            // 传递所有集数信息用于上下集切换
            val eps = detail.episodes.map { "${it.n}|${it.dataid}|${it.playId}" }.toTypedArray()
            putExtra("episodes", eps)
        }
        startActivity(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshHistoryEpisodeFocus(shouldFocusHistoryEpisodeOnResume)
        shouldFocusHistoryEpisodeOnResume = false
    }

    override fun onDestroy() { super.onDestroy(); scope.cancel() }
}
