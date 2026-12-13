package com.zeng133.piliplus.nativeapp.nativeui

import android.content.Context
import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.Log
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.io.File
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import com.zeng133.piliplus.nativeapp.model.DanmakuItem
import java.util.Locale
import kotlin.math.abs
import java.util.concurrent.atomic.AtomicBoolean

/** MPV SurfaceView + compact controls. Video/audio pairs are passed as PiliPlus EDL inputs. */
class MpvPlaybackView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs), SurfaceHolder.Callback {

    interface Listener {
        fun onPlaybackState(paused: Boolean, buffering: Boolean, positionMs: Long, durationMs: Long) {}
        fun onPlaybackError(message: String) {}
        fun onPlaybackDiagnostic(message: String) {}
        fun onPrevious() {}
        fun onNext() {}
        fun onSettings() {}
        fun onFullscreen() {}
        fun onFullscreenRequest(enter: Boolean) {}
    }

    private val pendingDiagnostics = ArrayList<String>()
    var listener: Listener? = null
        set(value) {
            field = value
            if (value != null && pendingDiagnostics.isNotEmpty()) {
                val messages = pendingDiagnostics.toList()
                pendingDiagnostics.clear()
                main.post { messages.forEach(value::onPlaybackDiagnostic) }
            }
        }
    private val main = Handler(Looper.getMainLooper())
    private val released = AtomicBoolean(false)
    private val surface = SurfaceView(context).apply { setBackgroundColor(Color.BLACK) }
    private val danmakuOverlay = DanmakuOverlayView(context)
    private val controls = FrameLayout(context)
    private val playButton = TextView(context)
    private val seekBar = SeekBar(context)
    private val timeLabel = TextView(context)
    private val stateLabel = TextView(context)
    private var surfaceAttached = false
    private var loadSequence = 0
    private var loadTimeoutRunnable: Runnable? = null
    private var activeLoadKind: String = "unknown"
    private val recentMpvLogs = java.util.ArrayDeque<String>()
    private var paused = true
    private var buffering = false
    private var positionMs = 0L
    private var durationMs = 0L
    private var seekingByUser = false
    private var visible = true
    private var longPressing = false
    private var gestureMode = 0
    private var gestureStartPositionMs = 0L
    private var gestureStartVolume = 100
    private var gestureStartBrightness = 0.5f
    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean {
            gestureMode = 0
            gestureStartPositionMs = positionMs
            gestureStartVolume = mpv.getPropertyInt("volume") ?: 100
            gestureStartBrightness = currentAppBrightness()
            return true
        }

