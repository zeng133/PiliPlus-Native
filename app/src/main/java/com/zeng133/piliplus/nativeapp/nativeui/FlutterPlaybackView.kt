package com.zeng133.piliplus.nativeapp.nativeui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.AudioManager
import android.view.Gravity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.AttributeSet
import android.util.Log
import android.view.View
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import com.zeng133.piliplus.nativeapp.AppDiagnostics
import com.zeng133.piliplus.nativeapp.PlayerSettingsStore
import com.zeng133.piliplus.nativeapp.model.DanmakuItem
import com.zeng133.piliplus.nativeapp.model.MediaStream
import io.flutter.embedding.android.FlutterFragment
import io.flutter.embedding.android.RenderMode
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.FlutterEngineCache
import io.flutter.embedding.engine.dart.DartExecutor
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.common.StandardMethodCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** The one Flutter-rendered surface in the native application: video playback. */
class FlutterPlaybackView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    interface Listener {
        fun onPlaybackState(paused: Boolean, buffering: Boolean, positionMs: Long, durationMs: Long) {}
        fun onPlaybackError(message: String) {}
        fun onPlaybackDiagnostic(message: String) {}
        fun onPrevious() {}
        fun onNext() {}
        fun onSettings() {}
        fun onFullscreen(isVerticalVideo: Boolean) {}
        fun onFullscreenRequest(enter: Boolean, isVerticalVideo: Boolean) {}
        fun onBack() {}
        fun onHome() {}
        fun onAudioTracks() {}
        fun onCast() {}
        fun onToggleDanmaku(enabled: Boolean) {}
        fun onPictureInPicture() {}
        fun onEpisodes() {}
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

    var listener: Listener? = null

    private val main = Handler(Looper.getMainLooper())
    private val released = AtomicBoolean(false)
    private val engineId = "piliplus-native-player-${UUID.randomUUID()}"
    private val fragmentTag = engineId
    private val fragmentContainer = FrameLayout(context).apply {
        id = View.generateViewId()
        setBackgroundColor(Color.BLACK)
    }
    private val danmakuOverlay = DanmakuOverlayView(context)
    private val hiddenProgressOverlay = HiddenProgressOverlayView(context)
    private var engine: FlutterEngine? = null
    private var channel: MethodChannel? = null
    private var commandChannel: MethodChannel? = null
    private var fragment: FlutterFragment? = null
    private var fragmentLifecycleCallback: FragmentManager.FragmentLifecycleCallbacks? = null
    private var attachmentQueued = false
    private var ready = false
    @Volatile private var danmakuEnabledState = true
    private data class HostCommand(val method: String, val arguments: Any?)
    private val commandLock = Any()
    private val commandQueue = ArrayDeque<HostCommand>()
    // Dart keeps one pollCommand call pending; complete it immediately when
    // the next native command arrives instead of making Dart poll every 200ms.
    private var pendingPollResult: MethodChannel.Result? = null
    private val tracks = LinkedHashMap<String, List<Track>>()
    private val destroyFallback = Runnable { destroyEngine() }

