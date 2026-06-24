package com.kvms.tv.ui.player

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.ui.PlayerView
import com.kvms.tv.R
import com.kvms.tv.api.ApiClient
import com.kvms.tv.model.Episode
import kotlinx.coroutines.*

@UnstableApi
class PlayerActivity : AppCompatActivity() {

    private val scope = MainScope()
    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var loading: ProgressBar
    private lateinit var titleText: TextView
    private lateinit var speedPanel: LinearLayout
    private lateinit var speedOptions: LinearLayout
    private lateinit var speedHint: TextView

    private var episodes: List<Episode> = emptyList()
    private var currentIndex = 0
    private var title = ""
    private var playbackSpeed = 1f
    private var centerLongPressHandled = false

    private val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        playerView = findViewById(R.id.playerView)
        loading = findViewById(R.id.loading)
        titleText = findViewById(R.id.titleText)
        speedPanel = findViewById(R.id.speedPanel)
        speedOptions = findViewById(R.id.speedOptions)
        speedHint = findViewById(R.id.speedHint)

        title = intent.getStringExtra("title") ?: ""
        titleText.text = title

        // 解析集数列表
        val epsArr = intent.getStringArrayExtra("episodes") ?: emptyArray()
        episodes = epsArr.map {
            val parts = it.split("|")
            Episode(parts[0].toInt(), parts[1], parts[2])
        }

        val epNum = intent.getIntExtra("epNum", 1)
        currentIndex = episodes.indexOfFirst { it.n == epNum }.let { if (it >= 0) it else 0 }

        // 初始化 ExoPlayer
        player = ExoPlayer.Builder(this).build()
        playerView.player = player
        playerView.useController = true
        playerView.controllerAutoShow = false
        playerView.controllerShowTimeoutMs = 0
        playerView.hideController()
        setupSpeedPanel()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (speedPanel.visibility == View.VISIBLE) {
                    hideSpeedPanel()
                    return
                }
                if (playerView.isControllerFullyVisible) {
                    playerView.hideController()
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })

        loadAndPlay(currentIndex)
    }

    private fun loadAndPlay(index: Int) {
        if (index < 0 || index >= episodes.size) return
        currentIndex = index
        val ep = episodes[index]
        titleText.text = "$title 第${ep.n}集"
        loading.visibility = View.VISIBLE

        scope.launch {
            try {
                val result = ApiClient.play(ep.dataid, ep.playId)
                if (result.qualities.isEmpty()) {
                    loading.visibility = View.GONE
                    Toast.makeText(this@PlayerActivity, "无可播放的清晰度", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val url = result.qualities.first().url

                // 使用 PNG 剥离 DataSource 的 HLS MediaSource
                val dsFactory = DefaultDataSource.Factory(this@PlayerActivity,
                    PngStripDataSource.Factory("Mozilla/5.0 (Linux; Android 10)"))
                val hlsFactory = HlsMediaSource.Factory(dsFactory)
                val mediaItem = MediaItem.fromUri(url)
                val mediaSource = hlsFactory.createMediaSource(mediaItem)

                player.setMediaSource(mediaSource)
                player.prepare()
                player.setPlaybackSpeed(playbackSpeed)
                player.playWhenReady = true
                playerView.hideController()
                loading.visibility = View.GONE
            } catch (e: Exception) {
                loading.visibility = View.GONE
                Toast.makeText(this@PlayerActivity, "播放失败：${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setupSpeedPanel() {
        val buttonHeight = dp(44)
        val buttonGap = dp(8)
        speeds.forEach { speed ->
            val btn = Button(this).apply {
                text = speedLabel(speed)
                textSize = 16f
                setTextColor(ContextCompat.getColor(this@PlayerActivity, R.color.white))
                background = getDrawable(R.drawable.selector_btn_bg)
                isFocusable = true
                isFocusableInTouchMode = true
                minWidth = 150
                minHeight = 0
                setPadding(24, 8, 24, 8)
                setOnClickListener {
                    applyPlaybackSpeed(speed)
                    hideSpeedPanel()
                }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                buttonHeight
            ).apply {
                topMargin = buttonGap
            }
            speedOptions.addView(btn, lp)
        }
    }

    private fun applyPlaybackSpeed(speed: Float) {
        playbackSpeed = speed
        if (::player.isInitialized) {
            player.setPlaybackSpeed(speed)
        }
        showSpeedHint("${speedLabel(speed)} 倍速")
    }

    private fun showSpeedPanel() {
        playerView.hideController()
        speedPanel.visibility = View.VISIBLE
        val selectedIndex = speeds.indexOfFirst { it == playbackSpeed }.let { if (it >= 0) it else 1 }
        speedOptions.getChildAt(selectedIndex)?.requestFocus()
    }

    private fun hideSpeedPanel() {
        speedPanel.visibility = View.GONE
        playerView.requestFocus()
    }

    private fun showSpeedHint(text: String) {
        speedHint.text = text
        speedHint.visibility = View.VISIBLE
        speedHint.removeCallbacks(null)
        speedHint.postDelayed({ speedHint.visibility = View.GONE }, 1200)
    }

    private fun speedLabel(speed: Float): String {
        return if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun seekBy(offsetMs: Long): Boolean {
        if (!::player.isInitialized || player.duration == 0L) return false
        player.seekTo((player.currentPosition + offsetMs).coerceAtLeast(0L))
        return true
    }

    private fun isLongPress(event: KeyEvent?): Boolean {
        return event?.isLongPress == true || (event?.repeatCount ?: 0) > 0
    }

    // ---- 遥控器按键 ----
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            // 快进 30s
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && playerView.isControllerFullyVisible && !isLongPress(event)) {
                    return super.onKeyDown(keyCode, event)
                }
                if (seekBy(30000)) return true
            }
            // 后退 30s
            KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && playerView.isControllerFullyVisible && !isLongPress(event)) {
                    return super.onKeyDown(keyCode, event)
                }
                if (seekBy(-30000)) return true
            }
            KeyEvent.KEYCODE_MENU -> {
                showSpeedPanel()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (isLongPress(event)) {
                    centerLongPressHandled = true
                    showSpeedPanel()
                    return true
                }
                if (!playerView.isControllerFullyVisible) {
                    playerView.showController()
                    return true
                }
            }
            KeyEvent.KEYCODE_BACK -> {
                if (speedPanel.visibility == View.VISIBLE) {
                    hideSpeedPanel()
                    return true
                }
                if (playerView.isControllerFullyVisible) {
                    playerView.hideController()
                    return true
                }
            }
            // 下一集
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (currentIndex < episodes.size - 1) loadAndPlay(currentIndex + 1)
                return true
            }
            // 上一集
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                if (currentIndex > 0) loadAndPlay(currentIndex - 1)
                return true
            }
            KeyEvent.KEYCODE_PAGE_DOWN -> {
                if (currentIndex < episodes.size - 1) loadAndPlay(currentIndex + 1)
                return true
            }
            KeyEvent.KEYCODE_PAGE_UP -> {
                if (currentIndex > 0) loadAndPlay(currentIndex - 1)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) && centerLongPressHandled) {
            centerLongPressHandled = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        super.onDestroy()
        player.release()
        scope.cancel()
    }
}
