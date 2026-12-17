package com.zeng133.piliplus.nativeapp

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.util.TypedValue
import android.widget.ImageButton

/** Shared long-arrow back control with native Android ripple feedback. */
class NativeBackButton(
    context: Context,
    onClick: () -> Unit,
) : ImageButton(context) {
    init {
        val value = TypedValue()
        val tint = if (context.theme.resolveAttribute(android.R.attr.textColorPrimary, value, true)) {
            if (value.resourceId != 0) context.getColorStateList(value.resourceId) else ColorStateList.valueOf(value.data)
        } else {
            ColorStateList.valueOf(Color.BLACK)
        }
        setImageResource(R.drawable.ic_arrow_back_long)
        imageTintList = tint
        scaleType = ScaleType.CENTER
        contentDescription = "返回"
        isClickable = true
        isFocusable = true

        val backgroundValue = TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, backgroundValue, true)) {
            setBackgroundResource(backgroundValue.resourceId)
        }
        setPadding(dp(10), dp(10), dp(10), dp(10))
        setOnClickListener { onClick() }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}
