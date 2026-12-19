package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.account.LoginActivity
import com.zeng133.piliplus.nativeapp.data.HistoryRepository
import com.zeng133.piliplus.nativeapp.data.HistorySettingsStore
import com.zeng133.piliplus.nativeapp.data.WatchHistoryItem
import com.zeng133.piliplus.nativeapp.data.WatchHistoryPage
import com.zeng133.piliplus.nativeapp.nativeui.NativeImageLoader
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Native account watch history, following PiliPlus' cursor and playback-progress behavior. */
class HistoryActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var sessions: AccountSessionStore
    private lateinit var http: BiliHttpClient
    private lateinit var repository: HistoryRepository
    private lateinit var accountId: String
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var list: RecyclerView
    private lateinit var empty: TextView
    private lateinit var pauseAction: TextView
    private lateinit var clearAction: TextView
    private lateinit var adapter: HistoryAdapter
    private val records = ArrayList<WatchHistoryItem>()
    private var loading = false
    private var hasMore = true
    private var maxCursor: Long? = null
    private var viewAtCursor: Long? = null
    private var pauseStateLoaded = false
    private var historyPaused = false
    private var hasEnteredForeground = false

    override fun onResume() {
        super.onResume()
        if (hasEnteredForeground && accountId.isNotBlank()) {
            loadPauseStatus()
            loadHistory(refresh = true)
        }
        hasEnteredForeground = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessions = AccountSessionStore(this)
        accountId = sessions.activeAccountId().orEmpty()
        if (accountId.isBlank() || !sessions.get(accountId).loggedIn) {
            Toast.makeText(this, "请先登录 Bilibili 账号", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        http = BiliHttpClient(sessions)
        repository = HistoryRepository(http, sessions)
        historyPaused = HistorySettingsStore(this).paused
        buildPage()
        loadPauseStatus()
        loadHistory(refresh = true)
    }

    private fun buildPage() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pageBackground())
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
        }
        val back = TextView(this).apply {
            text = "‹"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(primaryText())
            background = selectableBackground()
            isClickable = true
            isFocusable = true
            contentDescription = "返回"
            setOnClickListener { finish() }
        }
        toolbar.addView(back, LinearLayout.LayoutParams(dp(44), dp(52)))
        toolbar.addView(TextView(this).apply {
            text = "观看记录"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primaryText())
        }, LinearLayout.LayoutParams(0, -2, 1f))
        pauseAction = toolbarAction("暂停记录") {
            confirmPauseChange()
        }
        toolbar.addView(pauseAction, LinearLayout.LayoutParams(-2, dp(44)))
        clearAction = toolbarAction("清空") {
            confirmClear()
        }
        toolbar.addView(clearAction, LinearLayout.LayoutParams(-2, dp(44)))
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(52)))

        swipe = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(0xff00a1d6.toInt())
            setOnRefreshListener { loadHistory(refresh = true) }
        }
        val container = FrameLayout(this)
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@HistoryActivity)
            itemAnimator = null
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(18))
        }
        adapter = HistoryAdapter()
        list.adapter = adapter
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || loading || !hasMore) return
                val manager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val last = manager.findLastVisibleItemPosition()
                if (last >= adapter.itemCount - 4) loadHistory(refresh = false)
            }
        })
        container.addView(list, FrameLayout.LayoutParams(-1, -1))
        empty = TextView(this).apply {
            text = "正在加载观看记录…"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(secondaryText())
        }
        container.addView(empty, FrameLayout.LayoutParams(-1, -1))
        swipe.addView(container, ViewGroup.LayoutParams(-1, -1))
        root.addView(swipe, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        updatePauseAction()
    }

    private fun loadPauseStatus() {
        io.execute {
            val result = runCatching { repository.pauseStatus(accountId) }
            main.post {
                if (isFinishing || isDestroyed) return@post
                result.onSuccess { paused ->
                    historyPaused = paused
                    pauseStateLoaded = true
                    HistorySettingsStore(this).paused = paused
                    updatePauseAction()
                }.onFailure {
                    // Keep the last locally cached state; history-list access remains usable.
                    updatePauseAction()
                }
            }
        }
    }

    private fun loadHistory(refresh: Boolean) {
        if (loading) {
            if (refresh) swipe.isRefreshing = false
            return
        }
        if (!refresh && !hasMore) return
        loading = true
        if (refresh) {
            maxCursor = null
            viewAtCursor = null
            hasMore = true
            swipe.isRefreshing = true
        }
        empty.visibility = if (records.isEmpty()) View.VISIBLE else View.GONE
        if (records.isEmpty()) empty.text = "正在加载观看记录…"
        val requestedMax = if (refresh) null else maxCursor
        val requestedViewAt = if (refresh) null else viewAtCursor
        io.execute {
            val result = runCatching {
                repository.load(accountId, requestedMax, requestedViewAt)
            }
            main.post {
                if (isFinishing || isDestroyed) return@post
                loading = false
                swipe.isRefreshing = false
                result.onSuccess { page ->
                    applyPage(page, refresh)
                }.onFailure { error ->
                    if (records.isEmpty()) {
                        empty.visibility = View.VISIBLE
                        empty.text = "观看记录加载失败：${error.message ?: "网络异常"}"
                    }
                    Toast.makeText(
                        this,
                        error.message ?: "观看记录加载失败",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    private fun applyPage(page: WatchHistoryPage, refresh: Boolean) {
        if (refresh) records.clear()
        val existing = records.mapNotNull { it.deleteKey }.toHashSet()
        page.items.forEach { item ->
            val key = item.deleteKey
            if (key == null || existing.add(key)) records.add(item)
        }
        val last = page.items.lastOrNull()
        if (last == null || last.aid <= 0L || last.viewAt <= 0L) {
            hasMore = false
            maxCursor = null
            viewAtCursor = null
        } else {
            maxCursor = last.aid
            viewAtCursor = last.viewAt
            hasMore = page.items.size >= HistoryRepository.DEFAULT_PAGE_SIZE
        }
        adapter.notifyDataSetChanged()
        empty.visibility = if (records.isEmpty()) View.VISIBLE else View.GONE
        if (records.isEmpty()) empty.text = "暂无观看记录"
    }

    private fun confirmPauseChange() {
        val next = !historyPaused
        AlertDialog.Builder(this)
            .setTitle(if (next) "暂停观看记录" else "恢复观看记录")
            .setMessage(if (next) "暂停后，接下来的视频播放进度将不会记入观看记录。" else "恢复后，视频播放进度将重新记入观看记录。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认") { _, _ -> updatePauseState(next) }
            .show()
    }

    private fun updatePauseState(paused: Boolean) {
        pauseAction.isEnabled = false
        io.execute {
            val result = runCatching { repository.setPaused(accountId, paused) }
            main.post {
                if (isFinishing || isDestroyed) return@post
                pauseAction.isEnabled = true
                result.onSuccess {
                    historyPaused = paused
                    pauseStateLoaded = true
                    HistorySettingsStore(this).paused = paused
                    updatePauseAction()
                    Toast.makeText(this, if (paused) "已暂停观看记录" else "已恢复观看记录", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(this, it.message ?: "操作失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun confirmClear() {
        if (records.isEmpty()) {
            Toast.makeText(this, "当前没有可清空的记录", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("清空观看记录")
            .setMessage("确定清空账号的全部观看记录吗？此操作无法撤销。")
            .setNegativeButton("取消", null)
            .setPositiveButton("清空") { _, _ -> clearHistory() }
            .show()
    }

    private fun clearHistory() {
        clearAction.isEnabled = false
        io.execute {
            val result = runCatching { repository.clear(accountId) }
            main.post {
                if (isFinishing || isDestroyed) return@post
                clearAction.isEnabled = true
                result.onSuccess {
                    records.clear()
                    maxCursor = null
                    viewAtCursor = null
                    hasMore = false
                    adapter.notifyDataSetChanged()
                    empty.visibility = View.VISIBLE
                    empty.text = "暂无观看记录"
                    Toast.makeText(this, "观看记录已清空", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(this, it.message ?: "清空失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun deleteHistory(item: WatchHistoryItem) {
        if (item.deleteKey == null) {
            Toast.makeText(this, "此记录缺少删除标识", Toast.LENGTH_SHORT).show()
            return
        }
        io.execute {
            val result = runCatching { repository.delete(accountId, listOf(item)) }
            main.post {
                if (isFinishing || isDestroyed) return@post
                result.onSuccess {
                    records.remove(item)
                    adapter.notifyDataSetChanged()
                    empty.visibility = if (records.isEmpty()) View.VISIBLE else View.GONE
                    if (records.isEmpty()) empty.text = "暂无观看记录"
                    Toast.makeText(this, "已删除观看记录", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(this, it.message ?: "删除失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun openHistoryItem(item: WatchHistoryItem) {
        if (!item.isUgcArchive || item.bvid.isBlank()) {
            Toast.makeText(this, "该记录类型暂未迁移到 Native 播放页", Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(Intent(this, VideoDetailActivity::class.java).apply {
            putExtra("bvid", item.bvid)
            putExtra("aid", item.aid)
            putExtra("cid", item.cid)
            putExtra("cover", item.cover)
            putExtra("title", item.title)
            putExtra(EXTRA_START_POSITION_MS, item.progressMs)
        })
    }

    private fun updatePauseAction() {
        pauseAction.text = if (historyPaused) "恢复记录" else "暂停记录"
        pauseAction.contentDescription = if (historyPaused) "恢复观看记录" else "暂停观看记录"
        pauseAction.alpha = if (pauseStateLoaded) 1f else 0.75f
    }

    private fun toolbarAction(label: String, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(accentColor())
        setPadding(dp(8), 0, dp(8), 0)
        background = selectableBackground()
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private inner class HistoryAdapter : RecyclerView.Adapter<HistoryHolder>() {
        private val images = NativeImageLoader.get(this@HistoryActivity)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HistoryHolder {
            val row = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(7), dp(12), dp(7))
                minimumHeight = dp(112)
                background = selectableBackground()
                isClickable = true
                isFocusable = true
            }
            val coverFrame = FrameLayout(parent.context).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(0xff777777.toInt())
                }
                clipToOutline = true
            }
            val cover = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            coverFrame.addView(cover, FrameLayout.LayoutParams(-1, -1))
            row.addView(coverFrame, LinearLayout.LayoutParams(dp(144), dp(90)))
            val textColumn = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(4), 0)
            }
            val title = TextView(parent.context).apply {
                textSize = 14f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(primaryText())
            }
            val author = TextView(parent.context).apply {
                textSize = 11f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(secondaryText())
                setPadding(0, dp(4), 0, 0)
            }
            val meta = TextView(parent.context).apply {
                textSize = 10f
                maxLines = 1
                setTextColor(secondaryText())
                setPadding(0, dp(3), 0, 0)
            }
            val progressText = TextView(parent.context).apply {
                textSize = 10f
                setTextColor(secondaryText())
                setPadding(0, dp(3), 0, 0)
            }
            val progress = ProgressBar(parent.context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                progressTintList = android.content.res.ColorStateList.valueOf(accentColor())
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x33808080)
            }
            textColumn.addView(title)
            textColumn.addView(author)
            textColumn.addView(meta)
            textColumn.addView(progressText)
            textColumn.addView(progress, LinearLayout.LayoutParams(-1, dp(3)).apply {
                topMargin = dp(3)
            })
            row.addView(textColumn, LinearLayout.LayoutParams(0, -1, 1f))
            val delete = TextView(parent.context).apply {
                text = "×"
                textSize = 23f
                gravity = Gravity.CENTER
                setTextColor(secondaryText())
                background = selectableBackground()
                contentDescription = "删除记录"
            }
            row.addView(delete, LinearLayout.LayoutParams(dp(28), dp(42)))
            return HistoryHolder(row, cover, title, author, meta, progressText, progress, delete)
        }

        override fun onBindViewHolder(holder: HistoryHolder, position: Int) {
            val item = records[position]
            holder.title.text = item.title
            holder.author.text = when {
                item.authorName.isNotBlank() -> item.authorName
                item.showTitle.isNotBlank() -> item.showTitle
                else -> " "
            }
            holder.meta.text = buildString {
                if (item.badge.isNotBlank()) append(item.badge).append(" · ")
                append(formatViewAt(item.viewAt))
            }
            val duration = item.durationSeconds
            when {
                duration <= 0 -> {
                    holder.progressText.text = ""
                    holder.progress.progress = 0
                }
                item.progressSeconds < 0 -> {
                    holder.progressText.text = "已看完"
                    holder.progress.progress = 1000
                }
                else -> {
                    val current = item.progressSeconds.coerceAtLeast(0)
                    holder.progressText.text = "${formatSeconds(current)} / ${formatSeconds(duration)}"
                    holder.progress.progress = ((current.toDouble() / duration) * 1000).toInt().coerceIn(0, 1000)
                }
            }
            images.load(item.cover, holder.cover, dp(144))
            holder.itemView.setOnClickListener { openHistoryItem(item) }
            holder.delete.setOnClickListener { deleteHistory(item) }
        }

        override fun getItemCount(): Int = records.size
    }

    private class HistoryHolder(
        itemView: View,
        val cover: ImageView,
        val title: TextView,
        val author: TextView,
        val meta: TextView,
        val progressText: TextView,
        val progress: ProgressBar,
        val delete: TextView,
    ) : RecyclerView.ViewHolder(itemView)

    private fun formatViewAt(seconds: Long): String {
        if (seconds <= 0L) return "观看时间未知"
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(seconds * 1000L))
        }.getOrDefault("")
    }

    private fun formatSeconds(value: Int): String {
        val hours = value / 3600
        val minutes = (value % 3600) / 60
        val seconds = value % 60
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
        else "%d:%02d".format(minutes, seconds)
    }

    private fun selectableBackground(): android.graphics.drawable.Drawable? {
        val attrs = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        return attrs.getDrawable(0).also { attrs.recycle() }
    }

    private fun pageBackground(): Int = resolveColor(android.R.attr.colorBackground, Color.WHITE)
    private fun primaryText(): Int = resolveColor(android.R.attr.textColorPrimary, Color.BLACK)
    private fun secondaryText(): Int = resolveColor(android.R.attr.textColorSecondary, Color.GRAY)
    private fun accentColor(): Int = 0xff00a1d6.toInt()
    private fun resolveColor(attribute: Int, fallback: Int): Int {
        val typed = android.util.TypedValue()
        if (!theme.resolveAttribute(attribute, typed, true)) return fallback
        return if (typed.resourceId != 0) getColor(typed.resourceId) else typed.data
    }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onDestroy() {
        io.shutdownNow()
        runCatching { http.close() }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_START_POSITION_MS = "start_position_ms"
    }
}