    /**
     * The original PiliPlus player owns gestures that start on the video
     * surface. Stop CoordinatorLayout/AppBarLayout/NestedScrollView from
     * stealing vertical brightness/volume and horizontal seek gestures.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val terminal = event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        if (event.actionMasked == MotionEvent.ACTION_DOWN ||
            event.actionMasked == MotionEvent.ACTION_POINTER_DOWN
        ) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        val handled = super.dispatchTouchEvent(event)
        if (terminal) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return handled
    }

    init {
        setBackgroundColor(Color.BLACK)
        clipChildren = true
        val playerSettings = PlayerSettingsStore(context)
        danmakuOverlay.setRenderConfig(
            fontScale = playerSettings.danmakuFontScalePercent / 100f,
            opacity = playerSettings.danmakuOpacityPercent / 100f,
            maxLanes = playerSettings.danmakuMaxLanes,
        )
        addView(fragmentContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // Match the original ProgressBar geometry:
        // max(2 * thumbRadius, barHeight) = max(5dp, 3.5dp) = 5dp,
        // with Positioned(bottom: -2.2) and the player Stack clipping overflow.
        val density = resources.displayMetrics.density
        val progressOverlayHeight = (5f * density + 0.5f).toInt().coerceAtLeast(5)
        addView(
            hiddenProgressOverlay,
            LayoutParams(LayoutParams.MATCH_PARENT, progressOverlayHeight, Gravity.BOTTOM).apply {
                bottomMargin = -((2.2f * density + 0.5f).toInt())
            },
        )
    }

    /**
     * Prepare the Flutter runtime before a play URL is ready. FlutterEngine's
     * first construction loads the native Flutter library and starts the Dart
     * VM, so do that during detail loading rather than on the buffering path.
     */
    fun prepare() {
        if (released.get()) return
        AppDiagnostics.log("FLUTTER_BRIDGE", "prepare requested engineExists=${engine != null} attached=$attachmentQueued")
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { prepare() }
            return
        }
        attach()
    }

    /**
     * FragmentManager.commit() is asynchronous; never block the detail page
     * with commitNow() while Flutter is being attached.
     */
    fun attach() {
        if (released.get() || fragment != null || attachmentQueued) return
        AppDiagnostics.log("FLUTTER_BRIDGE", "attach begin onMainThread=${Looper.myLooper() == Looper.getMainLooper()}")
        val host = context as? FragmentActivity
            ?: throw IllegalStateException("FlutterPlaybackView requires FragmentActivity")
        if (host.isFinishing || host.isDestroyed) return

        attachmentQueued = true
        try {
            // media_kit's AndroidHelper.ensureInitialized() polls this native
            // JavaVM pointer synchronously. Force the helper class to load and
            // initialize before Dart main can call MediaKit.ensureInitialized().
            val helperStart = SystemClock.elapsedRealtime()
            AppDiagnostics.log("MPV_ANDROID_HELPER", "loading MediaKitAndroidHelper before FlutterEngine/Dart")
            val helperClass = Class.forName(
                "com.alexmercerind.mediakitandroidhelper.MediaKitAndroidHelper",
                true,
                context.classLoader,
            )
            helperClass.getMethod(
                "setApplicationContextJava",
                Context::class.java,
            ).invoke(null, context.applicationContext)
            AppDiagnostics.log(
                "MPV_ANDROID_HELPER",
                "helper class loaded and application context registered elapsedMs=${SystemClock.elapsedRealtime() - helperStart}"
            )

            val engineStart = SystemClock.elapsedRealtime()
            Log.i("PiliPlusPlayer", "FlutterEngine create begin")
            AppDiagnostics.log("FLUTTER_ENGINE", "create begin")
            val flutterEngine = FlutterEngine(context.applicationContext)
            flutterEngine.platformViewsController.registry.registerViewFactory(
                DANMAKU_VIEW_TYPE,
                object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
                    override fun create(
                        context: Context,
                        viewId: Int,
                        args: Any?,
                    ): PlatformView {
                        return object : PlatformView {
                            override fun getView(): View = danmakuOverlay
                            override fun dispose() = Unit
                        }
                    }
                },
            )
            // Flutter's generated registrant is not consistently picked up by
            // the cached-engine add-to-app path. Explicitly guarantee that the
            // two media_kit Android plugins are installed before Dart starts.
            registerRequiredMediaKitPlugin(
                flutterEngine,
                "com.alexmercerind.media_kit_libs_android_video.MediaKitLibsAndroidVideoPlugin",
            )
            registerRequiredMediaKitPlugin(
                flutterEngine,
                "com.alexmercerind.media_kit_video.MediaKitVideoPlugin",
            )
            val engineElapsed = SystemClock.elapsedRealtime() - engineStart
            Log.i("PiliPlusPlayer", "FlutterEngine create completed in $engineElapsed ms")
            AppDiagnostics.log("FLUTTER_ENGINE", "create completed elapsedMs=$engineElapsed")
            engine = flutterEngine
            val methodChannel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL_NAME)
            channel = methodChannel
            methodChannel.setMethodCallHandler(::onFlutterMethodCall)
            // Commands are pulled by Dart via a long-polling MethodChannel.
            // Its handler runs on a background TaskQueue; completing Result
            // uses FlutterJNI's any-thread response callback and avoids the
            // blocking platform->Dart nativeDispatchPlatformMessage path.
            val commandTaskQueue = flutterEngine.dartExecutor.binaryMessenger.makeBackgroundTaskQueue()
            val commandMethodChannel = MethodChannel(
                flutterEngine.dartExecutor.binaryMessenger,
                COMMAND_CHANNEL,
                StandardMethodCodec.INSTANCE,
                commandTaskQueue,
            )
            commandMethodChannel.setMethodCallHandler(::onCommandMethodCall)
            commandChannel = commandMethodChannel
            FlutterEngineCache.getInstance().put(engineId, flutterEngine)

            val flutterFragment = FlutterFragment.withCachedEngine(engineId)
                .renderMode(RenderMode.texture)
                .shouldAutomaticallyHandleOnBackPressed(false)
                .build<FlutterFragment>()
            fragment = flutterFragment

            val manager = host.supportFragmentManager
            val callback = object : FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentViewCreated(
                    fm: FragmentManager,
                    f: Fragment,
                    view: View,
                    savedInstanceState: Bundle?,
                ) {
                    if (f !== flutterFragment) return
                    fm.unregisterFragmentLifecycleCallbacks(this)
                    fragmentLifecycleCallback = null
                    if (released.get()) return
                    // Dart starts only once the FlutterFragment has a real view.
                    Log.i("PiliPlusPlayer", "FlutterFragment view created; starting Dart entrypoint")
                    AppDiagnostics.log("FLUTTER_ENGINE", "FlutterFragment view created; executing Dart entrypoint")
                    flutterEngine.dartExecutor.executeDartEntrypoint(
                        DartExecutor.DartEntrypoint.createDefault()
                    )
                }
            }
            fragmentLifecycleCallback = callback
            manager.registerFragmentLifecycleCallbacks(callback, false)
            manager.beginTransaction()
                .setReorderingAllowed(true)
                .add(fragmentContainer.id, flutterFragment, fragmentTag)
                .commit()
        } catch (error: Throwable) {
            AppDiagnostics.log("FLUTTER_ENGINE", "attach failed", error)
            attachmentQueued = false
            listener?.onPlaybackError(
                "播放器视图挂载失败：${error.message ?: error.javaClass.simpleName}"
            )
            destroyEngine()
        }
    }

    private fun registerRequiredMediaKitPlugin(
        flutterEngine: FlutterEngine,
        className: String,
    ) {
        val pluginClass = Class.forName(className, true, context.classLoader)
            .asSubclass(FlutterPlugin::class.java)
        if (flutterEngine.plugins.has(pluginClass)) {
            AppDiagnostics.log("FLUTTER_PLUGIN", "already registered class=$className")
            return
        }
        val plugin = pluginClass.getDeclaredConstructor().newInstance()
        flutterEngine.plugins.add(plugin)
        if (!flutterEngine.plugins.has(pluginClass)) {
            throw IllegalStateException("Flutter plugin registration did not persist: $className")
        }
        AppDiagnostics.log("FLUTTER_PLUGIN", "registered class=$className")
    }

    private fun onFlutterMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "ready" -> {
                ready = true
                Log.i("PiliPlusPlayer", "Dart player runtime ready")
                AppDiagnostics.log("FLUTTER_ENGINE", "Dart player runtime ready")
                // Replay the host-owned state after Dart has initialized. This
                // also covers a toggle made before the Flutter surface was ready.
                sendToFlutter("hostSetDanmakuEnabled", danmakuEnabledState)
                result.success(null)
            }
            "getPlayerSettings" -> {
                result.success(PlayerSettingsStore(context).asFlutterMap())
            }
            "getSystemVolume" -> {
                val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                result.success(current.toDouble() / max.toDouble())
            }
            "setSystemVolume" -> {
                val value = (call.arguments as? Number)?.toDouble()?.coerceIn(0.0, 1.0)
                if (value != null) {
                    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value * max).toInt(), 0)
                }
                result.success(null)
            }
            "getScreenBrightness" -> {
                val host = context as? FragmentActivity
                val windowValue = host?.window?.attributes?.screenBrightness ?: -1f
                val systemValue = Settings.System.getInt(
                    context.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS,
                    128,
                ) / 255.0
                result.success(if (windowValue >= 0f) windowValue.toDouble() else systemValue)
            }
            "setScreenBrightness" -> {
                val value = (call.arguments as? Number)?.toFloat()?.coerceIn(0f, 1f)
                val host = context as? FragmentActivity
                if (value != null && host != null) {
                    val attributes = host.window.attributes
                    attributes.screenBrightness = value
                    host.window.attributes = attributes
                }
                result.success(null)
            }
            "playbackState" -> {
                val args = call.arguments as? Map<*, *> ?: emptyMap<Any, Any>()
                val paused = args["paused"] as? Boolean ?: true
                val buffering = args["buffering"] as? Boolean ?: false
                val position = (args["positionMs"] as? Number)?.toLong() ?: 0L
                val duration = (args["durationMs"] as? Number)?.toLong() ?: 0L
                val controlsVisible = args["controlsVisible"] as? Boolean ?: true
                val rate = (args["playbackRate"] as? Number)?.toFloat() ?: 1.0f
                danmakuOverlay.setPlaybackState(position, !paused && !buffering, rate)
                // Matches BtmProgressBehavior.alwaysShow: it is shown while
                // controls are hidden, including while paused or buffering.
                hiddenProgressOverlay.update(
                    positionMs = position,
                    durationMs = duration,
                    visible = !controlsVisible,
                )
                listener?.onPlaybackState(paused, buffering, position, duration)
                result.success(null)
            }
            "playbackError" -> {
                val args = call.arguments as? Map<*, *>
                val message = args?.get("message")?.toString() ?: call.arguments?.toString().orEmpty()
                AppDiagnostics.log("FLUTTER_BRIDGE", "playbackError=$message")
                listener?.onPlaybackError(message)
                result.success(null)
            }
            "diagnostic" -> {
                val diagnostic = call.arguments?.toString().orEmpty()
                AppDiagnostics.log("FLUTTER_PLAYER", diagnostic)
                listener?.onPlaybackDiagnostic(diagnostic)
                result.success(null)
            }
            "tracks" -> {
                val args = call.arguments as? Map<*, *> ?: emptyMap<Any, Any>()
                tracks.clear()
                for (type in listOf("audio", "sub", "video")) tracks[type] = parseTracks(args[type], type)
                result.success(null)
            }
            "previous" -> { listener?.onPrevious(); result.success(null) }
            "next" -> { listener?.onNext(); result.success(null) }
            "settings" -> { listener?.onSettings(); result.success(null) }
            "fullscreen" -> {
                val args = call.arguments as? Map<*, *>
                listener?.onFullscreen(args?.get("isVertical") as? Boolean ?: false)
                result.success(null)
            }
            "fullscreenRequest" -> {
                val args = call.arguments as? Map<*, *>
                val enter = args?.get("enter") as? Boolean
                    ?: call.arguments as? Boolean
                    ?: false
                val isVerticalVideo = args?.get("isVertical") as? Boolean ?: false
                listener?.onFullscreenRequest(enter, isVerticalVideo)
                result.success(null)
            }
            "navigateBack" -> { listener?.onBack(); result.success(null) }
            "navigateHome" -> { listener?.onHome(); result.success(null) }
            "openAudioTracks" -> { listener?.onAudioTracks(); result.success(null) }
            "cast" -> { listener?.onCast(); result.success(null) }
            "toggleDanmaku" -> {
                val enabled = call.arguments as? Boolean ?: !danmakuEnabledState
                applyDanmakuState(enabled)
                AppDiagnostics.log("DANMAKU_STATE", "source=player enabled=$enabled")
                // The Flutter switch has already changed locally. Notify the
                // Android tab switch without echoing the same state back.
                listener?.onToggleDanmaku(enabled)
                result.success(null)
            }
            "pictureInPicture" -> { listener?.onPictureInPicture(); result.success(null) }
            "episodes" -> { listener?.onEpisodes(); result.success(null) }
            else -> result.notImplemented()
        }
    }

    /**
     * Dart keeps exactly one waitForCommand call pending. The handler itself
     * runs on a background TaskQueue so receiving commands never blocks the
     * Android UI thread. MethodChannel.Result may be completed asynchronously
     * from any thread.
     */
    private fun onCommandMethodCall(call: MethodCall, result: MethodChannel.Result) {
        if (call.method == "diagnostic") {
            AppDiagnostics.log("FLUTTER_PLAYER_BG", call.arguments?.toString().orEmpty())
            result.success(null)
            return
        }
        if (call.method != "pollCommand") {
            result.notImplemented()
            return
        }
        var shouldWait = false
        val queued = synchronized(commandLock) {
            if (commandQueue.isNotEmpty()) {
                commandQueue.removeFirst()
            } else if (pendingPollResult == null) {
                // Keep the platform result open until enqueueHostCommand has
                // something to deliver. The Dart loop has exactly one poll
                // in flight, so there is no timer/polling churn.
                pendingPollResult = result
                shouldWait = true
                null
            } else {
                null
            }
        }
        if (shouldWait) {
            AppDiagnostics.log("FLUTTER_COMMAND", "pollCommand suspended; awaiting native command")
            return
        }
        if (queued == null) {
            // Defensive response for an unexpected concurrent second poll.
            result.success(null)
            return
        }
        AppDiagnostics.log(
            "FLUTTER_COMMAND",
            "pollCommand received command=${queued.method} on ${Thread.currentThread().name}"
        )
        runCatching {
            result.success(mapOf("method" to queued.method, "arguments" to queued.arguments))
            AppDiagnostics.log(
                "FLUTTER_COMMAND",
                "pollCommand response submitted for ${queued.method} on ${Thread.currentThread().name}"
            )
        }.onFailure {
            AppDiagnostics.log("FLUTTER_COMMAND", "pollCommand response failed", it)
            synchronized(commandLock) { commandQueue.addFirst(queued) }
        }
    }

    private fun enqueueHostCommand(
        method: String,
        arguments: Any? = null,
        allowWhenReleased: Boolean = false,
    ) {
        if (released.get() && !allowWhenReleased) return
        val command = HostCommand(method, arguments)
        var waitingPoll: MethodChannel.Result? = null
        val count = synchronized(commandLock) {
            // Danmaku is a state, not an event stream. When UI toggles are
            // tapped quickly, discard stale pending values and deliver only
            // the newest state to Flutter.
            if (method == "hostSetDanmakuEnabled") {
                val iterator = commandQueue.iterator()
                while (iterator.hasNext()) {
                    if (iterator.next().method == method) iterator.remove()
                }
            }
            waitingPoll = pendingPollResult
            pendingPollResult = null
            if (waitingPoll == null) commandQueue.addLast(command)
            commandQueue.size
        }
        val pending = waitingPoll
        if (pending != null) {
            AppDiagnostics.log("FLUTTER_COMMAND", "delivering method=$method directly to waiting Dart poll")
            runCatching {
                pending.success(mapOf("method" to method, "arguments" to arguments))
            }.onFailure {
                AppDiagnostics.log("FLUTTER_COMMAND", "waiting poll delivery failed method=$method", it)
                synchronized(commandLock) { commandQueue.addFirst(command) }
            }
        } else {
            AppDiagnostics.log("FLUTTER_COMMAND", "queued method=$method queueSize=$count")
        }
    }

    private fun applyDanmakuState(enabled: Boolean) {
        danmakuEnabledState = enabled
        val update = Runnable {
            if (!released.get()) danmakuOverlay.setDanmakuEnabled(enabled)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) update.run() else main.post(update)
    }

    private fun parseTracks(value: Any?, type: String): List<Track> {
        val items = value as? List<*> ?: return emptyList()
        return items.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val id = map["id"]?.toString()?.toIntOrNull() ?: return@mapNotNull null
            Track(
                id = id,
                type = type,
                title = map["title"]?.toString().orEmpty(),
                language = map["language"]?.toString().orEmpty(),
                codec = map["codec"]?.toString().orEmpty(),
                selected = map["selected"] as? Boolean ?: false,
                external = map["external"] as? Boolean ?: false,
            )
        }
    }

    private fun sendToFlutter(method: String, arguments: Any? = null) {
        if (released.get()) return
        if (method == "hostPlay") {
            val args = arguments as? Map<*, *>
            val kind = args?.get("kind")?.toString().orEmpty()
            val videoLength = args?.get("videoUrl")?.toString()?.length ?: 0
            val audioLength = args?.get("audioUrl")?.toString()?.length ?: 0
            val segmentCount = (args?.get("segments") as? List<*>)?.size ?: 0
            AppDiagnostics.log(
                "FLUTTER_BRIDGE",
                "hostPlay queued kind=$kind videoUrlLength=$videoLength audioUrlLength=$audioLength segments=$segmentCount engineExists=${engine != null} ready=$ready"
            )
            if (engine == null && !attachmentQueued) {
                main.post {
                    if (!released.get() && engine == null) {
                        runCatching { attach() }.onFailure { error ->
                            listener?.onPlaybackError(
                                "播放器引擎启动失败：${error.message ?: error.javaClass.simpleName}"
                            )
                        }
                    }
                }
            }
        }
        // Never call MethodChannel.invokeMethod from the Android UI thread to
        // deliver host commands. Dart pulls them through a background queue.
        enqueueHostCommand(method, arguments)
    }

    fun setTitle(title: String) {
        sendToFlutter("hostSetTitle", title)
    }

    fun playNetwork(videoUrl: String, audioUrl: String?, kindOverride: String? = null) {
        if (released.get()) return
        sendToFlutter("hostPlay", mapOf(
            "kind" to "network",
            "videoUrl" to videoUrl,
            "audioUrl" to audioUrl.orEmpty(),
            "kindOverride" to kindOverride.orEmpty(),
        ))
    }

    fun playLegacySegments(segments: List<MediaStream>) {
        if (released.get() || segments.isEmpty()) return
        sendToFlutter(
            "hostPlay",
            mapOf(
                "kind" to "legacy",
                "segments" to segments.map { segment ->
                    mapOf(
                        "url" to segment.url,
                        "durationMs" to segment.durationMs,
                    )
                },
            ),
        )
    }

    fun stop() { if (!released.get()) sendToFlutter("hostStop") }
    fun pause() { if (!released.get()) sendToFlutter("hostPause") }
    fun play() { if (!released.get()) sendToFlutter("hostResume") }
    fun setPlaybackSpeed(speed: Double) = sendToFlutter("hostSetSpeed", speed)

    fun notifyFullscreenChanged(isFullscreen: Boolean) {
        sendToFlutter("hostSetFullscreen", isFullscreen)
    }

    fun getTracks(): List<Track> = tracks.values.flatten()

    fun selectAudioTrack(id: Int?) {
        sendToFlutter("hostSelectTrack", mapOf("type" to "audio", "id" to (id?.toString() ?: "no")))
    }

    fun selectSubtitleTrack(id: Int?) {
        sendToFlutter("hostSelectTrack", mapOf("type" to "sub", "id" to (id?.toString() ?: "no")))
    }

    fun setVideoAspect(value: String) = sendToFlutter("hostSetAspect", value)

    fun setDanmakuItems(items: List<DanmakuItem>) {
        if (!released.get()) main.post { if (!released.get()) danmakuOverlay.setDanmaku(items) }
    }

    fun setDanmakuEnabled(enabled: Boolean) {
        if (released.get()) return
        applyDanmakuState(enabled)
        AppDiagnostics.log("DANMAKU_STATE", "source=native enabled=$enabled")
        sendToFlutter("hostSetDanmakuEnabled", enabled)
    }

    fun isDanmakuEnabled(): Boolean = danmakuEnabledState

    fun seekTo(positionMs: Long) {
        if (!released.get()) sendToFlutter("hostSeek", positionMs.coerceAtLeast(0L))
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        AppDiagnostics.log("FLUTTER_BRIDGE", "release requested ready=$ready engineExists=${engine != null}")
        main.removeCallbacks(destroyFallback)
        if (ready && commandChannel != null) {
            enqueueHostCommand("hostDispose", null, allowWhenReleased = true)
            main.postDelayed(destroyFallback, 1200L)
        } else {
            destroyEngine()
        }
    }

    private fun destroyEngine() {
        AppDiagnostics.log("FLUTTER_BRIDGE", "destroyEngine begin")
        main.removeCallbacks(destroyFallback)
        val pendingPoll = synchronized(commandLock) {
            commandQueue.clear()
            pendingPollResult.also { pendingPollResult = null }
        }
        runCatching { pendingPoll?.success(null) }
        runCatching { commandChannel?.setMethodCallHandler(null) }
        commandChannel = null
        runCatching { channel?.setMethodCallHandler(null) }
        attachmentQueued = false
        runCatching {
            val manager = (context as? FragmentActivity)?.supportFragmentManager
            fragmentLifecycleCallback?.let { manager?.unregisterFragmentLifecycleCallbacks(it) }
            fragmentLifecycleCallback = null
            val old = manager?.findFragmentByTag(fragmentTag)
            if (manager != null && old != null) {
                manager.beginTransaction().remove(old).commitNowAllowingStateLoss()
            }
        }
        FlutterEngineCache.getInstance().remove(engineId)
        runCatching { engine?.destroy() }
        engine = null
        channel = null
        fragment = null
        tracks.clear()
    }

    private class HiddenProgressOverlayView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val barStrokeWidth = 3.5f * density
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x33ffffff
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = barStrokeWidth
        }
        private val playedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xff8dd5b7.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = barStrokeWidth
        }
        private var positionMs = 0L
        private var durationMs = 0L

        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = GONE
        }

        fun update(positionMs: Long, durationMs: Long, visible: Boolean) {
            this.positionMs = positionMs.coerceAtLeast(0L)
            this.durationMs = durationMs.coerceAtLeast(0L)
            val next = if (visible && this.durationMs > 0L) VISIBLE else GONE
            if (visibility != next) visibility = next
            if (next == VISIBLE) invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            // The original ProgressBar paints a 3.5dp round-capped stroke
            // inside a 5dp-high widget. The parent clips its 2.2dp overflow,
            // leaving the same bottom-edge alignment as Positioned(bottom:-2.2).
            val centerY = height / 2f
            val capRadius = barStrokeWidth / 2f
            val startX = capRadius
            val endX = (width - capRadius).coerceAtLeast(startX)
            canvas.drawLine(startX, centerY, endX, centerY, trackPaint)
            val fraction = if (durationMs > 0L) {
                (positionMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            val progressX = startX + (endX - startX) * fraction.toFloat()
            if (fraction > 0.0) {
                canvas.drawLine(startX, centerY, progressX, centerY, playedPaint)
            }
        }
    }

    companion object {
        private const val CHANNEL_NAME = "piliplus_native/player"
        private const val COMMAND_CHANNEL = "piliplus_native/player_commands"
        private const val DANMAKU_VIEW_TYPE = "piliplus_native/danmaku"
    }
}
