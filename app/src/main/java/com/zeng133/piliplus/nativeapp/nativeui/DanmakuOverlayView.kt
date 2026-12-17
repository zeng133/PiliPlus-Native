package com.zeng133.piliplus.nativeapp.nativeui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import android.util.AttributeSet
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import com.zeng133.piliplus.nativeapp.model.DanmakuItem
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import java.util.concurrent.atomic.AtomicInteger

/**
 * Time-synchronised native danmaku overlay.
 *
 * Flutter sends an authoritative playback-time anchor at a low rate. This
 * view interpolates that anchor locally with Choreographer, so text moves at
 * display refresh rate without a high-frequency MethodChannel stream.
 */
class DanmakuOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private data class RenderEntry(
        val id: Long,
        val startMs: Long,
        val mode: Int,
        val text: String,
        val width: Float,
        val fontSize: Float,
        val color: Int,
        val laneSeed: Long,
    )

    private val fillPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.LEFT
        setShadowLayer(dp(1f), 0f, 0f, 0x99000000.toInt())
    }
    @Volatile private var entries: List<RenderEntry> = emptyList()
    private val buildGeneration = AtomicInteger(0)
    private var anchorPositionMs = 0L
    private var anchorUptimeMs = 0L
    private var playbackRate = 1f
    private var playing = false
    private var enabled = true
    @Volatile private var fontScale = 1f
    @Volatile private var opacity = 0.8f
    @Volatile private var configuredMaxLanes = 7
    private var frameScheduled = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            if (!shouldAnimate()) return
            postInvalidateOnAnimation()
            scheduleFrame()
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    fun setDanmaku(items: List<DanmakuItem>) {
        // Sorting and measuring a full segment on the UI thread can itself
        // hitch the player. Prepare a detached immutable render list off-thread.
        val generation = buildGeneration.incrementAndGet()
        val snapshot = items.toList()
        val density = resources.displayMetrics.density
        Thread({
            val measurePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
            val baseSize = 15f * density
            val prepared = snapshot.distinctBy { it.id }
                .sortedBy { it.progressMs }
                .takeLast(MAX_ENTRIES)
                .mapNotNull { item ->
                    val text = item.text.take(MAX_TEXT_LENGTH)
                    if (text.isBlank() || item.mode in SPECIAL_MODES) return@mapNotNull null
                    val fontSize = baseSize * (item.fontSize / 25f).coerceIn(0.75f, 1.5f)
                    measurePaint.textSize = fontSize
                    val textWidth = measurePaint.measureText(text)
                    if (textWidth <= 0f) return@mapNotNull null
                    val seed = (item.id xor (item.progressMs.toLong() shl 1)) and Long.MAX_VALUE
                    RenderEntry(
                        id = item.id,
                        startMs = item.progressMs.toLong(),
                        mode = item.mode,
                        text = text,
                        width = textWidth,
                        fontSize = fontSize,
                        color = item.color and 0x00ffffff,
                        laneSeed = seed,
                    )
                }
            post {
                if (generation != buildGeneration.get()) return@post
                entries = prepared
                invalidate()
                if (shouldAnimate()) scheduleFrame() else stopFrame()
            }
        }, "PiliPlus-DanmakuPrepare").start()
    }

    /** Re-anchor to MPV time; playback is interpolated between these updates. */
    fun setPlaybackState(positionMs: Long, isPlaying: Boolean, rate: Float) {
        val now = SystemClock.uptimeMillis()
        val authoritative = positionMs.coerceAtLeast(0L)
        val predicted = currentPositionMs(now)
        val error = authoritative - predicted
        // MPV state is published less frequently than display frames. Correct small
        // drift gradually to avoid visibly restarting every danmaku track on each
        // MethodChannel update; seek/discontinuity and pause transitions re-anchor.
        anchorPositionMs = if (playing && isPlaying && abs(error) <= 900L) {
            predicted + (error * 0.22f).roundToLong()
        } else {
            authoritative
        }
        anchorUptimeMs = now
        playbackRate = rate.coerceIn(0.25f, 4f)
        playing = isPlaying
        if (shouldAnimate()) {
            scheduleFrame()
        } else {
            stopFrame()
            invalidate()
        }
    }

    fun setDanmakuEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (shouldAnimate()) scheduleFrame() else stopFrame()
        invalidate()
    }

    fun setRenderConfig(fontScale: Float, opacity: Float, maxLanes: Int) {
        this.fontScale = fontScale.coerceIn(0.8f, 1.4f)
        this.opacity = opacity.coerceIn(0.4f, 1f)
        configuredMaxLanes = maxLanes.coerceIn(3, 10)
        invalidate()
    }

    fun isDanmakuEnabled() = enabled

    private fun currentPositionMs(now: Long = SystemClock.uptimeMillis()): Long {
        if (!playing) return anchorPositionMs
        val elapsed = (now - anchorUptimeMs).coerceAtLeast(0L)
        return anchorPositionMs + (elapsed * playbackRate).toLong()
    }

    private fun shouldAnimate(): Boolean =
        isAttachedToWindow && enabled && playing && entries.isNotEmpty() && visibility == VISIBLE

    private fun scheduleFrame() {
        if (frameScheduled || !shouldAnimate()) return
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopFrame() {
        if (!frameScheduled) return
        frameScheduled = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (shouldAnimate()) scheduleFrame()
    }

    override fun onDetachedFromWindow() {
        stopFrame()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (shouldAnimate()) scheduleFrame() else stopFrame()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!enabled || entries.isEmpty() || width <= 0 || height <= 0) return

        val timeline = currentPositionMs()
        val baseSize = dp(15f) * fontScale
        val lineHeight = baseSize * 1.45f
        val laneCount = max(1, min(configuredMaxLanes, (height / lineHeight).toInt()))
        val topOffset = dp(8f)
        val maxVisible = min(MAX_VISIBLE, laneCount * 6)
        var drawn = 0
        val firstVisible = lowerBound((timeline - MAX_SCROLL_DURATION_MS).coerceAtLeast(0L))

        for (index in firstVisible until entries.size) {
            if (drawn >= maxVisible) break
            val entry = entries[index]
            if (entry.startMs > timeline) break
            val elapsed = timeline - entry.startMs
            val isStatic = entry.mode == 4 || entry.mode == 5
            val duration = if (isStatic) STATIC_DURATION_MS else SCROLL_DURATION_MS
            if (elapsed < 0L || elapsed >= duration) continue

            fillPaint.textSize = entry.fontSize * fontScale
            fillPaint.color = 0xff000000.toInt() or entry.color
            fillPaint.alpha = (255f * opacity).toInt().coerceIn(0, 255)

            val lane = (entry.laneSeed % laneCount).toInt()
            val y = when (entry.mode) {
                4 -> height - topOffset - lane * lineHeight
                5 -> topOffset + (lane + 1) * lineHeight
                else -> topOffset + (lane + 1) * lineHeight
            }
            val progress = elapsed.toFloat() / duration.toFloat()
            val x = when (entry.mode) {
                4, 5 -> (width - entry.width * fontScale) / 2f
                6 -> -entry.width * fontScale + (width + entry.width * fontScale) * progress
                else -> width - (width + entry.width * fontScale) * progress
            }

            canvas.drawText(entry.text, x, y, fillPaint)
            drawn++
        }
    }

    private fun lowerBound(progress: Long): Int {
        var low = 0
        var high = entries.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (entries[mid].startMs < progress) low = mid + 1 else high = mid
        }
        return low
    }

    private fun dp(value: Float) = value * resources.displayMetrics.density

    companion object {
        private const val MAX_ENTRIES = 18_000
        private const val MAX_TEXT_LENGTH = 100
        private const val MAX_LANES = 10
        private const val MAX_VISIBLE = 54
        private const val MAX_SCROLL_DURATION_MS = 8_000L
        private const val SCROLL_DURATION_MS = 8_000L
        private const val STATIC_DURATION_MS = 4_000L
        private val SPECIAL_MODES = setOf(7, 8, 9)
    }
}
