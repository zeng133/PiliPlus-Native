package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.data.SearchRepository
import com.zeng133.piliplus.nativeapp.model.VideoItem
import com.zeng133.piliplus.nativeapp.nativeui.NativeImageLoader
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import org.json.JSONArray
import java.util.concurrent.Executors

/** Native video search page following PiliPlus search endpoints and interactions. */
class SearchActivity : Activity() {
    private data class SortOption(val label: String, val order: String)

    private val sortOptions = listOf(
        SortOption("综合", ""),
        SortOption("最多播放", "click"),
        SortOption("最新发布", "pubdate"),
        SortOption("弹幕最多", "dm"),
        SortOption("收藏最多", "stow"),
    )

    private val io = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var sessions: AccountSessionStore
    private lateinit var http: BiliHttpClient
    private lateinit var repository: SearchRepository

    private lateinit var keywordInput: EditText
    private lateinit var clearButton: TextView
    private lateinit var homeScroll: ScrollView
    private lateinit var homeContent: LinearLayout
    private lateinit var resultArea: LinearLayout
    private lateinit var sortRow: LinearLayout
    private lateinit var resultStatus: TextView
    private lateinit var refresh: SwipeRefreshLayout
    private lateinit var recycler: RecyclerView
    private lateinit var adapter: SearchAdapter

