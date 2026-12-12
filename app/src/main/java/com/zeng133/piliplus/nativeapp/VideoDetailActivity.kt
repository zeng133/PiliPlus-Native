package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.data.VideoRepository
import com.zeng133.piliplus.nativeapp.model.PlayStream
import com.zeng133.piliplus.nativeapp.model.VideoDetail
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors

/** Native video detail screen. Player rendering is a separate migration step. */
class VideoDetailActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var repository: VideoRepository
    private lateinit var http: BiliHttpClient
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private lateinit var playerView: PlayerView
    private var player: ExoPlayer? = null
    private var detail: VideoDetail? = null
    private var selectedCid = 0L
    private var selectedQuality = 80
    private var stream: PlayStream? = null
    private var loadingStream = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sessions = AccountSessionStore(this)
        http = BiliHttpClient(sessions)
        repository = VideoRepository(http)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(android.R.attr.colorBackground, 0xff303030.toInt()))
        }
        val toolbar = TextView(this).apply {
            text = "‹    视频详情"
            textSize = 20f
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setTextColor(color(android.R.attr.textColorPrimary, -1))
            setOnClickListener { finish() }
        }
        root.addView(toolbar)
        playerView = PlayerView(this).apply {
            useController = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setBackgroundColor(0xff000000.toInt())
        }
        root.addView(playerView, LinearLayout.LayoutParams(-1, dp(220)))
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(28))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        status = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setTextColor(color(android.R.attr.textColorSecondary, 0xffaaaaaa.toInt()))
        }
        root.addView(status)
        setContentView(root)
        player = ExoPlayer.Builder(this).build().also { exo ->
            playerView.player = exo
            exo.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    status.text = "播放失败：" + error.errorCodeName + "（" + (error.message ?: "") + "）"
                }
            })
        }

        val bvid = intent.getStringExtra("bvid").orEmpty()
        selectedCid = intent.getLongExtra("cid", 0L)
        if (bvid.isBlank()) {
            status.text = "缺少视频 BV 号"
            return
        }
        status.text = "正在加载视频详情…"
        io.execute {
            val result = runCatching { repository.loadDetail(bvid, sessions.activeAccountId()) }
            main.post {
                result.onSuccess { video ->
                    detail = video
                    if (selectedCid == 0L) selectedCid = video.pages.firstOrNull()?.cid ?: 0L
                    renderDetail(video)
                    loadStream()
                }.onFailure {
                    status.text = "视频详情加载失败：${it.message}"
                }
            }
        }
    }

    private fun renderDetail(video: VideoDetail) {
        content.removeAllViews()
        addText(video.title, 20f, true)
        addText("${video.ownerName}  ·  ${compact(video.viewCount)}播放  ·  ${compact(video.danmakuCount)}弹幕", 13f)
        addText("BV：${video.bvid}    AV：${video.aid}", 12f)
        addText("点赞 ${compact(video.likeCount)}    投币 ${compact(video.coinCount)}    收藏 ${compact(video.favoriteCount)}", 13f)
        addText(video.description.ifBlank { "暂无简介" }, 14f)
        if (video.pages.size > 1) {
            addText("分P选择", 17f, true)
            video.pages.forEach { page ->
                val button = Button(this).apply {
                    text = "P${page.page}  ${page.title}  (${formatDuration(page.durationSeconds)})"
                    isAllCaps = false
                    setOnClickListener {
                        selectedCid = page.cid
                        stream = null
                        renderDetail(video)
                        loadStream()
                    }
                }
                content.addView(button, LinearLayout.LayoutParams(-1, dp(44)))
            }
        }
        addText("播放清晰度", 17f, true)
        addText("正在获取可用清晰度…", 13f)
    }

    private fun loadStream() {
        if (loadingStream || selectedCid <= 0) return
        loadingStream = true
        status.text = "正在获取播放地址…"
        val video = detail ?: return
        val accountId = AccountSessionStore(this).activeAccountId()
        val cid = selectedCid
        val quality = selectedQuality
        io.execute {
            val result = runCatching {
                repository.loadPlayStream(video.bvid, video.aid, cid, quality, accountId)
            }
            main.post {
                loadingStream = false
                result.onSuccess {
                    stream = it
                    status.text = "已获取播放流信息"
                    renderStream(it)
                }.onFailure {
                    status.text = "播放信息获取失败：${it.message}"
                }
            }
        }
    }

    private fun renderStream(value: PlayStream) {
        val heading = TextView(this).apply {
            text = "当前返回清晰度：${qualityName(value.quality)}"
            textSize = 14f
            setTextColor(color(android.R.attr.textColorPrimary, -1))
            setPadding(0, dp(8), 0, dp(8))
        }
        content.addView(heading)
        value.acceptedQualities.forEach { quality ->
            val button = Button(this).apply {
                text = quality.description.ifBlank { qualityName(quality.id) }
                isAllCaps = false
                isEnabled = quality.id != selectedQuality
                setOnClickListener {
                    selectedQuality = quality.id
                    stream = null
                    detail?.let(::renderDetail)
                    loadStream()
                }
            }
            content.addView(button, LinearLayout.LayoutParams(-1, dp(42)))
        }
        addText("视频编码：${value.videoStreams.joinToString { it.codecs.ifBlank { "未知" } }}", 12f)
        addText("音频轨道：${value.audioStreams.size} 条", 12f)
        addText("视频轨道：${value.videoStreams.size} 条", 12f)
        addText("播放时长：${formatDuration(value.durationSeconds)}", 12f)
        preparePlayback(value)
    }

    private fun preparePlayback(value: PlayStream) {
        val exo = player ?: return
        val video = value.videoStreams.maxByOrNull { it.bandwidth } ?: run {
            status.text = "没有可用的视频轨道"
            return
        }
        val audio = value.audioStreams.maxByOrNull { it.bandwidth }
        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android 8.0.0) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(mapOf("Referer" to "https://www.bilibili.com/", "Origin" to "https://www.bilibili.com", "Accept" to "*/*"))
        val factory = ProgressiveMediaSource.Factory(dataSourceFactory)
        val videoSource = factory.createMediaSource(MediaItem.fromUri(video.url))
        val source = if (audio != null) MergingMediaSource(videoSource, factory.createMediaSource(MediaItem.fromUri(audio.url))) else videoSource
        exo.setMediaSource(source)
        exo.prepare()
        exo.playWhenReady = true
        status.text = "正在缓冲：" + qualityName(value.quality)
    }

    private fun addText(value: String, size: Float, bold: Boolean = false) {
        val view = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color(android.R.attr.textColorPrimary, -1))
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(7), 0, dp(7))
        }
        content.addView(view)
    }

    private fun qualityName(id: Int): String = when (id) {
        127 -> "8K"
        126 -> "杜比视界"
        125 -> "HDR"
        120 -> "4K"
        116 -> "1080P 60帧"
        112 -> "1080P 高码率"
        80 -> "1080P"
        74 -> "720P 60帧"
        64 -> "720P"
        32 -> "480P"
        16 -> "360P"
        else -> "${id}P"
    }

    private fun compact(value: Long): String = when {
        value >= 100_000_000 -> "${value / 100_000_000}亿"
        value >= 10_000 -> "${value / 10_000}万"
        else -> value.toString()
    }

    private fun formatDuration(seconds: Int): String =
        "%d:%02d".format(seconds / 60, seconds % 60)

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun color(attribute: Int, fallback: Int): Int {
        val value = android.util.TypedValue()
        return if (theme.resolveAttribute(attribute, value, true)) value.data else fallback
    }

    override fun onDestroy() {
        io.shutdownNow()
        playerView.player = null
        player?.release()
        player = null
        http.close()
        super.onDestroy()
    }
}
