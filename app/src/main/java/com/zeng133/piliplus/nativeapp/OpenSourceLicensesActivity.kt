package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Displays project and bundled dependency license notices offline. */
class OpenSourceLicensesActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val backgroundValue = TypedValue()
        theme.resolveAttribute(android.R.attr.colorBackground, backgroundValue, true)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundValue.data)
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(16), 0)
        }
        toolbar.addView(TextView(this).apply {
            text = "‹"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(resources.getColor(R.color.text_primary))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(42), dp(52)))
        toolbar.addView(TextView(this).apply {
            text = "开源许可证"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(resources.getColor(R.color.text_primary))
        })
        root.addView(toolbar)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
        }
        val body = TextView(this).apply {
            text = assets.open("open_source_licenses.txt").bufferedReader(Charsets.UTF_8).use { it.readText() }
            textSize = 12f
            setTextColor(resources.getColor(R.color.text_primary))
            setPadding(dp(16), dp(12), dp(16), dp(28))
            setTextIsSelectable(true)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}
