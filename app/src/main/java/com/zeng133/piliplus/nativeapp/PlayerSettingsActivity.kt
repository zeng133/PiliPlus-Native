package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.app.AlertDialog
import android.content.res.Configuration
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * Dedicated settings Activity following PiliPlus' category-first settings
 * layout. Category pages are hosted inside this Activity rather than
 * scattering settings into the "My" page.
 */
class SettingsActivity : Activity() {
    private lateinit var settings: PlayerSettingsStore
    private lateinit var root: LinearLayout
    private lateinit var page: LinearLayout
    private lateinit var toolbarTitle: TextView
    private var showingSubpage = false

    private val isDark: Boolean
        get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    private val primary: Int get() = if (isDark) 0xffffffff.toInt() else 0xff212121.toInt()
    private val secondary: Int get() = if (isDark) 0xffbdbdbd.toInt() else 0xff666666.toInt()
    private val accent: Int get() = if (isDark) 0xff64b5f6.toInt() else 0xff1976d2.toInt()
    private val backgroundColor: Int get() = if (isDark) 0xff303030.toInt() else 0xfffafafa.toInt()
    private val dividerColor: Int get() = if (isDark) 0xff454545.toInt() else 0xffe5e5e5.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = PlayerSettingsStore(this)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(16), 0)
            setBackgroundColor(backgroundColor)
        }
        toolbar.addView(TextView(this).apply {
            text = "‹"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(primary)
            contentDescription = "返回"
            setOnClickListener {
                if (showingSubpage) showHome() else finish()
            }
        }, LinearLayout.LayoutParams(dp(48), dp(56)))
        toolbarTitle = TextView(this).apply {
            text = "设置"
            textSize = 19f
            setTextColor(primary)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        toolbar.addView(toolbarTitle, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(toolbar)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(28))
        }
        scroll.addView(page, android.widget.FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        showHome()
    }

    private fun showHome() {
        showingSubpage = false
        toolbarTitle.text = "设置"
        page.removeAllViews()

        addCategory("隐私设置", "账号、黑名单") {
            showPendingCategory("隐私设置")
        }
        addCategory("推荐流设置", "推荐来源、刷新保留内容、过滤器") {
            showPendingCategory("推荐流设置")
        }
        addCategory("音视频设置", "默认画质、解码、缓冲和音频输出") {
            showVideoSettings()
        }
        addCategory("播放器设置", "双击、长按、手势、全屏和播放控制") {
            showPlayerSettings()
        }
        addCategory("弹幕设置", "弹幕显示、弹幕样式和屏蔽") {
            showPendingCategory("弹幕设置")
        }
        addCategory("评论设置", "评论过滤、屏蔽和默认展示") {
            showPendingCategory("评论设置")
        }
        addCategory("动态设置", "动态过滤、屏蔽和默认展示") {
            showPendingCategory("动态设置")
        }
        addCategory("外观设置", "主题、颜色、字号和页面布局") {
            showPendingCategory("外观设置")
        }
        addCategory("其它设置", "搜索、收藏、缓存和其他选项") {
            showPendingCategory("其它设置")
        }
        addCategory("WebDAV 设置", "网络存储与备份") {
            showPendingCategory("WebDAV 设置")
        }
        addCategory("关于", "版本和开源许可") {
            startActivity(android.content.Intent(this, OpenSourceLicensesActivity::class.java))
        }
    }

    private fun showVideoSettings() {
        showSubpage("音视频设置") {
            addSection("画质与解码")
            addChoice(
                "默认画质",
                "新打开的视频优先请求此画质；实际画质仍受账号权限和视频源支持限制",
                qualityLabel(settings.defaultVideoQuality),
                arrayOf(
                    "360P 流畅", "480P 标清", "720P 准高清", "1080P 高清",
                    "1080P 60帧", "1080P 高码率", "4K 超高清", "8K 超高清", "最高可用画质",
                ),
                intArrayOf(16, 32, 64, 80, 116, 112, 120, 127, 127),
                settings.defaultVideoQuality,
            ) { settings.defaultVideoQuality = it }

            addSwitch(
                "开启硬解",
                "以较低功耗播放视频；若异常卡死、黑屏或花屏，可关闭后重新进入详情页",
                settings.hardwareDecoding,
            ) { settings.hardwareDecoding = it }

            addNote("默认画质已按要求设置为 360P。修改后新打开的视频会读取最新值；硬件解码选项在下次创建播放器时生效。")
        }
    }

    private fun showPlayerSettings() {
        showSubpage("播放器设置") {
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
            addNote("手势区域和行为参考原版 PiliPlus。设置会即时保存，返回视频详情页后，新手势配置会应用到播放器。")
        }
    }

    private fun showPendingCategory(title: String) {
        showSubpage(title) {
            addSection(title)
            addNote("这一分类尚未完成迁移。当前优先还原音视频设置和播放器设置，后续会继续按原版 PiliPlus 分类补齐。")
        }
    }

    private fun showSubpage(title: String, content: LinearLayout.() -> Unit) {
        showingSubpage = true
        toolbarTitle.text = title
        page.removeAllViews()
        page.content()
    }

    private fun addCategory(title: String, subtitle: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72)
            isClickable = true
            isFocusable = true
            setPadding(dp(4), dp(10), dp(4), dp(10))
            setOnClickListener { onClick() }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(primary)
        })
        texts.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(secondary)
            setPadding(0, dp(3), dp(8), 0)
        })
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(this).apply {
            text = "›"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(secondary)
        }, LinearLayout.LayoutParams(dp(28), dp(40)))
        page.addView(row, LinearLayout.LayoutParams(-1, -2))
        page.addView(separator())
    }

    private fun addSection(title: String) {
        page.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(accent)
            setPadding(dp(4), dp(18), dp(4), dp(8))
        })
    }

    private fun addNote(text: String) {
        page.addView(TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(secondary)
            setPadding(dp(4), dp(8), dp(4), dp(18))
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
            minimumHeight = dp(68)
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
            minimumHeight = dp(68)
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
        val currentView = TextView(this).apply {
            text = current
            textSize = 13f
            setTextColor(accent)
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(currentView)
        row.setOnClickListener {
            val selected = values.indexOf(currentValue).coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels, selected) { dialog, which ->
                    val value = values[which]
                    currentValue = value
                    onSelected(value)
                    currentView.text = labels[which]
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
        112 -> "1080P 高码率"
        116 -> "1080P 60帧"
        120 -> "4K 超高清"
        127 -> "8K 超高清"
        else -> "最高可用画质"
    }

    private fun separator() = View(this).apply {
        setBackgroundColor(dividerColor)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(1),
        )
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}
