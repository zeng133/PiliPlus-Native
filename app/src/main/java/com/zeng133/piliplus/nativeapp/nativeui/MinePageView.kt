package com.zeng133.piliplus.nativeapp.nativeui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.zeng133.piliplus.nativeapp.account.AccountSummary
import com.zeng133.piliplus.nativeapp.model.FavoriteFolder

/** Native My page based on original PiliPlus: user card, stats, quick actions and inline favorites. */
class MinePageView(
    context: Context,
    private val onRefresh: () -> Unit,
    private val onLogin: () -> Unit,
    private val onOpenUser: (String) -> Unit,
    private val onSearch: () -> Unit,
    private val onSwitchAccount: () -> Unit,
    private val onImportCookie: () -> Unit,
    private val onReplyHistory: () -> Unit,
    private val onIncognito: () -> Unit,
    private val onTheme: () -> Unit,
    private val onSettings: () -> Unit,
    private val onShowAllFavorites: () -> Unit,
    private val onOpenFavorite: (FavoriteFolder) -> Unit,
    private val onHistory: () -> Unit,
    private val onSubscriptions: () -> Unit,
    private val onWatchLater: () -> Unit,
    private val onDiagnosticsChanged: (Boolean) -> Unit,
) : FrameLayout(context) {

    private val refresh = SwipeRefreshLayout(context)
    private val content = LinearLayout(context)
    private val avatar = ImageView(context)
    private val name = TextView(context)
    private val levelBadge = TextView(context)
    private val identity = TextView(context)
    private val coinValue = TextView(context)
    private val expValue = TextView(context)
    private val favoriteCount = TextView(context)
    private val levelProgress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
    private val dynamicCount = TextView(context)
    private val followingCount = TextView(context)
    private val followerCount = TextView(context)
    private val favoriteAdapter = FavoritePreviewAdapter(context, onOpenFavorite)
    private val favoriteEmpty = TextView(context)
    private val diagnosticSwitch = Switch(context)
    private val imageLoader = NativeImageLoader.get(context)
    private var currentUid: String? = null

    init {
        setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
        refresh.setColorSchemeColors(0xff00a1d6.toInt())
        refresh.setOnRefreshListener(onRefresh)
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(16), dp(6), dp(16), dp(28))
        scroll.addView(content, FrameLayout.LayoutParams(-1, -2))
        refresh.addView(scroll, ViewGroup.LayoutParams(-1, -1))
        addView(refresh, FrameLayout.LayoutParams(-1, -1))
        buildHeaderActions()
        buildProfile()
        buildStats()
        buildShortcuts()
        buildFavorites()
        buildDiagnostics()
    }

    private fun buildHeaderActions() {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(4))
        }
        row.addView(View(context), LinearLayout.LayoutParams(0, dp(44), 1f))
        addHeaderAction(row, "▤", "评论记录", onReplyHistory)
        addHeaderAction(row, "◉", "无痕模式", onIncognito)
        addHeaderAction(row, "⇄", "切换账号", onSwitchAccount)
        addHeaderAction(row, "☼", "切换主题", onTheme)
        addHeaderAction(row, "⚙", "设置", onSettings)
        content.addView(row)
    }

    private fun addHeaderAction(parent: LinearLayout, glyph: String, description: String, click: () -> Unit) {
        val item = TextView(context).apply {
            text = glyph
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(secondary())
            contentDescription = description
            isClickable = true
            isFocusable = true
            background = selectableItemBackground()
            setOnClickListener { click() }
        }
        parent.addView(item, LinearLayout.LayoutParams(dp(42), dp(44)))
    }

    private fun buildProfile() {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(2))
        }
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = selectableItemBackground()
        }
        avatar.scaleType = ImageView.ScaleType.CENTER_CROP
        avatar.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xff777777.toInt())
        }
        avatar.clipToOutline = true
        top.addView(avatar, LinearLayout.LayoutParams(dp(55), dp(55)))

        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(8), 0)
        }
        val nameRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        name.textSize = 17f
        name.typeface = Typeface.DEFAULT_BOLD
        name.setTextColor(primary())
        name.maxLines = 1
        name.ellipsize = android.text.TextUtils.TruncateAt.END
        nameRow.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        levelBadge.textSize = 9f
        levelBadge.typeface = Typeface.DEFAULT_BOLD
        levelBadge.setTextColor(Color.WHITE)
        levelBadge.gravity = Gravity.CENTER
        levelBadge.setPadding(dp(4), dp(1), dp(4), dp(1))
        levelBadge.background = GradientDrawable().apply {
            cornerRadius = dp(2).toFloat()
            setColor(0xffd84a4a.toInt())
        }
        nameRow.addView(levelBadge, LinearLayout.LayoutParams(-2, dp(14)))
        labels.addView(nameRow)

        val moneyRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, 0)
        }
        coinValue.textSize = 12f
        coinValue.setTextColor(secondary())
        expValue.textSize = 12f
        expValue.setTextColor(secondary())
        moneyRow.addView(coinValue)
        moneyRow.addView(View(context), LinearLayout.LayoutParams(dp(16), 1))
        moneyRow.addView(expValue)
        labels.addView(moneyRow)

        identity.textSize = 11f
        identity.setTextColor(secondary())
        identity.visibility = View.GONE
        labels.addView(identity)

        levelProgress.max = 1000
        levelProgress.progress = 0
        levelProgress.progressTintList = android.content.res.ColorStateList.valueOf(
            color(android.R.attr.textColorSecondary, 0xff8a8a8a.toInt())
        )
        levelProgress.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x44808080)
        labels.addView(levelProgress, LinearLayout.LayoutParams(dp(225), dp(3)).apply {
            topMargin = dp(5)
        })
        top.addView(labels, LinearLayout.LayoutParams(0, dp(64), 1f))
        top.setOnClickListener {
            val uid = currentUid
            if (uid.isNullOrBlank()) onLogin() else onOpenUser(uid)
        }
        top.setOnLongClickListener {
            onImportCookie()
            true
        }
        card.addView(top)
        content.addView(card)
    }

    private fun buildStats() {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(16))
        }
        addStat(row, dynamicCount, "动态")
        addStat(row, followingCount, "关注")
        addStat(row, followerCount, "粉丝")
        content.addView(row)
    }

    private fun addStat(parent: LinearLayout, value: TextView, label: String) {
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(7), dp(8), dp(7))
        }
        value.text = "—"
        value.textSize = 17f
        value.typeface = Typeface.DEFAULT_BOLD
        value.setTextColor(primary())
        val desc = TextView(context).apply {
            text = label
            textSize = 11f
            setTextColor(secondary())
            setPadding(0, dp(3), 0, 0)
        }
        col.addView(value)
        col.addView(desc)
        parent.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun buildShortcuts() {
        val grid = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        addShortcut(grid, "⇩", "离线缓存") {
            Toast.makeText(context, "离线缓存功能正在迁移", Toast.LENGTH_SHORT).show()
        }
        addShortcut(grid, "◷", "观看记录", onHistory)
        addShortcut(grid, "▤", "我的订阅", onSubscriptions)
        addShortcut(grid, "◷", "稍后再看", onWatchLater)
        content.addView(grid, LinearLayout.LayoutParams(-1, dp(80)))
        content.addView(separator())
    }

    private fun addShortcut(parent: LinearLayout, glyph: String, title: String, click: () -> Unit) {
        val tile = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = selectableItemBackground()
            setOnClickListener { click() }
        }
        tile.addView(TextView(context).apply {
            text = glyph
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(secondary())
        }, LinearLayout.LayoutParams(-1, dp(42)))
        tile.addView(TextView(context).apply {
            text = title
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(primary())
        })
        parent.addView(tile, LinearLayout.LayoutParams(0, -1, 1f))
    }

    private fun buildFavorites() {
        val heading = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(2), dp(4))
        }
        val titleGroup = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = selectableItemBackground()
            setOnClickListener { onShowAllFavorites() }
        }
        titleGroup.addView(sectionTitle("我的收藏"))
        favoriteCount.text = "0"
        favoriteCount.textSize = 13f
        favoriteCount.setTextColor(secondary())
        favoriteCount.setPadding(dp(10), 0, dp(3), 0)
        titleGroup.addView(favoriteCount)
        titleGroup.addView(TextView(context).apply {
            text = "›"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(secondary())
            setPadding(dp(1), 0, dp(3), 0)
        })
        heading.addView(titleGroup, LinearLayout.LayoutParams(0, dp(42), 1f))
        val refreshButton = TextView(context).apply {
            text = "⟳"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(secondary())
            isClickable = true
            isFocusable = true
            contentDescription = "刷新收藏夹"
            background = selectableItemBackground()
            setOnClickListener { onRefresh() }
        }
        heading.addView(refreshButton, LinearLayout.LayoutParams(dp(42), dp(42)))
        content.addView(heading)

        val list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
            adapter = favoriteAdapter
            itemAnimator = null
            overScrollMode = View.OVER_SCROLL_NEVER
            setHasFixedSize(true)
            clipToPadding = false
            setPadding(dp(2), dp(2), dp(16), dp(5))
        }
        content.addView(list, LinearLayout.LayoutParams(-1, dp(184)))
        favoriteEmpty.text = "登录后即可查看自己的收藏夹"
        favoriteEmpty.textSize = 12f
        favoriteEmpty.setTextColor(secondary())
        favoriteEmpty.gravity = Gravity.CENTER
        favoriteEmpty.visibility = View.GONE
        content.addView(favoriteEmpty, LinearLayout.LayoutParams(-1, dp(54)))
        content.addView(separator())
    }

    private fun buildDiagnostics() {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(12), dp(4), dp(6))
        }
        val description = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        description.addView(TextView(context).apply {
            text = "诊断日志"
            textSize = 14f
            setTextColor(primary())
        })
        description.addView(TextView(context).apply {
            text = "仅在启用时写入 Download/piliplus_logs；不会记录 Cookie"
            textSize = 11f
            setTextColor(secondary())
            setPadding(0, dp(3), dp(4), 0)
        })
        row.addView(description, LinearLayout.LayoutParams(0, -2, 1f))
        diagnosticSwitch.isChecked = false
        diagnosticSwitch.setOnCheckedChangeListener { _, checked -> onDiagnosticsChanged(checked) }
        row.addView(diagnosticSwitch)
        content.addView(row)
    }

    fun setProfile(summary: AccountSummary?, loggedIn: Boolean, loading: Boolean = false) {
        currentUid = summary?.profile?.mid ?: if (loggedIn) currentUid else null
        if (!loggedIn) {
            avatar.setImageDrawable(null)
            name.text = "点击登录"
            levelBadge.text = ""
            levelBadge.visibility = View.GONE
            coinValue.text = "硬币 -"
            expValue.text = "经验 -"
            identity.text = "登录后同步账号信息、收藏和个人数据"
            identity.visibility = View.VISIBLE
            levelProgress.progress = 0
            dynamicCount.text = "—"
            followingCount.text = "—"
            followerCount.text = "—"
            return
        }
        if (summary == null) {
            name.text = if (loading) "正在加载账号信息…" else "账号信息暂不可用"
            levelBadge.visibility = View.GONE
            coinValue.text = "硬币 -"
            expValue.text = "经验 -"
            identity.text = ""
            identity.visibility = View.GONE
            return
        }
        currentUid = summary.profile.mid
        name.text = summary.profile.name.ifBlank { "Bilibili 用户" }
        levelBadge.text = "LV" + summary.level
        levelBadge.visibility = View.VISIBLE
        coinValue.text = "硬币 " + summary.money.toString()
        expValue.text = "经验 " + summary.currentExp + "/" + summary.nextExp
        identity.text = ""
        identity.visibility = View.GONE
        levelProgress.progress = if (summary.nextExp > 0) {
            ((summary.currentExp * 1000L) / summary.nextExp).toInt().coerceIn(0, 1000)
        } else 0
        dynamicCount.text = compact(summary.dynamicCount)
        followingCount.text = compact(summary.following)
        followerCount.text = compact(summary.follower)
        if (summary.profile.avatar.isNotBlank()) imageLoader.load(summary.profile.avatar, avatar, dp(55))
    }

    fun submitFavorites(items: List<FavoriteFolder>) {
        favoriteAdapter.submit(items)
        favoriteCount.text = items.size.toString()
        favoriteEmpty.text = "暂无收藏夹"
        favoriteEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    fun showFavoritesLoginRequired() {
        favoriteAdapter.submit(emptyList())
        favoriteCount.text = "0"
        favoriteEmpty.text = "登录后即可查看自己的收藏夹"
        favoriteEmpty.visibility = View.VISIBLE
    }

    fun setRefreshing(value: Boolean) { refresh.isRefreshing = value }

    fun setDiagnosticsEnabled(value: Boolean) {
        diagnosticSwitch.setOnCheckedChangeListener(null)
        diagnosticSwitch.isChecked = value
        diagnosticSwitch.setOnCheckedChangeListener { _, checked -> onDiagnosticsChanged(checked) }
    }

    fun showError(message: String) {
        identity.text = message
        identity.visibility = View.VISIBLE
    }

    private fun sectionTitle(text: String) = TextView(context).apply {
        this.text = text
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(primary())
    }

    private fun separator() = View(context).apply {
        setBackgroundColor(if (isNight()) 0xff454545.toInt() else 0x1f000000)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1))
    }

    private fun selectableItemBackground(): android.graphics.drawable.Drawable? {
        val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        return attrs.getDrawable(0).also { attrs.recycle() }
    }

    private fun primary() = color(android.R.attr.textColorPrimary, Color.BLACK)
    private fun secondary() = color(android.R.attr.textColorSecondary, Color.GRAY)
    private fun isNight() = (resources.configuration.uiMode and 0x30) == 0x20
    private fun color(attribute: Int, fallback: Int): Int {
        val typed = TypedValue()
        if (!context.theme.resolveAttribute(attribute, typed, true)) return fallback
        return if (typed.resourceId != 0) context.getColor(typed.resourceId) else typed.data
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun compact(value: Long): String = when {
        value >= 100_000_000 -> (value / 100_000_000).toString() + "亿"
        value >= 10_000 -> (value / 10_000).toString() + "万"
        else -> value.toString()
    }

    private class FavoritePreviewAdapter(
        private val context: Context,
        private val onClick: (FavoriteFolder) -> Unit,
    ) : RecyclerView.Adapter<FavoritePreviewHolder>() {
        private val items = ArrayList<FavoriteFolder>()
        private val images = NativeImageLoader.get(context)

        fun submit(next: List<FavoriteFolder>) {
            items.clear()
            items.addAll(next)
            notifyDataSetChanged()
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FavoritePreviewHolder {
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(dp(180), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                    rightMargin = dp(14)
                }
                isClickable = true
                isFocusable = true
                foreground = selectableItemBackground()
                setPadding(0, 0, 0, 0)
            }
            val cover = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    setColor(0xff777777.toInt())
                    cornerRadius = dp(12).toFloat()
                }
                clipToOutline = true
            }
            root.addView(cover, LinearLayout.LayoutParams(-1, dp(110)))
            val title = TextView(context).apply {
                textSize = 13f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(color(android.R.attr.textColorPrimary, Color.BLACK))
                setPadding(dp(3), dp(5), dp(3), 0)
            }
            val meta = TextView(context).apply {
                textSize = 10f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(color(android.R.attr.textColorSecondary, Color.GRAY))
                setPadding(dp(3), dp(3), dp(3), 0)
            }
            root.addView(title)
            root.addView(meta)
            return FavoritePreviewHolder(root, cover, title, meta)
        }

        override fun onBindViewHolder(holder: FavoritePreviewHolder, position: Int) {
            val item = items[position]
            holder.title.text = item.title
            holder.meta.text = "共" + item.mediaCount + "条视频 · " + if ((item.attr and 1) == 0) "公开" else "私密"
            images.load(item.cover, holder.cover, dp(184))
            holder.itemView.setOnClickListener { onClick(item) }
        }

        private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
        private fun color(attribute: Int, fallback: Int): Int {
            val typed = TypedValue()
            if (!context.theme.resolveAttribute(attribute, typed, true)) return fallback
            return if (typed.resourceId != 0) context.getColor(typed.resourceId) else typed.data
        }
        private fun selectableItemBackground(): android.graphics.drawable.Drawable? {
            val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
            return attrs.getDrawable(0).also { attrs.recycle() }
        }
    }

    private class FavoritePreviewHolder(
        itemView: View,
        val cover: ImageView,
        val title: TextView,
        val meta: TextView,
    ) : RecyclerView.ViewHolder(itemView)
}
