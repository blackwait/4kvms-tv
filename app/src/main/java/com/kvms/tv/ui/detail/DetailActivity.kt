package com.kvms.tv.ui.detail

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
import com.kvms.tv.model.CardItem
import com.kvms.tv.model.Detail
import com.kvms.tv.model.Episode
import com.kvms.tv.ui.browse.CardAdapter
import com.kvms.tv.ui.player.PlayerActivity
import kotlinx.coroutines.*

class DetailActivity : AppCompatActivity() {

    private val scope = MainScope()
    private lateinit var detail: Detail

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)

        val playId = intent.getStringExtra("playId") ?: return finish()
        loadDetail(playId)
    }

    private fun loadDetail(playId: String) {
        scope.launch {
            try {
                detail = ApiClient.detail(playId)
                bindDetail()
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
        val epGrid = findViewById<RecyclerView>(R.id.episodes)
        val epAdapter = EpisodeAdapter(detail.episodes) { ep -> playEpisode(ep) }
        epGrid.layoutManager = GridLayoutManager(this, 10)
        epGrid.adapter = epAdapter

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
        val playBtn = findViewById<Button>(R.id.playBtn)
        playBtn.visibility = View.VISIBLE
        playBtn.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && event.action == KeyEvent.ACTION_DOWN) {
                epGrid.scrollToPosition(0)
                epGrid.post {
                    epGrid.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                        ?: epGrid.layoutManager?.findViewByPosition(0)?.requestFocus()
                }
                return@setOnKeyListener true
            }
            false
        }
        playBtn.setOnClickListener {
            detail.episodes.firstOrNull()?.let { playEpisode(it) }
        }
    }

    private fun playEpisode(ep: Episode) {
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra("playId", detail.playId)
            putExtra("title", detail.title)
            putExtra("dataid", ep.dataid)
            putExtra("epPlayId", ep.playId)
            putExtra("epNum", ep.n)
            // 传递所有集数信息用于上下集切换
            val eps = detail.episodes.map { "${it.n}|${it.dataid}|${it.playId}" }.toTypedArray()
            putExtra("episodes", eps)
        }
        startActivity(intent)
    }

    override fun onDestroy() { super.onDestroy(); scope.cancel() }
}