        override fun onScroll(
            first: MotionEvent?,
            current: MotionEvent,
            distanceX: Float,
            distanceY: Float,
        ): Boolean {
            val start = first ?: return false
            val dx = current.x - start.x
            val dy = current.y - start.y
            if (gestureMode == 0) {
                if (abs(dx) > abs(dy) * 3f) {
                    gestureMode = 1
                } else if (abs(dy) > abs(dx) * 3f) {
                    gestureMode = when {
                        start.x < width / 3f -> 2 // brightness
                        start.x > width * 2f / 3f -> 3 // volume
                        else -> 4 // fullscreen
                    }
                } else {
                    return false
                }
            }
            when (gestureMode) {
                1 -> {
                    if (durationMs > 0L) {
                        val target = gestureStartPositionMs +
                            (dx / width.coerceAtLeast(1) * durationMs).toLong()
                        seekTo(target.coerceIn(0L, durationMs))
                        stateLabel.text = "${formatTime(target)} / ${formatTime(durationMs)}"
                    }
                }
                2 -> {
                    val value = (gestureStartBrightness - dy / (height.coerceAtLeast(1) * 3f))
                        .coerceIn(0f, 1f)
                    setAppBrightness(value)
                    stateLabel.text = "亮度 ${(value * 100).toInt()}%"
                }
                3 -> {
                    val value = (gestureStartVolume - dy / (height.coerceAtLeast(1) * 0.5f) * 100f)
                        .toInt().coerceIn(0, 100)
                    mpv.setPropertyInt("volume", value)
                    stateLabel.text = "音量 $value%"
                }
                4 -> {
                    if (dy < -dp(28).toFloat()) {
                        gestureMode = 5
                        listener?.onFullscreenRequest(true)
                    } else if (dy > dp(28).toFloat()) {
                        gestureMode = 5
                        listener?.onFullscreenRequest(false)
                    }
                }
            }
            showControls(true)
            return true
        }

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            showControls(!visible)
            if (visible) scheduleHide()
            return true
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            when {
                event.x < width / 3f -> seekBy(-5_000L)
                event.x > width * 2f / 3f -> seekBy(15_000L)
                else -> togglePause()
            }
            showControls(true)
            scheduleHide()
            return true
        }

        override fun onLongPress(event: MotionEvent) {
            longPressing = true
            mpv.setPropertyDouble("speed", 2.0)
            main.post { stateLabel.text = "2.0x" }
        }
    })

    private val mpv = MPV(context.applicationContext)
    private val hideRunnable = Runnable { showControls(false) }

    private val observer = object : MPV.EventObserver {
        override fun eventProperty(property: String) = Unit
        override fun eventProperty(property: String, value: Long) {
            if (property == "cache-buffering-state") {
                buffering = value in 1L..99L
                postState()
            }
        }
        override fun eventProperty(property: String, value: Boolean) {
            when (property) {
                "pause" -> {
                    paused = value
                    main.post { playButton.text = if (value) "▶" else "Ⅱ" }
                    postState()
                }
                "paused-for-cache", "seeking" -> {
                    buffering = value
                    postState()
                }
            }
        }
        override fun eventProperty(property: String, value: String) = Unit
        override fun eventProperty(property: String, value: Double) {
            when (property) {
                "time-pos" -> positionMs = (value * 1000.0).toLong().coerceAtLeast(0L)
                "duration" -> durationMs = (value * 1000.0).toLong().coerceAtLeast(0L)
            }
            postState()
        }
        override fun eventProperty(property: String, value: MPVNode) = Unit
        override fun event(eventId: Int, data: MPVNode) {
            if (eventId == MPV.mpvEvent.MPV_EVENT_END_FILE) {
                val reasonNode = data["reason"]
                val errorNode = data["error"]
                val reason = reasonNode?.asInt()?.toInt()
                val reasonText = reasonNode?.asString()?.lowercase()
                val error = errorNode?.asInt()?.toInt()
                    ?: errorNode?.asString()?.toIntOrNull()
                val failed = reason == 4 || reasonText == "error" || (error != null && error < 0)
                val details = data.toJson()
                rememberMpvLog("EVENT_END_FILE: $details")
                main.post {
                    if (released.get()) return@post
                    if (failed) {
                        cancelLoadTimeout()
                        buffering = false
                        paused = true
                        postState()
                        listener?.onPlaybackError("libmpv 播放错误：$details")
                    }
                }
            }
            if (eventId == MPV.mpvEvent.MPV_EVENT_START_FILE) {
                rememberMpvLog("EVENT_START_FILE: ${data.toJson()}")
            }
            if (eventId == MPV.mpvEvent.MPV_EVENT_FILE_LOADED) {
                rememberMpvLog("EVENT_FILE_LOADED: ${data.toJson()}")
                main.post {
                    if (released.get()) return@post
                    cancelLoadTimeout()
                    durationMs = ((mpv.getPropertyDouble("duration") ?: 0.0) * 1000.0).toLong()
                    buffering = false
                    if (activeLoadKind.contains("单视频轨诊断")) {
                        listener?.onPlaybackDiagnostic("单视频轨已经成功打开；这说明 CDN/HTTP 基本可达，问题集中在 DASH 音视频 EDL 合流路径。当前诊断播放可能没有声音。")
                    }
                    postState()
                    showControls(true)
                    scheduleHide()
                }
            }
        }
    }

    private val logObserver = object : MPV.LogObserver {
        override fun logMessage(prefix: String, level: Int, text: String) {
            // Keep the detailed libmpv reason visible. Retry still happens only once
            // through END_FILE, not for every HTTP/demux log line.
            val trimmed = text.trim()
            val relevant = level <= MPV.mpvLogLevel.MPV_LOG_LEVEL_INFO ||
                prefix.contains("ffmpeg", true) || prefix.contains("stream", true) ||
                prefix.contains("demux", true) || prefix.contains("edl", true)
            if (relevant && trimmed.isNotEmpty()) {
                val message = "$prefix: $trimmed".take(700)
                rememberMpvLog("L$level $message")
                if (level <= MPV.mpvLogLevel.MPV_LOG_LEVEL_ERROR) {
                    Log.e("PiliPlus-MPV", message)
                    emitDiagnostic(message)
                } else if (level <= MPV.mpvLogLevel.MPV_LOG_LEVEL_WARN) {
                    Log.w("PiliPlus-MPV", message)
                    emitDiagnostic(message)
                } else {
                    Log.i("PiliPlus-MPV", message)
                }
            }
        }
    }

    private fun rememberMpvLog(message: String) {
        synchronized(recentMpvLogs) {
            if (recentMpvLogs.size >= 24) recentMpvLogs.removeFirst()
            recentMpvLogs.addLast(message.take(500))
        }
    }

    private fun recentMpvLogSummary(): String = synchronized(recentMpvLogs) {
        recentMpvLogs.toList().takeLast(12).joinToString(" || ")
    }

    private fun emitDiagnostic(message: String) {
        main.post {
            val current = listener
            if (current != null) current.onPlaybackDiagnostic(message)
            else if (pendingDiagnostics.size < 8) pendingDiagnostics.add(message)
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        surface.keepScreenOn = true
        surface.setOnTouchListener { _, event ->
            gestureDetector.onTouchEvent(event)
            if (event.action == MotionEvent.ACTION_UP || event.action == MotionEvent.ACTION_CANCEL) {
                if (longPressing) {
                    longPressing = false
                    mpv.setPropertyDouble("speed", 1.0)
                }
                if (gestureMode != 0) {
                    gestureMode = 0
                    main.postDelayed({ if (!longPressing) stateLabel.text = "" }, 650)
                }
            }
            true
        }
        addView(surface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(danmakuOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        buildControls()
        addView(controls, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        mpv.addObserver(observer)
        mpv.addLogObserver(logObserver)
        // Align the MPV core defaults with PiliPlus' media_kit NativePlayer.
        // The original Android VideoController keeps VO disabled until a Surface
        // is attached, then switches to GPU output.
        setRuntimeOption("idle", "yes")
        setRuntimeOption("pause", "yes")
        setRuntimeOption("vid", "no")
        setRuntimeOption("vo", "null")
        setRuntimeOption("hwdec", "auto-safe")
        setRuntimeOption("video-sync", "display-resample")
        setRuntimeOption("autosync", "30")
        setRuntimeOption("ao", "opensles,aaudio,audiotrack")
        setRuntimeOption("interpolation", "no")
        setRuntimeOption("scale", "bilinear")
        setRuntimeOption("dscale", "bilinear")
        setRuntimeOption("dither", "no")
        setRuntimeOption("cache", "yes")
        setRuntimeOption("cache-on-disk", "yes")
        setRuntimeOption("cache-secs", "16")
        setRuntimeOption("demuxer-hysteresis-secs", "10.667")
        setRuntimeOption("demuxer-max-bytes", "4194304")
        setRuntimeOption("demuxer-max-back-bytes", "4194304")
        setRuntimeOption("hr-seek", "yes")
        setRuntimeOption("hr-seek-framedrop", "no")
        setRuntimeOption("correct-downscaling", "no")
        setRuntimeOption("linear-downscaling", "no")
        setRuntimeOption("sigmoid-upscaling", "no")
        setRuntimeOption("hdr-compute-peak", "no")
        setRuntimeOption("keep-open", "yes")
        setRuntimeOption("audio-display", "no")
        setRuntimeOption("network-timeout", "5")
        setRuntimeOption("force-window", "no")
        setRuntimeOption("user-agent", PC_USER_AGENT)
        setRuntimeOption("referrer", BILIBILI_REFERER)
        mpv.observeProperty("time-pos", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("duration", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("pause", MPV.mpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("paused-for-cache", MPV.mpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("seeking", MPV.mpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("cache-buffering-state", MPV.mpvFormat.MPV_FORMAT_INT64)

        // Register after MPV has been created so an already-live Surface is attached.
        surface.holder.addCallback(this)
    }

    private fun currentAppBrightness(): Float {
        val activity = context as? Activity ?: return 0.5f
        val value = activity.window.attributes.screenBrightness
        return if (value in 0f..1f) value else 0.5f
    }

    private fun setAppBrightness(value: Float) {
        val activity = context as? Activity ?: return
        val params = activity.window.attributes
        params.screenBrightness = value.coerceIn(0f, 1f)
        activity.window.attributes = params
    }

    private fun setRuntimeOption(name: String, value: String) {
        runCatching {
            // Match media_kit's setPropertyString/setHeader path.
            val result = mpv.setPropertyString(name, value)
            if (result < 0) {
                emitDiagnostic("MPV 配置 $name=$value 失败：${mpv.errorString(result)}")
            }
        }.onFailure {
            emitDiagnostic("MPV 配置 $name=$value 异常：${it.message}")
        }
    }

    private fun buildControls() {
        val center = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        addTransport(center, "|◀", 42) { listener?.onPrevious() }
        addTransport(center, "↶5", 44) { seekBy(-5_000L) }
        playButton.apply {
            text = "▶"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
            setOnClickListener { togglePause() }
        }
        center.addView(playButton, LinearLayout.LayoutParams(dp(54), dp(54)).apply {
            leftMargin = dp(5); rightMargin = dp(5)
        })
        addTransport(center, "↷15", 44) { seekBy(15_000L) }
        addTransport(center, "▶|", 42) { listener?.onNext() }
        controls.addView(center, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER
        })

        val bottom = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(7))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00000000, 0xb0000000.toInt()))
        }
        seekBar.max = 1000
        seekBar.progressTintList = android.content.res.ColorStateList.valueOf(0xff00a1d6.toInt())
        seekBar.thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser && durationMs > 0) timeLabel.text =
                    "${formatTime(durationMs * progress / 1000L)}  ·  ${formatTime(durationMs)}"
            }
            override fun onStartTrackingTouch(bar: SeekBar) {
                seekingByUser = true
                main.removeCallbacks(hideRunnable)
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                if (durationMs > 0) seekTo(durationMs * bar.progress / 1000L)
                seekingByUser = false
                scheduleHide()
            }
        })
        bottom.addView(seekBar, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(26)))
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        timeLabel.text = "00:00  ·  00:00"
        timeLabel.textSize = 13f
        timeLabel.setTextColor(Color.WHITE)
        row.addView(timeLabel, LinearLayout.LayoutParams(0, dp(28), 1f))
        stateLabel.textSize = 11f
        stateLabel.setTextColor(0xffcfcfcf.toInt())
        row.addView(stateLabel)
        addTransport(row, "弹", 38) {
            val enabled = !danmakuOverlay.isDanmakuEnabled()
            danmakuOverlay.setDanmakuEnabled(enabled)
            stateLabel.text = if (enabled) "弹幕已开启" else "弹幕已关闭"
            main.postDelayed({ if (!longPressing) stateLabel.text = "" }, 900)
        }
        addTransport(row, "⚙", 38) { listener?.onSettings() }
        addTransport(row, "⛶", 38) { listener?.onFullscreen() }
        bottom.addView(row)
        controls.addView(bottom, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM
        })
    }

    private fun addTransport(parent: LinearLayout, label: String, widthDp: Int, action: () -> Unit) {
        val view = TextView(context).apply {
            text = label
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setOnClickListener { action(); scheduleHide() }
        }
        parent.addView(view, LinearLayout.LayoutParams(dp(widthDp), dp(54)))
    }

    fun playNetwork(videoUrl: String, audioUrl: String?, kindOverride: String? = null) {
        if (released.get()) return
        val source = if (audioUrl.isNullOrBlank()) videoUrl else buildEdl(videoUrl, audioUrl)
        val kind = kindOverride ?: if (audioUrl.isNullOrBlank()) "DASH 单轨" else "DASH 音视频双轨"
        loadSource(source, kind)
    }

    fun playLegacySegments(urls: List<String>) {
        if (released.get() || urls.isEmpty()) return
        val segments = urls.joinToString(";") { url ->
            val bytes = url.toByteArray(Charsets.UTF_8).size
            "!no_chapters;%$bytes%$url"
        }
        val source = "edl://$segments"
        loadSource(source, "DURL ${urls.size} 段")
    }

    private fun loadSource(source: String, kind: String) {
        if (released.get()) return
        val sequence = ++loadSequence
        cancelLoadTimeout()
        val hosts = Regex("https?://([^/:;]+)").findAll(source)
            .map { it.groupValues[1] }.distinct().take(4).joinToString(",")
        val description = "$kind；host=${hosts.ifBlank { "unknown" }}；sourceLength=${source.length}"
        activeLoadKind = kind
        val timeout = Runnable {
            if (released.get() || sequence != loadSequence) return@Runnable
            loadTimeoutRunnable = null
            buffering = false
            val idle = runCatching { mpv.getPropertyBoolean("idle-active") }.getOrNull()
            val coreIdle = runCatching { mpv.getPropertyBoolean("core-idle") }.getOrNull()
            val cache = runCatching { mpv.getPropertyLong("cache-buffering-state") }.getOrNull()
            val cacheTime = runCatching { mpv.getPropertyDouble("demuxer-cache-time") }.getOrNull()
            val demuxer = runCatching { mpv.getPropertyString("demuxer") }.getOrNull()
            val format = runCatching { mpv.getPropertyString("file-format") }.getOrNull()
            val path = runCatching { mpv.getPropertyString("path") }.getOrNull()
            val streamPath = runCatching { mpv.getPropertyString("stream-open-filename") }.getOrNull()
            val playlistPos = runCatching { mpv.getPropertyInt("playlist-pos") }.getOrNull()
            val playlistCount = runCatching { mpv.getPropertyInt("playlist-count") }.getOrNull()
            val cachedPause = runCatching { mpv.getPropertyBoolean("paused-for-cache") }.getOrNull()
            val networkTimeout = runCatching { mpv.getPropertyString("network-timeout") }.getOrNull()
            val logs = recentMpvLogSummary()
            val message = "MPV 载入超时（12秒）；$description；idle=$idle；core-idle=$coreIdle；paused-for-cache=$cachedPause；demuxer=${demuxer ?: "<empty>"}；format=${format ?: "<empty>"}；path=${path ?: "<empty>"}；stream=${streamPath ?: "<empty>"}；playlist=$playlistPos/$playlistCount；cache=${cache ?: "null"}；cacheTime=${cacheTime ?: "null"}；networkTimeout=${networkTimeout ?: "null"}；logs=$logs"
            Log.e("PiliPlus-MPV", message)
            postState()
            emitDiagnostic(message)
            listener?.onPlaybackError(message)
        }
        loadTimeoutRunnable = timeout
        main.postDelayed(timeout, 12_000L)

        try {
            // Match media_kit NativePlayer.open(): stop, clear, pause, then
            // load a one-entry playlist file. PiliPlus' implementation uses
            // mpv_command("loadlist") rather than loadfile for every Media.
            checkCommand("stop")
            checkCommand("playlist-clear")
            checkCommand("playlist-play-index", "none")
            checkProperty(mpv.setPropertyBoolean("pause", true), "暂停旧媒体")
            val playlistFile = File.createTempFile("piliplus-mpv-", ".playlist", context.filesDir)
            playlistFile.writeText(source, Charsets.UTF_8)
            // The one-line playlist entry is an EDL URI (edl://...), not an
            // ordinary HTTP URL. mpv treats special schemes loaded from a
            // playlist as unsafe by default and rejects them with
            // "Refusing to load potentially unsafe URL from a playlist".
            // This playlist is created inside this app's private filesDir from
            // the Bilibili playurl response; allow its EDL entry to be opened.
            checkProperty(
                mpv.setPropertyBoolean("load-unsafe-playlists", true),
                "允许加载应用生成的 EDL 播放列表",
            )
            val result = mpv.command("loadlist", playlistFile.absolutePath, "append")
            if (result < 0) {
                playlistFile.delete()
                throw IllegalStateException("MPV loadlist 失败：${mpv.errorString(result)}")
            }
            // MPV reads the playlist asynchronously. Keep the file alive long
            // enough to cover the same hand-off window as media_kit.
            main.postDelayed({ runCatching { playlistFile.delete() } }, 5_000L)
            checkProperty(mpv.setPropertyBoolean("pause", false), "启动播放")
            checkProperty(mpv.setPropertyInt("playlist-pos", 0), "选择第一个媒体")
            Log.i("PiliPlus-MPV", "loadlist accepted: $description")
        } catch (error: Throwable) {
            cancelLoadTimeout()
            buffering = false
            paused = true
            val message = error.message ?: error.javaClass.simpleName
            Log.e("PiliPlus-MPV", message, error)
            emitDiagnostic(message)
            listener?.onPlaybackError(message)
            return
        }

        buffering = true
        paused = false
        playButton.text = "Ⅱ"
        showControls(true)
        scheduleHide()
        postState()
    }

    private fun checkCommand(vararg args: String) {
        val result = mpv.command(*args)
        if (result < 0) throw IllegalStateException("MPV ${args.joinToString(" ")} 失败：${mpv.errorString(result)}")
    }

    private fun checkProperty(result: Int, action: String) {
        if (result < 0) throw IllegalStateException("$action 失败：${mpv.errorString(result)}")
    }

    private fun cancelLoadTimeout() {
        loadTimeoutRunnable?.let(main::removeCallbacks)
        loadTimeoutRunnable = null
    }

    private fun buildEdl(videoUrl: String, audioUrl: String): String {
        // Exact source expression used by PiliPlus media_kit: video stream,
        // followed by a new_stream header and the independent audio source.
        // Bilibili CDN URLs are ASCII, so String.length matches the original.
        return "edl://!no_chapters;%${videoUrl.length}%$videoUrl;!new_stream;!no_chapters;%${audioUrl.length}%$audioUrl"
    }

    fun togglePause() {
        if (released.get()) return
        val next = !(mpv.getPropertyBoolean("pause") ?: paused)
        mpv.setPropertyBoolean("pause", next)
        paused = next
        playButton.text = if (next) "▶" else "Ⅱ"
        showControls(true)
        scheduleHide()
        postState()
    }

    fun stop() {
        if (released.get()) return
        loadSequence++
        cancelLoadTimeout()
        runCatching { mpv.command("stop") }
        paused = true
        buffering = false
        positionMs = 0L
        durationMs = 0L
        main.post {
            playButton.text = "▶"
            seekBar.progress = 0
            timeLabel.text = "00:00  ·  00:00"
            stateLabel.text = ""
            listener?.onPlaybackState(true, false, 0L, 0L)
        }
    }

    fun clear() = stop()

    fun pause() {
        if (!released.get()) mpv.setPropertyBoolean("pause", true)
    }

    fun play() {
        if (!released.get()) mpv.setPropertyBoolean("pause", false)
    }

    fun seekTo(positionMs: Long) {
        if (released.get()) return
        mpv.command("seek", (positionMs.coerceAtLeast(0L) / 1000.0).toString(), "absolute+exact")
    }

    private fun seekBy(deltaMs: Long) {
        val current = mpv.getPropertyDouble("time-pos") ?: (positionMs / 1000.0)
        val max = durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
        seekTo(((current * 1000.0).toLong() + deltaMs).coerceIn(0L, max))
    }

    fun setDanmakuItems(items: List<DanmakuItem>) {
        if (released.get()) return
        danmakuOverlay.setDanmaku(items)
    }

    fun setDanmakuEnabled(enabled: Boolean) {
        if (released.get()) return
        danmakuOverlay.setDanmakuEnabled(enabled)
    }

    data class Track(
        val id: Int,
        val type: String,
        val title: String,
        val language: String,
        val codec: String,
        val selected: Boolean,
        val external: Boolean,
    )

    /** Read MPV's current track-list (audio/subtitle/video). */
    fun getTracks(): List<Track> {
        if (released.get()) return emptyList()
        val nodes = runCatching { mpv.getPropertyNode("track-list")?.asArray() }.getOrNull()
            ?: return emptyList()
        return nodes.mapNotNull { node ->
            val map = node.asMap() ?: return@mapNotNull null
            val id = map["id"]?.asInt()?.toInt() ?: return@mapNotNull null
            val type = map["type"]?.asString().orEmpty()
            if (type != "audio" && type != "sub" && type != "video") return@mapNotNull null
            Track(
                id = id,
                type = type,
                title = map["title"]?.asString().orEmpty(),
                language = map["lang"]?.asString().orEmpty(),
                codec = map["codec"]?.asString().orEmpty(),
                selected = map["selected"]?.asBoolean() ?: false,
                external = map["external"]?.asBoolean() ?: false,
            )
        }
    }

    fun selectAudioTrack(id: Int?) {
        if (released.get()) return
        mpv.setPropertyString("aid", id?.toString() ?: "no")
    }

    fun selectSubtitleTrack(id: Int?) {
        if (released.get()) return
        mpv.setPropertyString("sid", id?.toString() ?: "no")
    }

    fun setVideoAspect(value: String) {
        if (released.get()) return
        mpv.setPropertyString("video-aspect-override", value)
    }

    fun setVolumePercent(percent: Int) {
        mpv.setPropertyInt("volume", percent.coerceIn(0, 100))
    }

    fun setPlaybackSpeed(speed: Double) {
        mpv.setPropertyDouble("speed", speed.coerceIn(0.25, 4.0))
    }

    private fun postState() {
        main.post {
            if (released.get()) return@post
            danmakuOverlay.setPosition(positionMs)
            if (!seekingByUser) {
                seekBar.progress = if (durationMs > 0L)
                    (positionMs * 1000L / durationMs).toInt().coerceIn(0, 1000) else 0
                timeLabel.text = "${formatTime(positionMs)}  ·  ${formatTime(durationMs)}"
            }
            if (buffering) stateLabel.text = "正在缓冲"
            listener?.onPlaybackState(paused, buffering, positionMs, durationMs)
        }
    }

    private fun showControls(show: Boolean) {
        visible = show
        controls.animate().cancel()
        controls.animate().alpha(if (show) 1f else 0f).setDuration(150).start()
        controls.isEnabled = show
    }

    private fun scheduleHide() {
        main.removeCallbacks(hideRunnable)
        main.postDelayed(hideRunnable, 4_000)
    }

    private fun formatTime(ms: Long): String {
        val seconds = ms.coerceAtLeast(0L) / 1000L
        return String.format(Locale.US, "%02d:%02d", seconds / 60L, seconds % 60L)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (released.get()) return
        runCatching {
            mpv.attachSurface(holder.surface)
            surfaceAttached = true
            // Match media_kit_video's Android controller sequence. In
            // particular, set the native surface/window before enabling VO.
            setRuntimeOption("vo", "null")
            setRuntimeOption("hwdec", "auto-safe")
            setRuntimeOption("vid", "auto")
            setRuntimeOption("opengl-es", "yes")
            setRuntimeOption("force-window", "yes")
            setRuntimeOption("gpu-context", "android")
            setRuntimeOption("sub-use-margins", "no")
            setRuntimeOption("sub-font-provider", "none")
            setRuntimeOption("sub-scale-with-window", "yes")
            setRuntimeOption("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1")
            setRuntimeOption("vo", "gpu")
        }.onFailure { listener?.onPlaybackError("libmpv 渲染初始化失败：${it.message}") }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (!surfaceAttached || released.get()) return
        mpv.setPropertyString("android-surface-size", "${width}x${height}")
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (released.get() || !surfaceAttached) return
        runCatching {
            setRuntimeOption("vo", "null")
            setRuntimeOption("force-window", "no")
            mpv.detachSurface()
        }
        surfaceAttached = false
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        loadSequence++
        loadTimeoutRunnable = null
        main.removeCallbacksAndMessages(null)
        runCatching { surface.holder.removeCallback(this) }
        runCatching { if (surfaceAttached) mpv.detachSurface() }
        runCatching { mpv.removeObserver(observer) }
        runCatching { mpv.removeLogObserver(logObserver) }
        Thread({ runCatching { mpv.close() } }, "MpvPlayback-release").apply {
            isDaemon = true
            start()
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val PC_USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.2 Safari/605.1.15"
        private const val BILIBILI_REFERER = "https://www.bilibili.com"
    }
}
