package com.kvms.tv.ui.download

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.kvms.tv.R
import com.kvms.tv.download.DownloadItem
import com.kvms.tv.download.DownloadStore
import com.kvms.tv.download.VideoDownloadManager
import com.kvms.tv.ui.player.PlayerActivity
import java.io.File

class DownloadActivity : AppCompatActivity() {

    private lateinit var store: DownloadStore
    private lateinit var adapter: DownloadAdapter
    private lateinit var list: RecyclerView
    private lateinit var emptyText: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshList()
            handler.postDelayed(this, REFRESH_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_download)
        store = DownloadStore(this)
        list = findViewById(R.id.downloadList)
        emptyText = findViewById(R.id.emptyText)

        adapter = DownloadAdapter { item -> handleItemClick(item) }
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        findViewById<Button>(R.id.refreshBtn).setOnClickListener { refreshList() }
        refreshList()
    }

    override fun onResume() {
        super.onResume()
        resumePendingDownloads()
        handler.removeCallbacks(refreshRunnable)
        handler.post(refreshRunnable)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    private fun refreshList() {
        val items = store.list()
        adapter.submitList(items)
        emptyText.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun resumePendingDownloads() {
        store.list()
            .filter { it.status == DownloadItem.STATUS_QUEUED || it.status == DownloadItem.STATUS_DOWNLOADING }
            .forEach { VideoDownloadManager.start(this, it.id) }
    }

    private fun handleItemClick(item: DownloadItem) {
        if (item.status == DownloadItem.STATUS_COMPLETED && File(item.filePath).exists()) {
            startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra("localVideoPath", item.filePath)
                    .putExtra("title", item.displayName)
                    .putExtra("cover", item.cover)
                    .putExtra("playId", item.playId)
                    .putExtra("epNum", item.episodeNumber)
            )
            return
        }

        VideoDownloadManager.start(this, item.id)
        Toast.makeText(this, "已重新加入下载", Toast.LENGTH_SHORT).show()
        refreshList()
    }

    companion object {
        private const val REFRESH_INTERVAL_MS = 1000L
    }
}
