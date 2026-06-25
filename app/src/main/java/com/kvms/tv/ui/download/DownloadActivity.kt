package com.kvms.tv.ui.download

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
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
import com.kvms.tv.download.VideoGroup
import com.kvms.tv.ui.player.PlayerActivity
import java.io.File

class DownloadActivity : AppCompatActivity() {

    private lateinit var store: DownloadStore
    private lateinit var list: RecyclerView
    private lateinit var emptyText: TextView
    private lateinit var backBtn: Button
    private lateinit var titleView: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshCurrentView()
            handler.postDelayed(this, REFRESH_INTERVAL_MS)
        }
    }

    private var currentGroup: VideoGroup? = null
    private var videoAdapter: DownloadVideoAdapter? = null
    private var episodeAdapter: DownloadEpisodeAdapter? = null
    private var lastVideoSnapshot: String = ""
    private var lastEpisodeSnapshot: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_download)
        store = DownloadStore(this)
        list = findViewById(R.id.downloadList)
        emptyText = findViewById(R.id.emptyText)
        backBtn = findViewById(R.id.backBtn)
        titleView = findViewById(R.id.titleText)

        backBtn.setOnClickListener { goBack() }
        findViewById<Button>(R.id.refreshBtn).setOnClickListener { refreshCurrentView() }

        showVideoList()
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

    private fun showVideoList() {
        currentGroup = null
        lastEpisodeSnapshot = ""
        backBtn.visibility = View.GONE
        titleView.text = "下载管理"

        videoAdapter = DownloadVideoAdapter(
            onClick = { group -> showEpisodeList(group) },
            onDelete = { group -> confirmDeleteVideo(group) }
        )
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = videoAdapter
        refreshVideoList()
    }

    private fun showEpisodeList(group: VideoGroup) {
        currentGroup = group
        lastVideoSnapshot = ""
        backBtn.visibility = View.VISIBLE
        titleView.text = group.title

        episodeAdapter = DownloadEpisodeAdapter(
            onClick = { item -> handleEpisodeClick(item) },
            onDelete = { item -> confirmDeleteEpisode(item) }
        )
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = episodeAdapter
        refreshEpisodeList()
    }

    private fun goBack() {
        showVideoList()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && currentGroup != null) {
            goBack()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun refreshCurrentView() {
        if (currentGroup != null) {
            refreshEpisodeList()
        } else {
            refreshVideoList()
        }
    }

    private fun buildVideoSnapshot(groups: List<VideoGroup>): String {
        return groups.joinToString("|") { "${it.playId}:${it.completedCount}:${it.totalSizeBytes}" }
    }

    private fun buildEpisodeSnapshot(episodes: List<DownloadItem>): String {
        return episodes.joinToString("|") { "${it.id}:${it.status}:${it.progress}" }
    }

    private fun refreshVideoList() {
        val groups = store.groupedByVideo()
        val snapshot = buildVideoSnapshot(groups)
        if (snapshot == lastVideoSnapshot) return
        lastVideoSnapshot = snapshot
        videoAdapter?.submitList(groups)
        emptyText.visibility = if (groups.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun refreshEpisodeList() {
        val group = currentGroup ?: return
        val freshGroups = store.groupedByVideo()
        val freshGroup = freshGroups.firstOrNull { it.playId == group.playId }
        if (freshGroup == null) {
            showVideoList()
            return
        }
        currentGroup = freshGroup
        val snapshot = buildEpisodeSnapshot(freshGroup.episodes)
        if (snapshot == lastEpisodeSnapshot) return
        lastEpisodeSnapshot = snapshot
        episodeAdapter?.submitList(freshGroup.episodes)
    }

    private fun confirmDeleteVideo(group: VideoGroup) {
        AlertDialog.Builder(this)
            .setTitle("删除确认")
            .setMessage("确定删除「${group.title}」全部 ${group.totalCount} 集？\n将物理删除本地文件。")
            .setPositiveButton("删除") { _, _ ->
                store.deleteByPlayId(group.playId)
                Toast.makeText(this, "已删除「${group.title}」", Toast.LENGTH_SHORT).show()
                refreshVideoList()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmDeleteEpisode(item: DownloadItem) {
        AlertDialog.Builder(this)
            .setTitle("删除确认")
            .setMessage("确定删除「${item.title} 第${item.episodeNumber}集」？\n将物理删除本地文件。")
            .setPositiveButton("删除") { _, _ ->
                store.delete(item.id)
                Toast.makeText(this, "已删除第${item.episodeNumber}集", Toast.LENGTH_SHORT).show()
                refreshEpisodeList()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun handleEpisodeClick(item: DownloadItem) {
        if (item.status == DownloadItem.STATUS_COMPLETED && File(item.filePath).exists()) {
            startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra("localVideoPath", item.filePath)
                    .putExtra("title", item.title)
                    .putExtra("cover", item.cover)
                    .putExtra("playId", item.playId)
                    .putExtra("epNum", item.episodeNumber)
            )
            return
        }

        VideoDownloadManager.start(this, item.id)
        Toast.makeText(this, "已重新加入下载", Toast.LENGTH_SHORT).show()
        refreshEpisodeList()
    }

    private fun resumePendingDownloads() {
        store.list()
            .filter { it.status == DownloadItem.STATUS_QUEUED || it.status == DownloadItem.STATUS_DOWNLOADING }
            .forEach { VideoDownloadManager.start(this, it.id) }
    }

    companion object {
        private const val REFRESH_INTERVAL_MS = 1000L
    }
}
