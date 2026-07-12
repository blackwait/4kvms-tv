package com.kvms.tv.ui.player

import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.net.Uri
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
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
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TimeBar
import com.kvms.tv.R
import com.kvms.tv.api.ApiClient
import com.kvms.tv.download.DownloadItem
import com.kvms.tv.download.DownloadStore
import com.kvms.tv.history.WatchHistory
import com.kvms.tv.history.WatchHistoryStore
import com.kvms.tv.model.Episode
import kotlinx.coroutines.*
import java.io.File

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
    private lateinit var historyStore: WatchHistoryStore
    private lateinit var downloadStore: DownloadStore

    // 亮度和音量调节
    private lateinit var audioManager: AudioManager
    private lateinit var gestureDetector: GestureDetector
    private lateinit var brightnessPanel: LinearLayout
    private lateinit var brightnessBar: ProgressBar
    private lateinit var brightnessText: TextView
    private lateinit var volumePanel: LinearLayout
    private lateinit var volumeBar: ProgressBar
    private lateinit var volumeText: TextView
    private val brightnessHandler = Handler(Looper.getMainLooper())
    private val volumeHandler = Handler(Looper.getMainLooper())
    private var isAdjustingBrightness = false
    private var isAdjustingVolume = false
    private var maxVolume: Int = 0
    private var currentBrightness: Float = 0.5f
    private var gestureLocked = false
    private var gestureVertical = false

    private var episodes: List<Episode> = emptyList()
    private var playId = ""
    private var currentIndex = 0
    private var title = ""
    private var cover = ""
    private var status = ""
    private var localVideoPath = ""
    private var playbackSpeed = 1f
    private var centerLongPressHandled = false
    private var loadGeneration = 0
    private var pendingSeekPositionMs: Long? = null
    private var resumePositionMs = 0L
    private var pendingResumePositionMs = 0L
    private var lastHistorySavedAt = 0L
    private val seekCommitHandler = Handler(Looper.getMainLooper())
    private val commitPendingSeekRunnable = Runnable { commitPendingSeek() }
    private val historyHandler = Handler(Looper.getMainLooper())
    private val saveHistoryRunnable = object : Runnable {
        override fun run() {
            savePlaybackHistory()
            historyHandler.postDelayed(this, HISTORY_SAVE_INTERVAL_MS)
        }
    }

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
        historyStore = WatchHistoryStore(this)
        downloadStore = DownloadStore(this)

        // 初始化亮度和音量调节
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        brightnessPanel = findViewById(R.id.brightnessPanel)
        brightnessBar = findViewById(R.id.brightnessBar)
        brightnessText = findViewById(R.id.brightnessText)
        volumePanel = findViewById(R.id.volumePanel)
        volumeBar = findViewById(R.id.volumeBar)
        volumeText = findViewById(R.id.volumeText)
        setupGestureDetector()

        playId = intent.getStringExtra("playId") ?: ""
        title = intent.getStringExtra("title") ?: ""
        cover = intent.getStringExtra("cover") ?: ""
        status = intent.getStringExtra("status") ?: ""
        localVideoPath = intent.getStringExtra("localVideoPath") ?: ""
        resumePositionMs = intent.getLongExtra("resumePositionMs", 0L)
        pendingResumePositionMs = resumePositionMs
        titleText.text = title

        if (localVideoPath.isEmpty()) {
            // 解析集数列表
            val epsArr = intent.getStringArrayExtra("episodes") ?: emptyArray()
            episodes = epsArr.map {
                val parts = it.split("|")
                Episode(parts[0].toInt(), parts[1], parts[2])
            }
        }

        val epNum = intent.getIntExtra("epNum", 1)
        currentIndex = episodes.indexOfFirst { it.n == epNum }.let { if (it >= 0) it else 0 }

        // 初始化 ExoPlayer
        player = ExoPlayer.Builder(this).build()
        player.setSeekParameters(SeekParameters.PREVIOUS_SYNC)
        playerView.player = HlsSeekForwardingPlayer(player) { prepareHlsSeek() }
        playerView.useController = true
        playerView.controllerAutoShow = false
        // 手机端：播放中控制栏自动隐藏；0 会导致进度条常驻且难关闭
        playerView.controllerShowTimeoutMs = CONTROLLER_SHOW_TIMEOUT_MS
        playerView.controllerHideOnTouch = true
        playerView.setShowPreviousButton(true)
        playerView.setShowNextButton(true)
        playerView.setControllerVisibilityListener(object : PlayerView.ControllerVisibilityListener {
            override fun onVisibilityChanged(visibility: Int) {
                if (visibility == View.VISIBLE) {
                    refreshEpisodeNavigationControls()
                    titleText.visibility = View.VISIBLE
                } else {
                    titleText.visibility = View.GONE
                }
            }
        })
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                refreshEpisodeNavigationControls()
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    prepareHlsSeek()
                }
            }
        })
        bindEpisodeNavigationControls()
        bindTimeBarSeekPreparation()
        bindControllerBlankAreaHide()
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

        if (localVideoPath.isNotEmpty()) {
            loadLocalAndPlay(localVideoPath)
        } else {
            loadAndPlay(currentIndex)
        }
    }

    private fun loadLocalAndPlay(path: String) {
        val file = File(path)
        if (!file.exists()) {
            Toast.makeText(this, "本地文件不存在", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        titleText.text = title
        loading.visibility = View.VISIBLE
        val mediaItem = MediaItem.fromUri(Uri.fromFile(file))
        player.setMediaItem(mediaItem)
        player.prepare()
        player.setPlaybackSpeed(playbackSpeed)
        player.playWhenReady = true
        playerView.hideController()
        loading.visibility = View.GONE
    }

    private fun loadAndPlay(index: Int) {
        if (index < 0 || index >= episodes.size) return
        currentIndex = index
        val generation = ++loadGeneration
        val ep = episodes[index]
        titleText.text = "$title 第${ep.n}集"
        loading.visibility = View.VISIBLE
        refreshEpisodeNavigationControls()

        // 检查本地是否已下载
        val downloadId = DownloadItem.id(playId, ep.n)
        val localItem = downloadStore.get(downloadId)
        if (localItem != null && localItem.status == DownloadItem.STATUS_COMPLETED && File(localItem.filePath).exists()) {
            loadLocalAndPlay(localItem.filePath)
            return
        }

        scope.launch {
            try {
                val result = ApiClient.play(ep.dataid, ep.playId)
                if (generation != loadGeneration) return@launch
                if (result.qualities.isEmpty()) {
                    loading.visibility = View.GONE
                    Toast.makeText(this@PlayerActivity, "无可播放的清晰度", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val url = result.qualities.first().url

                // 使用 PNG 剥离 DataSource 的 HLS MediaSource
                val dsFactory = DefaultDataSource.Factory(this@PlayerActivity,
                    PngStripDataSource.Factory(PLAYBACK_USER_AGENT))
                val hlsFactory = HlsMediaSource.Factory(dsFactory)
                val mediaItem = MediaItem.fromUri(url)
                val mediaSource = hlsFactory.createMediaSource(mediaItem)

                player.setMediaSource(mediaSource)
                player.prepare()
                val startPosition = pendingResumePositionMs
                if (startPosition > 0L) {
                    prepareHlsSeek()
                    player.seekTo(startPosition)
                    pendingResumePositionMs = 0L
                }
                player.setPlaybackSpeed(playbackSpeed)
                player.playWhenReady = true
                playerView.hideController()
                loading.visibility = View.GONE
                refreshEpisodeNavigationControls()
                savePlaybackHistory()
            } catch (e: Exception) {
                if (generation != loadGeneration) return@launch
                loading.visibility = View.GONE
                Toast.makeText(this@PlayerActivity, "播放失败：${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun canPlayPrevious(): Boolean = currentIndex > 0

    private fun canPlayNext(): Boolean = currentIndex < episodes.lastIndex

    private fun playPreviousEpisode() {
        if (canPlayPrevious()) {
            savePlaybackHistory()
            pendingResumePositionMs = 0L
            loadAndPlay(currentIndex - 1)
        }
    }

    private fun playNextEpisode() {
        if (canPlayNext()) {
            savePlaybackHistory()
            pendingResumePositionMs = 0L
            loadAndPlay(currentIndex + 1)
        }
    }

    private fun bindEpisodeNavigationControls() {
        playerView.findViewById<View>(androidx.media3.ui.R.id.exo_prev)?.setOnClickListener {
            playPreviousEpisode()
        }
        playerView.findViewById<View>(androidx.media3.ui.R.id.exo_next)?.setOnClickListener {
            playNextEpisode()
        }
        refreshEpisodeNavigationControls()
    }

    private fun bindTimeBarSeekPreparation() {
        (playerView.findViewById<View>(androidx.media3.ui.R.id.exo_progress) as? TimeBar)?.addListener(
            object : TimeBar.OnScrubListener {
                override fun onScrubStart(timeBar: TimeBar, position: Long) {
                    prepareHlsSeek()
                }

                override fun onScrubMove(timeBar: TimeBar, position: Long) = Unit

                override fun onScrubStop(timeBar: TimeBar, position: Long, canceled: Boolean) {
                    if (!canceled) prepareHlsSeek()
                }
            }
        )
    }

    /**
     * Media3 样式控制栏有全屏 [exo_controls_background] 遮罩，会吞掉空白区域点击，
     * 导致 hideOnTouch 无法把事件传到 PlayerView。给背景补上点击关闭。
     */
    private fun bindControllerBlankAreaHide() {
        playerView.findViewById<View>(androidx.media3.ui.R.id.exo_controls_background)?.apply {
            isClickable = true
            isFocusable = false
            setOnClickListener {
                if (playerView.isControllerFullyVisible) {
                    playerView.hideController()
                }
            }
        }
    }

    private fun refreshEpisodeNavigationControls() {
        updateEpisodeNavigationButton(androidx.media3.ui.R.id.exo_prev, canPlayPrevious())
        updateEpisodeNavigationButton(androidx.media3.ui.R.id.exo_next, canPlayNext())
    }

    private fun updateEpisodeNavigationButton(buttonId: Int, enabled: Boolean) {
        playerView.findViewById<View>(buttonId)?.apply {
            isEnabled = enabled
            isFocusable = enabled
            alpha = if (enabled) 1f else 0.35f
        }
    }

    private fun setupGestureDetector() {
        // 获取当前亮度
        val layoutParams = window.attributes
        currentBrightness = if (layoutParams.screenBrightness < 0) 0.5f else layoutParams.screenBrightness

        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                gestureLocked = false
                gestureVertical = false
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (e1 == null) return false

                // 方向锁定：首次移动超过阈值时判定方向
                if (!gestureLocked) {
                    val absDx = Math.abs(e1.x - e2.x)
                    val absDy = Math.abs(e1.y - e2.y)
                    if (absDx < 20 && absDy < 20) return false
                    gestureLocked = true
                    gestureVertical = absDy > absDx
                }

                // 只在竖向滑动时调节亮度/音量
                if (!gestureVertical) return false

                val screenWidth = playerView.width
                val startX = e1.x
                val deltaY = e1.y - e2.y

                // 判断是左边还是右边滑动
                if (startX < screenWidth / 2) {
                    // 左边滑动 - 调整亮度
                    adjustBrightness(deltaY)
                } else {
                    // 右边滑动 - 调整音量
                    adjustVolume(deltaY)
                }
                return true
            }
        })
    }

    private fun adjustBrightness(delta: Float) {
        val sensitivity = 0.005f
        currentBrightness = (currentBrightness + delta * sensitivity).coerceIn(0.01f, 1.0f)

        val layoutParams = window.attributes
        layoutParams.screenBrightness = currentBrightness
        window.attributes = layoutParams

        // 更新UI
        val progress = (currentBrightness * 100).toInt()
        brightnessBar.progress = progress
        brightnessText.text = "$progress%"

        // 显示亮度面板
        if (!isAdjustingBrightness) {
            isAdjustingBrightness = true
            brightnessPanel.visibility = View.VISIBLE
            volumePanel.visibility = View.GONE
        }

        // 延迟隐藏
        brightnessHandler.removeCallbacksAndMessages(null)
        brightnessHandler.postDelayed({
            brightnessPanel.visibility = View.GONE
            isAdjustingBrightness = false
        }, 1500)
    }

    private fun adjustVolume(delta: Float) {
        val sensitivity = 0.008f
        val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val volumeChange = (delta * sensitivity * maxVolume).toInt()
        val newVolume = (currentVolume + volumeChange).coerceIn(0, maxVolume)

        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVolume, 0)

        // 更新UI
        val progress = (newVolume * 100 / maxVolume)
        volumeBar.progress = progress
        volumeText.text = "$progress%"

        // 显示音量面板
        if (!isAdjustingVolume) {
            isAdjustingVolume = true
            volumePanel.visibility = View.VISIBLE
            brightnessPanel.visibility = View.GONE
        }

        // 延迟隐藏
        volumeHandler.removeCallbacksAndMessages(null)
        volumeHandler.postDelayed({
            volumePanel.visibility = View.GONE
            isAdjustingVolume = false
        }, 1500)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(ev)
        if (ev.action == MotionEvent.ACTION_UP) {
            isAdjustingBrightness = false
            isAdjustingVolume = false
            gestureLocked = false
            gestureVertical = false
        }
        return super.dispatchTouchEvent(ev)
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

    companion object {
        private const val SEEK_STEP_MS = 30_000L
        private const val SEEK_COMMIT_DELAY_MS = 650L
        private const val HISTORY_SAVE_INTERVAL_MS = 5_000L
        private const val H264_CONFIG_INJECTION_SEGMENT_BUDGET = 20
        /** 控制栏显示超时；超时后自动收起进度条 */
        private const val CONTROLLER_SHOW_TIMEOUT_MS = 3_000
        private const val PLAYBACK_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }

    private fun prepareHlsSeek() {
        if (!::player.isInitialized) return
        PngStripDataSource.requestH264ConfigInjection(
            segmentBudget = H264_CONFIG_INJECTION_SEGMENT_BUDGET
        )
        player.setSeekParameters(SeekParameters.PREVIOUS_SYNC)
    }

    private fun seekBy(offsetMs: Long): Boolean {
        if (!::player.isInitialized) return false
        if (player.currentMediaItem == null || player.playbackState == Player.STATE_IDLE) return false
        val duration = player.duration
        val targetPosition = (pendingSeekPositionMs ?: player.currentPosition) + offsetMs
        val seekPosition = if (duration != C.TIME_UNSET && duration > 0L) {
            targetPosition.coerceIn(0L, (duration - 1).coerceAtLeast(0L))
        } else {
            targetPosition.coerceAtLeast(0L)
        }
        pendingSeekPositionMs = seekPosition
        playerView.showController()
        seekCommitHandler.removeCallbacks(commitPendingSeekRunnable)
        seekCommitHandler.postDelayed(commitPendingSeekRunnable, SEEK_COMMIT_DELAY_MS)
        showSpeedHint("${if (offsetMs > 0) "快进" else "后退"}到 ${formatPosition(seekPosition)}")
        return true
    }

    private fun commitPendingSeek(): Boolean {
        val seekPosition = pendingSeekPositionMs ?: return false
        pendingSeekPositionMs = null
        seekCommitHandler.removeCallbacks(commitPendingSeekRunnable)
        if (!::player.isInitialized || player.currentMediaItem == null) return false
        prepareHlsSeek()
        player.seekTo(seekPosition)
        savePlaybackHistory(seekPosition)
        showSpeedHint("跳转到 ${formatPosition(seekPosition)}")
        return true
    }

    private class HlsSeekForwardingPlayer(
        player: Player,
        private val beforeSeek: () -> Unit
    ) : ForwardingPlayer(player) {

        override fun seekTo(positionMs: Long) {
            beforeSeek()
            super.seekTo(positionMs)
        }

        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            beforeSeek()
            super.seekTo(mediaItemIndex, positionMs)
        }

        override fun seekToDefaultPosition() {
            beforeSeek()
            super.seekToDefaultPosition()
        }

        override fun seekToDefaultPosition(mediaItemIndex: Int) {
            beforeSeek()
            super.seekToDefaultPosition(mediaItemIndex)
        }

        override fun seekBack() {
            beforeSeek()
            super.seekBack()
        }

        override fun seekForward() {
            beforeSeek()
            super.seekForward()
        }

        override fun seekToPrevious() {
            beforeSeek()
            super.seekToPrevious()
        }

        override fun seekToNext() {
            beforeSeek()
            super.seekToNext()
        }
    }

    private fun savePlaybackHistory(positionOverrideMs: Long? = null) {
        if (localVideoPath.isNotEmpty()) return
        if (!::historyStore.isInitialized || !::player.isInitialized || playId.isEmpty()) return
        if (episodes.isEmpty() || currentIndex !in episodes.indices) return
        val now = System.currentTimeMillis()
        if (positionOverrideMs == null && now - lastHistorySavedAt < 1_000L) return
        val ep = episodes[currentIndex]
        val duration = player.duration.let { if (it != C.TIME_UNSET && it > 0L) it else 0L }
        val position = (positionOverrideMs ?: player.currentPosition).coerceAtLeast(0L)
        historyStore.upsert(
            WatchHistory(
                playId = playId,
                title = title,
                cover = cover,
                status = status,
                episodeNumber = ep.n,
                dataId = ep.dataid,
                episodePlayId = ep.playId,
                positionMs = position,
                durationMs = duration,
                updatedAt = now
            )
        )
        lastHistorySavedAt = now
    }

    private fun isLongPress(event: KeyEvent?): Boolean {
        return event?.isLongPress == true || (event?.repeatCount ?: 0) > 0
    }

    private fun isSeekKey(keyCode: Int): Boolean {
        return keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ||
            keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
            keyCode == KeyEvent.KEYCODE_MEDIA_REWIND ||
            keyCode == KeyEvent.KEYCODE_DPAD_LEFT
    }

    private fun seekOffsetForKey(keyCode: Int): Long {
        return if (keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ||
            keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) SEEK_STEP_MS else -SEEK_STEP_MS
    }

    private fun formatPosition(positionMs: Long): String {
        val totalSeconds = (positionMs / 1000).coerceAtLeast(0L)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val isDpadDirection = event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
            event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT
        if (speedPanel.visibility != View.VISIBLE &&
            !(isDpadDirection && playerView.isControllerFullyVisible) &&
            isSeekKey(event.keyCode)) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> if (seekBy(seekOffsetForKey(event.keyCode))) return true
                KeyEvent.ACTION_UP -> if (commitPendingSeek()) return true
            }
        }
        return super.dispatchKeyEvent(event)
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
                if (seekBy(SEEK_STEP_MS)) return true
            }
            // 后退 30s
            KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && playerView.isControllerFullyVisible && !isLongPress(event)) {
                    return super.onKeyDown(keyCode, event)
                }
                if (seekBy(-SEEK_STEP_MS)) return true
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
                playNextEpisode()
                return true
            }
            // 上一集
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                playPreviousEpisode()
                return true
            }
            KeyEvent.KEYCODE_PAGE_DOWN -> {
                playNextEpisode()
                return true
            }
            KeyEvent.KEYCODE_PAGE_UP -> {
                playPreviousEpisode()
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

    override fun onPause() {
        savePlaybackHistory()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        historyHandler.removeCallbacks(saveHistoryRunnable)
        historyHandler.postDelayed(saveHistoryRunnable, HISTORY_SAVE_INTERVAL_MS)
    }

    override fun onDestroy() {
        savePlaybackHistory()
        super.onDestroy()
        seekCommitHandler.removeCallbacks(commitPendingSeekRunnable)
        historyHandler.removeCallbacks(saveHistoryRunnable)
        player.release()
        scope.cancel()
    }
}
