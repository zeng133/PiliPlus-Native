package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.util.TypedValue

/** Native first-pass migration of PiliPlus' player settings page. */
class PlayerSettingsActivity : Activity() {
    private lateinit var settings: PlayerSettingsStore
    private lateinit var page: LinearLayout

    private val primary: Int by lazy { resolveColor(android.R.attr.textColorPrimary, 0xff222222.toInt()) }
    private val secondary: Int by lazy { resolveColor(android.R.attr.textColorSecondary, 0xff777777.toInt()) }
    private val accent: Int = 0xff1685d5.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = PlayerSettingsStore(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(resolveColor(android.R.attr.colorBackground, 0xfffafafa.toInt()))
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
            setTextColor(primary)
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(56)))
        toolbar.addView(TextView(this).apply {
            text = "播放器设置"
            textSize = 19f
            setTextColor(primary)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(toolbar)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(28))
        }
        scroll.addView(page, FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        addSection("画质与解码")
        addChoice(
            "默认画质",
            "新打开的视频优先请求此画质；实际画质仍受账号权限和视频源支持限制",
            qualityLabel(settings.defaultVideoQuality),
            arrayOf("360P 流畅", "480P 标清", "720P 准高清", "1080P 高清", "最高可用画质"),
            intArrayOf(16, 32, 64, 80, 127),
            settings.defaultVideoQuality,
        ) { settings.defaultVideoQuality = it }

        addSwitch(
            "开启硬解",
            "使用设备硬件解码以降低功耗；若出现黑屏、花屏或卡死，可关闭后重新打开详情页",
            settings.hardwareDecoding,
        ) { settings.hardwareDecoding = it }

        addSection("手势与操作")
        addSwitch(
            "双击快退 / 快进",
            "启用后，播放器左侧双击快退、右侧双击快进；关闭后双击任意区域切换播放 / 暂停",
            settings.enableQuickDouble,
        ) { settings.enableQuickDouble = it }

        addChoice(
            "双击快进 / 快退时长",
            "每次双击跳转的秒数",
            "${settings.quickSeekSeconds} 秒",
            arrayOf("5 秒", "10 秒", "15 秒"),
            intArrayOf(5, 10, 15),
            settings.quickSeekSeconds,
        ) { settings.quickSeekSeconds = it }

        addSwitch(
            "左右侧滑动调节亮度 / 音量",
            "播放器左侧上下滑调亮度，右侧上下滑调音量",
            settings.enableSlideVolumeBrightness,
        ) { settings.enableSlideVolumeBrightness = it }

        addSwitch(
            "中间滑动进入 / 退出全屏",
            "播放器中间区域向上进入全屏，向下退出全屏",
            settings.enableSlideFullscreen,
        ) { settings.enableSlideFullscreen = it }

        addSwitch(
            "全屏手势反向",
            "开启后中间区域向下进入全屏，向上退出",
            settings.reverseFullscreenGesture,
        ) { settings.reverseFullscreenGesture = it }

        addChoice(
            "滑动快进 / 快退时长",
            "从播放器一端滑到另一端的跳转时长",
            "${settings.seekDurationSeconds} 秒",
            arrayOf("25 秒", "50 秒", "90 秒", "100 秒"),
            intArrayOf(25, 50, 90, 100),
            settings.seekDurationSeconds,
        ) { settings.seekDurationSeconds = it }

        addSection("说明")
        page.addView(TextView(this).apply {
            text = "手势区域与行为参考原版 PiliPlus。默认画质已设置为 360P；修改设置后即时保存，新打开的视频和播放器会读取最新值。硬件解码选项在下次创建播放器时生效。"
            textSize = 12f
            setTextColor(secondary)
            setPadding(dp(4), dp(4), dp(4), dp(8))
        })

        setContentView(root)
    }

    private fun addSection(title: String) {
        page.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(accent)
            setPadding(dp(4), dp(18), dp(4), dp(8))
        })
    }

    private fun addSwitch(
        title: String,
        subtitle: String,
        value: Boolean,
        onChanged: (Boolean) -> Unit,
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(10), dp(2), dp(10))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(primary)
        })
        texts.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(secondary)
            setPadding(0, dp(3), dp(8), 0)
        })
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        val toggle = Switch(this).apply {
            isChecked = value
            setOnCheckedChangeListener { _, checked -> onChanged(checked) }
        }
        row.addView(toggle, LinearLayout.LayoutParams(-2, -2))
        row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        page.addView(row, LinearLayout.LayoutParams(-1, -2))
        page.addView(separator())
    }

    private fun addChoice(
        title: String,
        subtitle: String,
        current: String,
        labels: Array<String>,
        values: IntArray,
        selectedValue: Int,
        onSelected: (Int) -> Unit,
    ) {
        var currentValue = selectedValue
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(11), dp(4), dp(11))
            isClickable = true
            isFocusable = true
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleView = TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(primary)
        }
        val summary = TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(secondary)
            setPadding(0, dp(3), dp(8), 0)
        }
        texts.addView(titleView)
        texts.addView(summary)
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(this).apply {
            text = current
            textSize = 13f
            setTextColor(accent)
            gravity = Gravity.CENTER_VERTICAL
        })
        row.setOnClickListener {
            val selected = values.indexOf(currentValue).coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels, selected) { dialog, which ->
                    val value = values[which]
                    currentValue = value
                    onSelected(value)
                    (row.getChildAt(1) as TextView).text = labels[which]
                    dialog.dismiss()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        page.addView(row, LinearLayout.LayoutParams(-1, -2))
        page.addView(separator())
    }

    private fun qualityLabel(code: Int): String = when (code) {
        16 -> "360P 流畅"
        32 -> "480P 标清"
        64 -> "720P 准高清"
        80 -> "1080P 高清"
        else -> "最高可用画质"
    }

    private fun separator() = View(this).apply {
        setBackgroundColor(0x1f808080)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(1),
        )
    }

    private fun resolveColor(attribute: Int, fallback: Int): Int {
        val value = TypedValue()
        return if (theme.resolveAttribute(attribute, value, true)) value.data else fallback
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}
