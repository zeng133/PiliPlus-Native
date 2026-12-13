package com.zeng133.piliplus.nativeapp.nativeui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import com.zeng133.piliplus.nativeapp.model.DanmakuItem
import kotlin.math.max
import kotlin.math.min

/** Lightweight Canvas danmaku layer. It only redraws when libmpv reports a new position. */
class DanmakuOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val fillPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.LEFT
        setShadowLayer(dp(1.2f), 0f, 0f, 0x99000000.toInt())
    }
    private val strokePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(1.3f)
        color = 0xdd000000.toInt()
        textAlign = Paint.Align.LEFT
    }
    private val bounds = Rect()
    private var entries: List<DanmakuItem> = emptyList()
    private var positionMs: Long = 0L
    private var enabled = true

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    fun setDanmaku(items: List<DanmakuItem>) {
        entries = items.distinctBy { it.id }.sortedBy { it.progressMs }.takeLast(18_000)
        invalidate()
    }

    fun setPosition(position: Long) {
        if (kotlin.math.abs(position - positionMs) < 35L) return
        positionMs = position.coerceAtLeast(0L)
        invalidate()
    }

    fun setDanmakuEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        invalidate()
    }

    fun isDanmakuEnabled() = enabled

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!enabled || entries.isEmpty() || width <= 0 || height <= 0) return

        val baseSize = dp(15f)
        val lineHeight = baseSize * 1.45f
        val laneCount = max(1, min(10, (height / lineHeight).toInt()))
        val topOffset = dp(8f)
        var drawn = 0
        val firstVisible = lowerBound((positionMs - 8_000L).coerceAtLeast(0L))

        for (index in firstVisible until entries.size) {
            if (drawn >= 90) break
            val item = entries[index]
            val start = item.progressMs.toLong()
            if (start > positionMs) break
            val elapsed = positionMs - start
            val isStatic = item.mode == 4 || item.mode == 5
            val duration = if (isStatic) 4_000L else 8_000L
            if (elapsed < 0L || elapsed >= duration) continue
            if (item.mode == 7 || item.mode == 8 || item.mode == 9) continue

            val fontSize = baseSize * (item.fontSize / 25f).coerceIn(0.75f, 1.5f)
            fillPaint.textSize = fontSize
            strokePaint.textSize = fontSize
            val text = item.text.take(100)
            if (text.isBlank()) continue
            fillPaint.getTextBounds(text, 0, text.length, bounds)
            val textWidth = fillPaint.measureText(text)
            if (textWidth <= 0f) continue

            val lane = ((item.id xor (item.progressMs.toLong() shl 1)).let { if (it < 0) -it else it } % laneCount).toInt()
            val y = when (item.mode) {
                4 -> height - topOffset - lane * lineHeight
                5 -> topOffset + (lane + 1) * lineHeight
                else -> topOffset + (lane + 1) * lineHeight
            }
            val x = when (item.mode) {
                4, 5 -> (width - textWidth) / 2f
                6 -> -textWidth + (width + textWidth) * (elapsed.toFloat() / duration)
                else -> width - (width + textWidth) * (elapsed.toFloat() / duration)
            }

            fillPaint.color = 0xff000000.toInt() or (item.color and 0x00ffffff)
            canvas.drawText(text, x, y, strokePaint)
            canvas.drawText(text, x, y, fillPaint)
            drawn++
        }
    }

    private fun lowerBound(progress: Long): Int {
        var low = 0
        var high = entries.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (entries[mid].progressMs.toLong() < progress) low = mid + 1 else high = mid
        }
        return low
    }

    private fun dp(value: Float) = value * resources.displayMetrics.density
}