    private val history = ArrayList<String>()
    private val suggestions = ArrayList<SearchRepository.Suggestion>()
    private val results = ArrayList<VideoItem>()
    private var currentKeyword = ""
    private var currentOrder = ""
    private var page = 1
    private var loading = false
    private var hasMore = true
    private var showingResults = false
    private var searchGeneration = 0
    private var suggestGeneration = 0
    private var destroyed = false
    private var suggestRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessions = AccountSessionStore(this)
        http = BiliHttpClient(sessions)
        repository = SearchRepository(http)
        loadHistory()
        buildPage()
        showHome()
    }

    private fun buildPage() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor())
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(5), dp(10), dp(5))
            setBackgroundColor(bgColor())
        }
        val back = TextView(this).apply {
            text = "‹"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(primaryText())
            setOnClickListener { finish() }
        }
        toolbar.addView(back, LinearLayout.LayoutParams(dp(38), dp(44)))
        keywordInput = EditText(this).apply {
            setSingleLine(true)
            textSize = 15f
            hint = "搜索视频、UP主或 BV 号"
            setTextColor(primaryText())
            setHintTextColor(secondaryText())
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setPadding(dp(10), 0, dp(8), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(surfaceColor())
            }
        }
        toolbar.addView(keywordInput, LinearLayout.LayoutParams(0, dp(40), 1f))
        clearButton = TextView(this).apply {
            text = "×"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(secondaryText())
            visibility = View.GONE
            setOnClickListener {
                keywordInput.text?.clear()
                keywordInput.requestFocus()
            }
        }
        toolbar.addView(clearButton, LinearLayout.LayoutParams(dp(34), dp(42)))
        val searchButton = TextView(this).apply {
            text = "搜索"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(primaryColor())
            setPadding(dp(7), 0, dp(2), 0)
            setOnClickListener { submitSearch(keywordInput.text?.toString().orEmpty()) }
        }
        toolbar.addView(searchButton, LinearLayout.LayoutParams(dp(48), dp(42)))
        root.addView(toolbar)

        homeScroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        homeContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        homeScroll.addView(homeContent)
        root.addView(homeScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        resultArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        sortRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sortScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(sortRow)
        }
        resultArea.addView(sortScroll, LinearLayout.LayoutParams(-1, dp(44)))
        resultStatus = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(secondaryText())
            setPadding(dp(14), 0, dp(14), dp(4))
        }
        resultArea.addView(resultStatus)
        refresh = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(primaryColor())
        }
        recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@SearchActivity)
            setHasFixedSize(true)
            itemAnimator = null
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(16))
        }
        adapter = SearchAdapter(this) { item -> openVideo(item) }
        recycler.adapter = adapter
        refresh.setOnRefreshListener { loadPage(refreshPage = true) }
        refresh.addView(recycler, ViewGroup.LayoutParams(-1, -1))
        resultArea.addView(refresh, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(resultArea, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        keywordInput.requestFocus()
        keywordInput.post {
            val inputManager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            inputManager.showSoftInput(keywordInput, InputMethodManager.SHOW_IMPLICIT)
        }

        keywordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                submitSearch(keywordInput.text?.toString().orEmpty())
                true
            } else false
        }
        keywordInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val text = s?.toString().orEmpty()
                clearButton.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
                if (showingResults && text != currentKeyword) {
                    showingResults = false
                    resultArea.visibility = View.GONE
                    homeScroll.visibility = View.VISIBLE
                }
                scheduleSuggest(text)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || loading || !hasMore || results.isEmpty()) return
                val manager = rv.layoutManager as LinearLayoutManager
                if (manager.findLastVisibleItemPosition() >= adapter.itemCount - 4) {
                    loadPage(refreshPage = false)
                }
            }
        })
    }

    private fun showHome() {
        showingResults = false
        homeScroll.visibility = View.VISIBLE
        resultArea.visibility = View.GONE
        renderHome()
    }

    private fun renderHome() {
        homeContent.removeAllViews()
        val query = keywordInput.text?.toString().orEmpty()
        if (suggestions.isNotEmpty() && query.isNotBlank()) {
            homeContent.addView(sectionLabel("搜索建议"))
            suggestions.forEach { suggestion ->
                homeContent.addView(homeRow(suggestion.display.ifBlank { suggestion.term }) {
                    keywordInput.setText(suggestion.term)
                    keywordInput.setSelection(keywordInput.text?.length ?: 0)
                    submitSearch(suggestion.term)
                })
            }
        }
        homeContent.addView(sectionLabel("搜索历史"))
        if (history.isEmpty()) {
            homeContent.addView(TextView(this).apply {
                text = "暂无搜索历史"
                textSize = 13f
                setTextColor(secondaryText())
                setPadding(dp(4), dp(8), 0, dp(12))
            })
        } else {
            history.forEach { word ->
                homeContent.addView(homeRow(word) {
                    keywordInput.setText(word)
                    keywordInput.setSelection(word.length)
                    submitSearch(word)
                })
            }
            val clearHistory = TextView(this).apply {
                text = "清空搜索历史"
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(secondaryText())
                setPadding(dp(8), dp(12), dp(8), dp(8))
                setOnClickListener {
                    history.clear()
                    saveHistory()
                    renderHome()
                }
            }
            homeContent.addView(clearHistory)
        }
        homeContent.addView(TextView(this).apply {
            text = "搜索视频标题、UP 主名称，或粘贴 BV 号关键词。"
            textSize = 12f
            setTextColor(secondaryText())
            setPadding(dp(4), dp(22), dp(4), 0)
        })
    }

    private fun scheduleSuggest(text: String) {
        suggestRunnable?.let(main::removeCallbacks)
        val generation = ++suggestGeneration
        if (text.isBlank() || showingResults) {
            suggestions.clear()
            if (!showingResults && ::homeContent.isInitialized) renderHome()
            return
        }
        val task = Runnable {
            val accountId = sessions.activeAccountId()
            io.execute {
                val result = runCatching { repository.searchSuggest(text, accountId) }
                main.post {
                    if (destroyed || generation != suggestGeneration ||
                        keywordInput.text?.toString() != text || showingResults) return@post
                    suggestions.clear()
                    result.onSuccess { suggestions.addAll(it.take(8)) }
                    renderHome()
                }
            }
        }
        suggestRunnable = task
        main.postDelayed(task, 300)
    }

    private fun submitSearch(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) {
            Toast.makeText(this, "请输入搜索关键词", Toast.LENGTH_SHORT).show()
            return
        }
        currentKeyword = text
        searchGeneration++
        loading = false
        suggestGeneration++
        suggestRunnable?.let(main::removeCallbacks)
        addHistory(text)
        showingResults = true
        homeScroll.visibility = View.GONE
        resultArea.visibility = View.VISIBLE
        suggestions.clear()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(keywordInput.windowToken, 0)
        keywordInput.clearFocus()
        currentOrder = ""
        renderSortOptions()
        loadPage(refreshPage = true)
    }

    private fun renderSortOptions() {
        sortRow.removeAllViews()
        sortOptions.forEach { option ->
            val selected = option.order == currentOrder
            val chip = TextView(this).apply {
                text = option.label
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(dp(13), dp(6), dp(13), dp(6))
                setTextColor(if (selected) primaryColor() else secondaryText())
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(if (selected) selectedSurface() else Color.TRANSPARENT)
                }
                setOnClickListener {
                    if (currentOrder == option.order) return@setOnClickListener
                    currentOrder = option.order
                    renderSortOptions()
                    loadPage(refreshPage = true)
                }
            }
            sortRow.addView(chip, LinearLayout.LayoutParams(-2, dp(36)).apply {
                leftMargin = dp(5)
                rightMargin = dp(3)
            })
        }
    }

    private fun loadPage(refreshPage: Boolean) {
        if (currentKeyword.isBlank() || (loading && !refreshPage)) {
            if (refreshPage) refresh.isRefreshing = false
            return
        }
        if (refreshPage) {
            searchGeneration++
            loading = false
        }
        loading = true
        val requestedPage = if (refreshPage) 1 else page + 1
        val generation = searchGeneration
        val keyword = currentKeyword
        val order = currentOrder
        val accountId = sessions.activeAccountId()
        if (refreshPage) {
            results.clear()
            adapter.submit(emptyList())
            hasMore = true
            resultStatus.text = "正在搜索…"
        } else {
            resultStatus.text = "正在加载更多…"
        }
        io.execute {
            val result = runCatching {
                repository.searchVideos(keyword, requestedPage, order, accountId)
            }
            main.post {
                if (destroyed || generation != searchGeneration || keyword != currentKeyword) return@post
                loading = false
                refresh.isRefreshing = false
                result.onSuccess { items ->
                    if (refreshPage) results.clear()
                    results.addAll(items)
                    page = requestedPage
                    hasMore = items.size >= 20
                    adapter.submit(results.toList())
                    resultStatus.text = if (results.isEmpty()) {
                        "没有找到相关视频"
                    } else {
                        "找到相关视频 · 第 ${page} 页"
                    }
                }.onFailure { error ->
                    resultStatus.text = "搜索失败：${error.message ?: "网络异常"}"
                    if (results.isNotEmpty()) {
                        Toast.makeText(this, "加载失败，请稍后重试", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun openVideo(item: VideoItem) {
        startActivity(Intent(this, VideoDetailActivity::class.java).apply {
            putExtra("bvid", item.bvid)
            putExtra("aid", item.aid)
            putExtra("cid", item.cid)
            putExtra("cover", item.cover)
        })
    }

    private fun homeRow(labelText: String, onClick: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(4), 0, dp(8), 0)
            addView(TextView(this@SearchActivity).apply {
                text = "◷"
                textSize = 15f
                setTextColor(secondaryText())
            }, LinearLayout.LayoutParams(dp(26), dp(42)))
            addView(TextView(this@SearchActivity).apply {
                text = labelText
                textSize = 14f
                setTextColor(primaryText())
                gravity = Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(0, dp(42), 1f))
            addView(TextView(this@SearchActivity).apply {
                text = "›"
                textSize = 20f
                setTextColor(secondaryText())
            })
            setOnClickListener { onClick() }
        }

    private fun sectionLabel(text: String) = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(primaryText())
        setPadding(dp(2), dp(15), 0, dp(8))
    }

    private fun loadHistory() {
        val raw = getSharedPreferences("native_search", MODE_PRIVATE).getString("history", null) ?: return
        runCatching {
            val json = JSONArray(raw)
            for (i in 0 until json.length()) {
                val item = json.optString(i)
                if (item.isNotBlank() && item !in history) history.add(item)
            }
        }
    }

    private fun addHistory(value: String) {
        history.remove(value)
        history.add(0, value)
        while (history.size > 20) history.removeAt(history.lastIndex)
        saveHistory()
    }

    private fun saveHistory() {
        val json = JSONArray()
        history.forEach { json.put(it) }
        getSharedPreferences("native_search", MODE_PRIVATE).edit()
            .putString("history", json.toString()).apply()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun resolveColor(attr: Int, fallback: Int): Int {
        val value = android.util.TypedValue()
        return if (theme.resolveAttribute(attr, value, true)) value.data else fallback
    }
    private fun bgColor() = resolveColor(android.R.attr.colorBackground, Color.WHITE)
    private fun surfaceColor() = if (isNight()) 0xff424242.toInt() else 0xfff1f2f3.toInt()
    private fun selectedSurface() = if (isNight()) 0xff16445a.toInt() else 0xffdff4fc.toInt()
    private fun primaryText() = resolveColor(android.R.attr.textColorPrimary, Color.DKGRAY)
    private fun secondaryText() = resolveColor(android.R.attr.textColorSecondary, Color.GRAY)
    private fun primaryColor() = 0xff00a1d6.toInt()
    private fun isNight() = (resources.configuration.uiMode and 0x30) == 0x20

    override fun onDestroy() {
        destroyed = true
        searchGeneration++
        suggestGeneration++
        suggestRunnable?.let(main::removeCallbacks)
        io.shutdownNow()
        http.close()
        super.onDestroy()
    }

    private class SearchAdapter(
        private val context: Context,
        private val onClick: (VideoItem) -> Unit,
    ) : RecyclerView.Adapter<SearchHolder>() {
        private val items = ArrayList<VideoItem>()
        private val imageLoader = NativeImageLoader.get(context)

        fun submit(next: List<VideoItem>) {
            items.clear()
            items.addAll(next)
            notifyDataSetChanged()
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SearchHolder {
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                isClickable = true
                isFocusable = true
                val out = android.util.TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)) {
                    foreground = context.getDrawable(out.resourceId)
                }
            }
            val cover = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xff454545.toInt())
            }
            root.addView(cover, LinearLayout.LayoutParams(dp(116), dp(74)))
            val textColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, 0, 0)
            }
            val title = TextView(context).apply {
                textSize = 13f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(resolveTextColor(context, android.R.attr.textColorPrimary, Color.DKGRAY))
                setTypeface(typeface, Typeface.BOLD)
            }
            val meta = TextView(context).apply {
                textSize = 11f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(resolveTextColor(context, android.R.attr.textColorSecondary, Color.GRAY))
                setPadding(0, dp(5), 0, 0)
            }
            textColumn.addView(title)
            textColumn.addView(meta)
            root.addView(textColumn, LinearLayout.LayoutParams(0, -2, 1f))
            return SearchHolder(root, cover, title, meta)
        }

        override fun onBindViewHolder(holder: SearchHolder, position: Int) {
            val item = items[position]
            holder.title.text = item.title
            val play = if (item.viewCount > 0) formatCount(item.viewCount) + "播放" else ""
            val duration = if (item.durationSeconds > 0) formatDuration(item.durationSeconds) else ""
            holder.meta.text = listOf(item.ownerName, play, duration)
                .filter(String::isNotBlank).joinToString(" · ")
            imageLoader.load(item.cover, holder.cover, dp(116))
            holder.itemView.setOnClickListener { onClick(item) }
        }

        private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
        private fun formatDuration(value: Int) = "%d:%02d".format(value / 60, value % 60)
        private fun formatCount(value: Long): String = when {
            value >= 100_000_000 -> "${value / 100_000_000}亿"
            value >= 10_000 -> "${value / 10_000}万"
            else -> value.toString()
        }

        companion object {
            private fun resolveTextColor(context: Context, attr: Int, fallback: Int): Int {
                val value = android.util.TypedValue()
                return if (context.theme.resolveAttribute(attr, value, true)) value.data else fallback
            }
        }
    }

    private class SearchHolder(
        itemView: View,
        val cover: ImageView,
        val title: TextView,
        val meta: TextView,
    ) : RecyclerView.ViewHolder(itemView)
}
