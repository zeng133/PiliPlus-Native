package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.app.AlertDialog
import android.content.res.Configuration
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.nativeui.PiliPlusIconFont

/**
 * Dedicated settings Activity following PiliPlus' category-first settings
 * layout. Category pages are hosted inside this Activity rather than
 * scattering settings into the "My" page.
 */
class SettingsActivity : Activity() {
    private lateinit var settings: PlayerSettingsStore
    private lateinit var homeSettings: HomeSettingsStore
    private lateinit var sessions: AccountSessionStore
    private lateinit var root: LinearLayout
    private lateinit var page: LinearLayout
    private lateinit var toolbarTitle: TextView
    private var showingSubpage = false
    private var pendingDiagnosticEnable = false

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
        homeSettings = HomeSettingsStore(this)
        sessions = AccountSessionStore(this)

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
        toolbar.addView(
            NativeBackButton(this) {
                if (showingSubpage) showHome() else finish()
            },
            LinearLayout.LayoutParams(dp(48), dp(56)),
        )
        toolbarTitle = TextView(this).apply {
            text = "设置"
            textSize = 19f
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = false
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

    @Deprecated("Deprecated in Android API")
    override fun onBackPressed() {
        if (showingSubpage) {
            showHome()
        } else {
            super.onBackPressed()
        }
    }

    private fun showHome() {
        showingSubpage = false
        toolbarTitle.text = "设置"
        page.removeAllViews()

        // Original PiliPlus settings home begins with a compact search row,
        // then icon-led ListTiles; account actions sit just before About.
        addSearchItem()
        addCategory("隐私设置", "账号、黑名单", 0xf3ed) {
            showPendingCategory("隐私设置")
        }
        addCategory("推荐流设置", "首页默认栏目、热门入口", 0xf14e) {
            showRecommendationSettings()
        }
        addCategory("音视频设置", "画质、音质、解码、缓冲、音频输出等", 0xf03d) {
            showVideoSettings()
        }
        addCategory("播放器设置", "双击/长按、全屏、后台播放、弹幕、字幕、底部进度条等", 0xf25a) {
            showPlayerSettings()
        }
        addCategory("弹幕设置", "弹幕字号、透明度、显示行数", 0xf086) {
            showDanmakuSettings()
        }
        addCategory("评论设置", "过滤、屏蔽、记录、默认展示等", 0xf086) {
            showPendingCategory("评论设置")
        }
        addCategory("动态设置", "过滤、屏蔽、默认展示等", 0xf0e7) {
            showPendingCategory("动态设置")
        }
        addCategory("外观设置", "横屏适配、侧栏、主题、字号、图片、帧率等", 0xf53f) {
            showPendingCategory("外观设置")
        }
        addCategory("其它设置", "震动、搜索、收藏、缓存、代理、更新检查等", 0xf12e) {
            showOtherSettings()
        }
        addCategory("WebDAV 设置", "网络存储与备份", 0xf1c0) {
            showPendingCategory("WebDAV 设置")
        }

        addCategory(
            "切换账号",
            sessions.activeAccountId()?.let { "当前账号 UID：$it" } ?: "登录或切换 Bilibili 账号",
            0xf0c0,
        ) { showAccountSwitcher() }
        val activeId = sessions.activeAccountId()
        if (!activeId.isNullOrBlank()) {
            addCategory("退出登录", "退出当前账号 UID：$activeId", 0xf2f5) {
                confirmLogout(activeId)
            }
        }
        addCategory("关于", "版本信息与开源许可证", 0xf05a) {
            startActivity(Intent(this, OpenSourceLicensesActivity::class.java))
        }
    }

    private fun addSearchItem() {
        val search = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(42)
            setPadding(dp(14), 0, dp(14), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(if (isDark) 0xff424242.toInt() else 0xffeeeeee.toInt())
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { showSettingsSearch() }
        }
        search.addView(TextView(this).apply {
            text = "⌕"
            textSize = 23f
            setTextColor(secondary)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(dp(28), dp(42)))
        search.addView(TextView(this).apply {
            text = "搜索"
            textSize = 14f
            setTextColor(secondary)
            gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(0, -1, 1f))
        page.addView(search, LinearLayout.LayoutParams(-1, dp(42)).apply {
            leftMargin = dp(4)
            rightMargin = dp(4)
            bottomMargin = dp(8)
        })
    }

    private fun showSettingsSearch() {
        val input = EditText(this).apply {
            hint = "输入设置名称，例如：默认画质"
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("搜索设置")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("搜索") { _, _ ->
                val query = input.text?.toString()?.trim().orEmpty()
                if (query.isBlank()) return@setPositiveButton
                val category = when {
                    "隐私" in query || "黑名单" in query -> "隐私设置"
                    "推荐" in query || "过滤" in query -> "推荐流设置"
                    "画质" in query || "解码" in query || "音质" in query -> "音视频设置"
                    "播放器" in query || "双击" in query || "手势" in query || "全屏" in query -> "播放器设置"
                    "弹幕" in query -> "弹幕设置"
                    "评论" in query -> "评论设置"
                    "动态" in query -> "动态设置"
                    "主题" in query || "字号" in query || "外观" in query -> "外观设置"
                    else -> null
                }
                if (category == null) {
                    Toast.makeText(this, "没有找到匹配的设置分类", Toast.LENGTH_SHORT).show()
                } else {
                    openCategory(category)
                }
            }
            .show()
    }

    private fun openCategory(title: String) {
        when (title) {
            "音视频设置" -> showVideoSettings()
            "播放器设置" -> showPlayerSettings()
            "推荐流设置" -> showRecommendationSettings()
            "弹幕设置" -> showDanmakuSettings()
            "其它设置" -> showOtherSettings()
            else -> showPendingCategory(title)
        }
    }

    private fun showAccountSwitcher() {
        val ids = sessions.accountIds()
        if (ids.isEmpty()) {
            startActivity(Intent(this, com.zeng133.piliplus.nativeapp.account.LoginActivity::class.java))
            return
        }
        val active = sessions.activeAccountId()
        val selected = ids.indexOf(active).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("切换账号")
            .setSingleChoiceItems(ids.map { if (it == active) "UID $it（当前）" else "UID $it" }.toTypedArray(), selected) { dialog, which ->
                sessions.setActiveAccount(ids[which])
                dialog.dismiss()
                showHome()
                Toast.makeText(this, "已切换账号；新请求将使用该账号", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("添加账号") { _, _ ->
                startActivity(Intent(this, com.zeng133.piliplus.nativeapp.account.LoginActivity::class.java))
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmLogout(accountId: String) {
        AlertDialog.Builder(this)
            .setTitle("退出登录")
            .setMessage("确定移除当前账号 UID：$accountId？")
            .setNegativeButton("取消", null)
            .setPositiveButton("退出") { _, _ ->
                sessions.remove(accountId)
                showHome()
                Toast.makeText(this, "已退出当前账号", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showRecommendationSettings() {
        showSubpage("推荐流设置") {
            addSection("首页栏目")
            addChoice(
                "默认打开栏目",
                "重新进入首页时优先显示的内容",
                if (homeSettings.defaultHomeTab == 0) "推荐" else "热门",
                arrayOf("推荐", "热门"),
                intArrayOf(0, 1),
                homeSettings.defaultHomeTab,
            ) { homeSettings.defaultHomeTab = it }

            addChoice(
                "首页推荐来源",
                "切换官方 App、Web 或桌面端推荐接口",
                homeSettings.recommendationSource.label,
                arrayOf("App 端", "Web 端", "桌面端 / PC"),
                intArrayOf(0, 1, 2),
                homeSettings.recommendationSource.index,
            ) { homeSettings.recommendationSource = RecommendationSource.fromIndex(it) }

            addSwitch(
                "显示热门栏目",
                "关闭后首页只保留推荐内容",
                homeSettings.showHotTab,
            ) { homeSettings.showHotTab = it }

            addSection("内容过滤")
            addChoice(
                "最低点赞率",
                "过滤点赞数占播放量比例低于此值的视频",
                homePercentText(homeSettings.minimumLikeRatioPercent),
                arrayOf("关闭", "1%", "2%", "3%", "4%"),
                intArrayOf(0, 1, 2, 3, 4),
                homeSettings.minimumLikeRatioPercent,
            ) { homeSettings.minimumLikeRatioPercent = it }

            addChoice(
                "最低播放量",
                "推荐与热门列表均应用此条件",
                homePlayCountLabel(homeSettings.minimumPlayCount),
                arrayOf("不限制", "5万", "10万", "50万", "100万"),
                intArrayOf(0, 50_000, 100_000, 500_000, 1_000_000),
                homeSettings.minimumPlayCount,
            ) { homeSettings.minimumPlayCount = it }

            addChoice(
                "最低视频时长",
                "低于设定时长的视频不显示",
                if (homeSettings.minimumDurationSeconds == 0) "不限制"
                else homeSettings.minimumDurationSeconds.toString() + " 秒",
                arrayOf("不限制", "30秒", "60秒", "90秒", "120秒"),
                intArrayOf(0, 30, 60, 90, 120),
                homeSettings.minimumDurationSeconds,
            ) { homeSettings.minimumDurationSeconds = it }

            addTextPreference(
                "标题关键词过滤",
                "多个关键词可用换行或逗号分隔；命中任意关键词的视频会被隐藏",
                homeSettings.blockedTitleKeywords,
            ) { homeSettings.blockedTitleKeywords = it }

            addSection("说明")
            addNote("过滤条件同时作用于当前原生首页的推荐和热门列表；其它首页栏目仍在迁移中。")
        }
    }

    private fun showDanmakuSettings() {
        showSubpage("弹幕设置") {
            addSection("显示效果")
            addChoice(
                "弹幕字号",
                "调整屏幕上弹幕文字的整体大小",
                homePercentText(settings.danmakuFontScalePercent),
                arrayOf("80%", "100%", "120%", "140%"),
                intArrayOf(80, 100, 120, 140),
                settings.danmakuFontScalePercent,
            ) { settings.danmakuFontScalePercent = it }

            addChoice(
                "弹幕透明度",
                "降低透明度可以减少对视频画面的遮挡",
                homePercentText(settings.danmakuOpacityPercent),
                arrayOf("40%", "60%", "80%", "100%"),
                intArrayOf(40, 60, 80, 100),
                settings.danmakuOpacityPercent,
            ) { settings.danmakuOpacityPercent = it }

            addChoice(
                "最大显示行数",
                "行数越多同屏弹幕越密集；修改后下次打开视频生效",
                settings.danmakuMaxLanes.toString() + " 行",
                arrayOf("3 行", "5 行", "7 行", "9 行", "10 行"),
                intArrayOf(3, 5, 7, 9, 10),
                settings.danmakuMaxLanes,
            ) { settings.danmakuMaxLanes = it }

            addSection("说明")
            addNote("弹幕仍由原生 Canvas 绘制，播放时间与 MPV 同步；以上参数在创建下一个播放器实例时应用。")
        }
    }

    private fun homePercentText(value: Int): String =
        if (value == 0) "关闭" else value.toString() + "%"

    private fun homePlayCountLabel(value: Int): String = when (value) {
        0 -> "不限制"
        50_000 -> "5万"
        100_000 -> "10万"
        500_000 -> "50万"
        else -> "100万"
    }

    private fun addTextPreference(
        title: String,
        subtitle: String,
        current: String,
        onSave: (String) -> Unit,
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(68)
            setPadding(dp(4), dp(11), dp(4), dp(11))
            isClickable = true
            isFocusable = true
            background = selectableItemBackground()
        }
        row.addView(TextView(this).apply {
            text = PiliPlusIconFont.glyph(iconForSetting(title))
            typeface = PiliPlusIconFont.awesome(this@SettingsActivity)
            textSize = 18f
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextColor(accent)
        }, LinearLayout.LayoutParams(dp(36), dp(42)))
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(primary)
        })
        texts.addView(TextView(this).apply {
            text = if (current.isBlank()) subtitle else current
            textSize = 12f
            maxLines = 2
            setTextColor(secondary)
            setPadding(0, dp(3), dp(8), 0)
        })
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        row.setOnClickListener {
            val input = EditText(this).apply {
                hint = "每行一个关键词"
                minLines = 3
                maxLines = 6
                setText(current)
                setSelection(text?.length ?: 0)
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            }
            AlertDialog.Builder(this)
                .setTitle(title)
                .setView(input)
                .setNegativeButton("取消", null)
                .setNeutralButton("清空") { _, _ -> onSave("") ; texts.getChildAt(1).let { (it as TextView).text = subtitle } }
                .setPositiveButton("保存") { _, _ ->
                    val next = input.text?.toString().orEmpty().trim()
                    onSave(next)
                    (texts.getChildAt(1) as TextView).text = if (next.isBlank()) subtitle else next
                }
                .show()
        }
        page.addView(row, LinearLayout.LayoutParams(-1, -2))
        page.addView(separator())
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

    private fun showOtherSettings() {
        showSubpage("其它设置") {
            addSection("诊断与日志")
            addSwitch(
                "诊断日志",
                "启用后写入 Download/piliplus_logs；不会记录 Cookie 原文",
                AppDiagnostics.isEnabled(),
            ) { enabled ->
                if (enabled && !AppDiagnostics.canWriteDownloads(this@SettingsActivity)) {
                    pendingDiagnosticEnable = true
                    requestPermissions(
                        arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE),
                        REQUEST_DIAGNOSTIC_STORAGE,
                    )
                    Toast.makeText(
                        this@SettingsActivity,
                        "请授予存储权限后启用诊断日志",
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    AppDiagnostics.setEnabled(this@SettingsActivity, enabled)
                    Toast.makeText(
                        this@SettingsActivity,
                        if (enabled) "诊断日志已启用：Download/piliplus_logs" else "诊断日志已关闭",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            addSection("其它功能")
            addNote("其它设置项目仍在按照原版 PiliPlus 逐项迁移。")
        }
    }

    @Deprecated("Deprecated in Android API")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_DIAGNOSTIC_STORAGE) return
        val granted = grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED
        val shouldEnable = pendingDiagnosticEnable
        pendingDiagnosticEnable = false
        if (granted && shouldEnable) {
            AppDiagnostics.setEnabled(this, true)
            Toast.makeText(this, "诊断日志已启用：Download/piliplus_logs", Toast.LENGTH_LONG).show()
        } else {
            AppDiagnostics.setEnabled(this, false)
            Toast.makeText(this, "没有存储权限，无法写入 Download/piliplus_logs", Toast.LENGTH_LONG).show()
            showOtherSettings()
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

    private fun selectableItemBackground(): android.graphics.drawable.Drawable? {
        val attributes = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        return attributes.getDrawable(0).also { attributes.recycle() }
    }

    private fun addCategory(
        title: String,
        subtitle: String,
        icon: Int,
        onClick: () -> Unit,
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(68)
            isClickable = true
            isFocusable = true
            background = selectableItemBackground()
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener { onClick() }
        }
        val leading = TextView(this).apply {
            text = PiliPlusIconFont.glyph(icon)
            typeface = PiliPlusIconFont.awesome(this@SettingsActivity)
            textSize = 20f
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextColor(accent)
        }
        row.addView(leading, LinearLayout.LayoutParams(dp(40), dp(48)))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 16f
            includeFontPadding = true
            setTextColor(primary)
            alpha = 1f
        })
        if (subtitle.isNotBlank()) {
            texts.addView(TextView(this).apply {
                text = subtitle
                textSize = 12f
                includeFontPadding = true
                setTextColor(secondary)
                alpha = 1f
                setPadding(0, dp(3), dp(8), 0)
            })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun iconForSetting(title: String): Int = when {
        "画质" in title || "音质" in title -> 0xf03d
        "硬解" in title || "解码" in title -> 0xf0e7
        "双击" in title -> 0xf04b
        "亮度" in title -> 0xf185
        "全屏" in title -> 0xf065
        "时长" in title || "快进" in title -> 0xf017
        "音轨" in title || "音频" in title -> 0xf028
        "字幕" in title -> 0xf086
        "弹幕" in title -> 0xf075
        else -> 0xf013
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
            isClickable = true
            isFocusable = true
            background = selectableItemBackground()
            setPadding(dp(4), dp(10), dp(2), dp(10))
        }
        row.addView(TextView(this).apply {
            text = PiliPlusIconFont.glyph(iconForSetting(title))
            typeface = PiliPlusIconFont.awesome(this@SettingsActivity)
            textSize = 18f
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextColor(accent)
        }, LinearLayout.LayoutParams(dp(36), dp(42)))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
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
            background = selectableItemBackground()
        }
        row.addView(TextView(this).apply {
            text = PiliPlusIconFont.glyph(iconForSetting(title))
            typeface = PiliPlusIconFont.awesome(this@SettingsActivity)
            textSize = 18f
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextColor(accent)
        }, LinearLayout.LayoutParams(dp(36), dp(42)))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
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
    companion object {
        private const val REQUEST_DIAGNOSTIC_STORAGE = 701
    }
}
