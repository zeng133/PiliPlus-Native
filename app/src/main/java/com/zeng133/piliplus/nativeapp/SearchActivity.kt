package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.app.AlertDialog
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
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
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
import com.zeng133.piliplus.nativeapp.nativeui.NativeImageLoader
import com.zeng133.piliplus.nativeapp.nativeui.PiliPlusIconFont
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import org.json.JSONArray
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Native search home and categorized search results based on PiliPlus SearchPage. */
class SearchActivity : Activity() {
    private data class Category(val label: String, val type: String)
    private data class SortOption(val label: String, val order: String)
    private data class Choice(val label: String, val value: Int?)

    private val categories = listOf(
        Category("综合", "all"),
        Category("视频", "video"),
        Category("番剧", "media_bangumi"),
        Category("影视", "media_ft"),
        Category("直播", "live_room"),
        Category("用户", "bili_user"),
        Category("专栏", "article"),
    )
    private val sortOptions = listOf(
        SortOption("综合", ""),
        SortOption("最多播放", "click"),
        SortOption("最新发布", "pubdate"),
        SortOption("弹幕最多", "dm"),
        SortOption("收藏最多", "stow"),
    )
    private val durationOptions = listOf(
        Choice("全部时长", null),
        Choice("0–10 分钟", 1),
        Choice("10–30 分钟", 2),
        Choice("30–60 分钟", 3),
        Choice("60 分钟以上", 4),
    )
    private val zoneOptions = listOf(
        Choice("全部分区", null),
        Choice("动画", 1), Choice("番剧", 13), Choice("国创", 167),
        Choice("音乐", 3), Choice("舞蹈", 129), Choice("游戏", 4),
        Choice("知识", 36), Choice("科技", 188), Choice("运动", 234),
        Choice("汽车", 223), Choice("生活", 160), Choice("美食", 221),
        Choice("动物", 217), Choice("鬼畜", 119), Choice("时尚", 115),
        Choice("资讯", 202), Choice("娱乐", 5), Choice("影视", 181),
        Choice("纪录片", 177), Choice("电影", 23), Choice("电视剧", 11),
    )

    private val io = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var sessions: AccountSessionStore
    private lateinit var http: BiliHttpClient
    private lateinit var repository: SearchRepository

    private lateinit var keywordInput: EditText
    private lateinit var clearButton: TextView
    private lateinit var homeScroll: ScrollView
    private lateinit var homeContent: LinearLayout
    private lateinit var resultArea: LinearLayout
    private lateinit var categoryRow: LinearLayout
    private lateinit var filterRow: LinearLayout
    private lateinit var resultStatus: TextView
    private lateinit var refresh: SwipeRefreshLayout
    private lateinit var recycler: RecyclerView
    private lateinit var adapter: SearchAdapter

    private val history = ArrayList<String>()
    private val suggestions = ArrayList<SearchRepository.Suggestion>()
    private val trending = ArrayList<SearchRepository.Keyword>()
    private val discover = ArrayList<SearchRepository.Keyword>()
    private val results = ArrayList<SearchRepository.SearchHit>()

    private var currentKeyword = ""
    private var currentCategory = "all"
    private var currentOrder = ""
    private var currentDuration: Int? = null
    private var currentTid: Int? = null
    private var page = 0
    private var totalResults = 0
    private var loading = false
    private var hasMore = true
    private var showingResults = false
    private var recordHistory = true
    private var searchGeneration = 0
    private var suggestGeneration = 0
    private var homeDataGeneration = 0
    private var destroyed = false
    private var closing = false
    private var suggestRunnable: Runnable? = null
    private var defaultKeyword = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        sessions = AccountSessionStore(this)
        http = BiliHttpClient(sessions)
        repository = SearchRepository(http)
        recordHistory = getSharedPreferences("native_search", MODE_PRIVATE)
            .getBoolean("record_history", true)
        loadHistory()
        buildPage()
        val initialKeyword = intent.getStringExtra("keyword").orEmpty().trim()
        if (initialKeyword.isNotBlank()) {
            keywordInput.setText(initialKeyword)
            submitSearch(initialKeyword)
        } else {
            showHome()
        }
        loadHomeData()
        loadDefaultKeyword()
    }

    private fun buildPage() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor())
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(4), 0, dp(8), 0)
            setBackgroundColor(bgColor())
        }
        val back = NativeBackButton(this) { closeSearchPage() }
        toolbar.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        keywordInput = EditText(this).apply {
            setSingleLine(true)
            textSize = 16f
            hint = "搜索"
            setTextColor(primaryText())
            setHintTextColor(secondaryText())
            includeFontPadding = false
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(dp(12), 0, dp(8), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(surfaceColor())
            }
        }
        toolbar.addView(keywordInput, LinearLayout.LayoutParams(0, dp(48), 1f))
        clearButton = TextView(this).apply {
            text = PiliPlusIconFont.glyph(0xf00d)
            typeface = PiliPlusIconFont.awesome(this@SearchActivity)
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(secondaryText())
            foreground = selectableItemBackgroundBorderless()
            visibility = View.GONE
            contentDescription = "清空"
            setOnClickListener {
                if (keywordInput.text.isNullOrEmpty()) closeSearchPage()
                else {
                    keywordInput.text?.clear()
                    keywordInput.requestFocus()
                }
            }
        }
        toolbar.addView(clearButton, LinearLayout.LayoutParams(dp(34), dp(42)))
        val searchButton = TextView(this).apply {
            text = PiliPlusIconFont.glyph(0xf002)
            typeface = PiliPlusIconFont.awesome(this@SearchActivity)
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(primaryColor())
            foreground = selectableItemBackgroundBorderless()
            contentDescription = "搜索"
            setOnClickListener { submitSearch(keywordInput.text?.toString().orEmpty()) }
        }
        toolbar.addView(searchButton, LinearLayout.LayoutParams(dp(44), dp(48)))
        root.addView(toolbar)
        root.addView(View(this).apply {
            setBackgroundColor(if (isNight()) 0x22444444 else 0x16000000)
        }, LinearLayout.LayoutParams(-1, dp(1)))

        homeScroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        homeContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }
        homeScroll.addView(homeContent)
        root.addView(homeScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        resultArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        categoryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val categoryScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(categoryRow)
        }
        resultArea.addView(categoryScroll, LinearLayout.LayoutParams(-1, dp(44)))
        filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val filterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(filterRow)
        }
        resultArea.addView(filterScroll, LinearLayout.LayoutParams(-1, dp(40)))
        resultStatus = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(secondaryText())
            setPadding(dp(14), 0, dp(14), dp(4))
        }
        resultArea.addView(resultStatus)
        refresh = SwipeRefreshLayout(this).apply { setColorSchemeColors(primaryColor()) }
        recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@SearchActivity)
            setHasFixedSize(true)
            itemAnimator = null
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(16))
        }
        adapter = SearchAdapter(this) { item -> openSearchHit(item) }
        recycler.adapter = adapter
        refresh.setOnRefreshListener { loadPage(refreshPage = true) }
        refresh.addView(recycler, ViewGroup.LayoutParams(-1, -1))
        resultArea.addView(refresh, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(resultArea, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        keywordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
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

    private fun loadHomeData() {
        val generation = ++homeDataGeneration
        val accountId = sessions.activeAccountId()
        io.execute {
            val hot = runCatching { repository.loadTrending(10, accountId) }
            val rcmd = runCatching { repository.loadDiscover(accountId) }
            main.post {
                if (destroyed || generation != homeDataGeneration) return@post
                hot.onSuccess { trending.clear(); trending.addAll(it) }
                rcmd.onSuccess { discover.clear(); discover.addAll(it) }
                if (!showingResults) renderHome()
            }
        }
    }

    private fun loadDefaultKeyword() {
        val accountId = sessions.activeAccountId()
        io.execute {
            val result = runCatching { repository.loadDefaultKeyword(accountId) }
            main.post {
                if (destroyed) return@post
                result.onSuccess { value ->
                    defaultKeyword = value
                    if (keywordInput.text.isNullOrEmpty() && value.isNotBlank()) {
                        keywordInput.hint = value
                    }
                }
            }
        }
    }

    private fun showHome() {
        showingResults = false
        homeScroll.visibility = View.VISIBLE
        resultArea.visibility = View.GONE
        renderHome()
        keywordInput.requestFocus()
        keywordInput.post {
            if (destroyed || closing || !keywordInput.hasFocus()) return@post
            val inputManager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            inputManager.showSoftInput(keywordInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun renderHome() {
        if (!::homeContent.isInitialized) return
        homeContent.removeAllViews()
        val query = keywordInput.text?.toString().orEmpty()

        if (query.isNotBlank() && suggestions.isNotEmpty()) {
            addSectionHeader(homeContent, "搜索建议")
            suggestions.forEach { suggestion ->
                homeContent.addView(homeRow(suggestion.display.ifBlank { suggestion.term }, "⌕") {
                    keywordInput.setText(suggestion.term)
                    keywordInput.setSelection(keywordInput.text?.length ?: 0)
                    submitSearch(suggestion.term)
                })
            }
        }

        // Match original lib/pages/search/view.dart portrait sliver order:
        // trending keywords, then search history, then recommended discoveries.
        if (query.isBlank()) {
            keywordSection("大家都在搜", trending, true)
        }
        renderHistorySection()
        if (query.isBlank()) keywordSection("搜索发现", discover, false)

        if (homeContent.childCount == 0) {
            homeContent.addView(TextView(this).apply {
                text = "搜索视频标题、UP 主名称，或输入 BV 号。"
                textSize = 13f
                setTextColor(secondaryText())
                setPadding(dp(4), dp(18), dp(4), 0)
            })
        }
    }

    private fun keywordSection(
        title: String,
        words: List<SearchRepository.Keyword>,
        isTrending: Boolean,
    ) {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        addSectionHeader(header, title)
        val spacer = View(this)
        header.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
        val refreshText = TextView(this).apply {
            text = "↻ 刷新"
            textSize = 12f
            setTextColor(secondaryText())
            setPadding(dp(8), dp(8), dp(4), dp(8))
            foreground = selectableItemBackgroundBorderless()
            setOnClickListener {
                if (isTrending) refreshTrending() else refreshDiscover()
            }
        }
        header.addView(refreshText)
        homeContent.addView(header)

        if (words.isEmpty()) {
            homeContent.addView(TextView(this).apply {
                text = if (isTrending) "热搜加载中…" else "搜索发现加载中…"
                textSize = 12f
                setTextColor(secondaryText())
                setPadding(dp(4), dp(5), 0, dp(8))
            })
            return
        }
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(8))
        }
        words.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            pair.forEach { word ->
                val item = TextView(this).apply {
                    text = word.display
                    textSize = 14f
                    gravity = Gravity.CENTER_VERTICAL
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(primaryText())
                    setPadding(dp(7), dp(5), dp(5), dp(5))
                    foreground = selectableItemBackground()
                    setOnClickListener { searchFromChip(word.keyword) }
                }
                row.addView(item, LinearLayout.LayoutParams(0, dp(32), 1f))
            }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, dp(32), 1f))
            grid.addView(row, LinearLayout.LayoutParams(-1, dp(32)))
        }
        homeContent.addView(grid)
    }

    private fun refreshTrending() {
        val accountId = sessions.activeAccountId()
        io.execute {
            val result = runCatching { repository.loadTrending(10, accountId) }
            main.post {
                if (destroyed || showingResults) return@post
                result.onSuccess { trending.clear(); trending.addAll(it) }
                    .onFailure { Toast.makeText(this, "热搜刷新失败：${it.message}", Toast.LENGTH_SHORT).show() }
                renderHome()
            }
        }
    }

    private fun refreshDiscover() {
        val accountId = sessions.activeAccountId()
        io.execute {
            val result = runCatching { repository.loadDiscover(accountId) }
            main.post {
                if (destroyed || showingResults) return@post
                result.onSuccess { discover.clear(); discover.addAll(it) }
                    .onFailure { Toast.makeText(this, "搜索发现刷新失败：${it.message}", Toast.LENGTH_SHORT).show() }
                renderHome()
            }
        }
    }

    private fun renderHistorySection() {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        addSectionHeader(header, "搜索历史")
        val toggle = TextView(this).apply {
            text = if (recordHistory) "◉ 记录" else "○ 无痕"
            textSize = 11f
            setTextColor(secondaryText())
            setPadding(dp(7), dp(7), dp(4), dp(7))
            foreground = selectableItemBackgroundBorderless()
            setOnClickListener {
                recordHistory = !recordHistory
                getSharedPreferences("native_search", MODE_PRIVATE).edit()
                    .putBoolean("record_history", recordHistory).apply()
                renderHome()
            }
        }
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(toggle)
        val clear = TextView(this).apply {
            text = "清空"
            textSize = 12f
            setTextColor(secondaryText())
            setPadding(dp(8), dp(7), dp(4), dp(7))
            foreground = selectableItemBackgroundBorderless()
            setOnClickListener {
                AlertDialog.Builder(this@SearchActivity)
                    .setTitle("清空搜索历史")
                    .setMessage("确定清空全部搜索历史吗？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("清空") { _, _ ->
                        history.clear()
                        saveHistory()
                        renderHome()
                    }
                    .show()
            }
        }
        header.addView(clear)
        homeContent.addView(header)

        if (history.isEmpty()) {
            homeContent.addView(TextView(this).apply {
                text = "暂无搜索历史"
                textSize = 12f
                setTextColor(secondaryText())
                setPadding(dp(4), dp(5), 0, dp(10))
            })
        } else {
            val rows = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(3), 0, dp(10))
            }
            var currentRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            var currentWidth = 0
            val maxWidth = resources.displayMetrics.widthPixels - dp(32)
            history.forEach { word ->
                val chip = keywordChip(word) { searchFromChip(word) }
                chip.setOnLongClickListener {
                    history.remove(word)
                    saveHistory()
                    renderHome()
                    true
                }
                chip.measure(
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(dp(34), View.MeasureSpec.EXACTLY),
                )
                val desiredWidth = chip.measuredWidth + dp(7)
                if (currentWidth > 0 && currentWidth + desiredWidth > maxWidth) {
                    rows.addView(currentRow, LinearLayout.LayoutParams(-1, dp(34)).apply {
                        bottomMargin = dp(7)
                    })
                    currentRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    currentWidth = 0
                }
                currentRow.addView(chip, LinearLayout.LayoutParams(-2, dp(34)).apply {
                    rightMargin = dp(7)
                })
                currentWidth += desiredWidth
            }
            if (currentRow.childCount > 0) rows.addView(currentRow, LinearLayout.LayoutParams(-1, dp(34)))
            homeContent.addView(rows)
        }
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
        main.postDelayed(task, 250)
    }

    private fun searchFromChip(keyword: String) {
        keywordInput.setText(keyword)
        keywordInput.setSelection(keywordInput.text?.length ?: 0)
        submitSearch(keyword)
    }

    private fun submitSearch(raw: String) {
        val text = raw.trim().ifBlank { defaultKeyword.trim() }
        if (text.isEmpty()) {
            Toast.makeText(this, "请输入搜索关键词", Toast.LENGTH_SHORT).show()
            return
        }
        currentKeyword = text
        searchGeneration++
        loading = false
        suggestGeneration++
        suggestRunnable?.let(main::removeCallbacks)
        if (recordHistory) addHistory(text)
        showingResults = true
        homeScroll.visibility = View.GONE
        resultArea.visibility = View.VISIBLE
        suggestions.clear()
        hideKeyboard()
        currentCategory = "all"
        currentOrder = ""
        currentDuration = null
        currentTid = null
        page = 0
        renderCategories()
        renderFilters()
        loadPage(refreshPage = true)
    }

    private fun renderCategories() {
        categoryRow.removeAllViews()
        categories.forEach { category ->
            val selected = currentCategory == category.type
            val chip = TextView(this).apply {
                text = category.label
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(13), dp(6), dp(13), dp(6))
                setTextColor(if (selected) primaryColor() else secondaryText())
                background = GradientDrawable().apply {
                    cornerRadius = dp(18).toFloat()
                    setColor(if (selected) selectedSurface() else Color.TRANSPARENT)
                }
                setOnClickListener {
                    if (currentCategory == category.type) return@setOnClickListener
                    currentCategory = category.type
                    page = 0
                    renderCategories()
                    renderFilters()
                    loadPage(refreshPage = true)
                }
            }
            categoryRow.addView(chip, LinearLayout.LayoutParams(-2, dp(36)).apply {
                leftMargin = dp(4)
                rightMargin = dp(3)
            })
        }
    }

    private fun renderFilters() {
        filterRow.removeAllViews()
        if (currentCategory != "video") {
            filterRow.visibility = View.GONE
            return
        }
        filterRow.visibility = View.VISIBLE
        sortOptions.forEach { option ->
            val selected = option.order == currentOrder
            filterRow.addView(filterChip(option.label, selected) {
                if (currentOrder == option.order) return@filterChip
                currentOrder = option.order
                page = 0
                renderFilters()
                loadPage(refreshPage = true)
            })
        }
        val durationLabel = durationOptions.firstOrNull { it.value == currentDuration }?.label ?: "全部时长"
        filterRow.addView(filterChip(durationLabel, currentDuration != null) {
            showChoiceDialog("视频时长", durationOptions, currentDuration) {
                currentDuration = it
                page = 0
                renderFilters()
                loadPage(refreshPage = true)
            }
        })
        val zoneLabel = zoneOptions.firstOrNull { it.value == currentTid }?.label ?: "全部分区"
        filterRow.addView(filterChip(zoneLabel, currentTid != null) {
            showChoiceDialog("视频分区", zoneOptions, currentTid) {
                currentTid = it
                page = 0
                renderFilters()
                loadPage(refreshPage = true)
            }
        })
    }

    private fun showChoiceDialog(
        title: String,
        choices: List<Choice>,
        selected: Int?,
        onSelected: (Int?) -> Unit,
    ) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(choices.map { it.label }.toTypedArray(),
                choices.indexOfFirst { it.value == selected }.coerceAtLeast(0)) { dialog, which ->
                onSelected(choices[which].value)
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun loadPage(refreshPage: Boolean) {
        if (currentKeyword.isBlank() || (loading && !refreshPage)) return
        if (refreshPage) {
            searchGeneration++
            loading = false
        }
        loading = true
        val generation = searchGeneration
        val requestedPage = if (refreshPage) 1 else page + 1
        val keyword = currentKeyword
        val type = currentCategory
        val order = currentOrder
        val duration = currentDuration
        val tid = currentTid
        val accountId = sessions.activeAccountId()
        if (refreshPage) {
            results.clear()
            adapter.submit(emptyList())
            totalResults = 0
            hasMore = true
            resultStatus.text = "正在搜索…"
            refresh.isRefreshing = true
        } else resultStatus.text = "正在加载更多…"

        io.execute {
            val response = runCatching {
                repository.searchCategory(keyword, type, requestedPage, order, duration, tid, accountId)
            }
            main.post {
                if (destroyed || closing || generation != searchGeneration ||
                    keyword != currentKeyword || type != currentCategory) return@post
                loading = false
                refresh.isRefreshing = false
                response.onSuccess { result ->
                    if (refreshPage) results.clear()
                    results.addAll(result.items)
                    totalResults = result.total
                    page = requestedPage
                    hasMore = result.items.size >= 20 && results.size < totalResults.coerceAtLeast(results.size)
                    adapter.submit(results.toList())
                    resultStatus.text = when {
                        results.isEmpty() -> "没有找到相关内容"
                        totalResults > 0 -> "共找到 ${totalResults} 条结果 · 第 ${page} 页"
                        else -> "已加载第 ${page} 页"
                    }
                }.onFailure { error ->
                    resultStatus.text = "搜索失败：${error.message ?: "网络异常"}"
                    if (results.isNotEmpty()) Toast.makeText(this, "加载失败，请稍后重试", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun openSearchHit(item: SearchRepository.SearchHit) {
        if (item.type == "video" && item.bvid.isNotBlank()) {
            startActivity(Intent(this, VideoDetailActivity::class.java).apply {
                putExtra("bvid", item.bvid)
                putExtra("aid", item.aid)
                putExtra("cid", item.cid)
                putExtra("cover", item.cover)
            })
        } else {
            val message = when (item.type) {
                "bili_user" -> "用户详情页尚未迁移：${item.title}"
                "live_room" -> "直播间页面尚未迁移：${item.title}"
                "media_bangumi", "media_ft" -> "番剧/影视详情页尚未迁移：${item.title}"
                "article" -> "专栏详情页尚未迁移：${item.title}"
                else -> "该条目暂不支持打开"
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun closeSearchPage() {
        if (closing || isFinishing) return
        closing = true
        searchGeneration++
        suggestGeneration++
        homeDataGeneration++
        suggestRunnable?.let(main::removeCallbacks)
        suggestions.clear()
        keywordInput.clearFocus()
        hideKeyboard()
        setResult(RESULT_CANCELED)
        finish()
    }

    private fun hideKeyboard() {
        if (!::keywordInput.isInitialized) return
        val inputManager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        inputManager.hideSoftInputFromWindow(keywordInput.windowToken, 0)
    }

    override fun onBackPressed() {
        closeSearchPage()
    }

    private fun homeRow(labelText: String, icon: String = "◷", onClick: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            foreground = selectableItemBackground()
            setPadding(dp(4), 0, dp(8), 0)
            addView(TextView(this@SearchActivity).apply {
                text = icon
                textSize = 15f
                setTextColor(secondaryText())
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(28), dp(42)))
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

    private fun keywordChip(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(primaryText())
            setPadding(dp(11), 0, dp(11), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(17).toFloat()
                setColor(surfaceColor())
            }
            foreground = selectableItemBackground()
            setOnClickListener { onClick() }
        }

    private fun filterChip(label: String, selected: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            setTextColor(if (selected) primaryColor() else secondaryText())
            foreground = selectableItemBackground()
            setOnClickListener { onClick() }
        }

    private fun selectableItemBackground(): android.graphics.drawable.Drawable? {
        val value = android.util.TypedValue()
        if (!theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)) return null
        return getDrawable(value.resourceId)
    }

    private fun selectableItemBackgroundBorderless(): android.graphics.drawable.Drawable? {
        val value = android.util.TypedValue()
        if (!theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, value, true)) return null
        return getDrawable(value.resourceId)
    }

    private fun addSectionHeader(parent: LinearLayout, title: String) {
        parent.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryText())
            setPadding(dp(2), dp(13), 0, dp(7))
        })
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
    /**
     * Resolve theme colors through TypedArray so ColorStateList resources are
     * read correctly. Reading TypedValue.data directly can yield a resource
     * reference/default zero, which made all search chip labels invisible.
     */
    private fun resolveColor(attr: Int, fallback: Int): Int {
        val values = obtainStyledAttributes(intArrayOf(attr))
        return try {
            values.getColorStateList(0)?.defaultColor ?: values.getColor(0, fallback)
        } catch (_: Exception) {
            fallback
        } finally {
            values.recycle()
        }
    }
    private fun bgColor() = if (isNight()) 0xff303030.toInt() else 0xffffffff.toInt()
    private fun surfaceColor() = if (isNight()) 0xff424242.toInt() else 0xfff1f2f3.toInt()
    private fun selectedSurface() = if (isNight()) 0xff16445a.toInt() else 0xffdff4fc.toInt()
    private fun primaryText() = if (isNight()) 0xfff5f5f5.toInt() else 0xff212121.toInt()
    private fun secondaryText() = if (isNight()) 0xffbdbdbd.toInt() else 0xff666666.toInt()
    private fun primaryColor() = 0xff00a1d6.toInt()
    private fun isNight() = (resources.configuration.uiMode and 0x30) == 0x20

    override fun onDestroy() {
        destroyed = true
        closing = true
        searchGeneration++
        suggestGeneration++
        homeDataGeneration++
        suggestRunnable?.let(main::removeCallbacks)
        io.shutdown()
        val client = http
        Thread({
            try {
                if (!io.awaitTermination(4, TimeUnit.SECONDS)) {
                    io.shutdownNow()
                    io.awaitTermination(1, TimeUnit.SECONDS)
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                io.shutdownNow()
            } finally {
                client.close()
            }
        }, "SearchActivity-cleanup").apply {
            isDaemon = true
            start()
        }
        super.onDestroy()
    }

    private class SearchAdapter(
        private val context: Context,
        private val onClick: (SearchRepository.SearchHit) -> Unit,
    ) : RecyclerView.Adapter<SearchHolder>() {
        private val items = ArrayList<SearchRepository.SearchHit>()
        private val imageLoader = NativeImageLoader.get(context)

        fun submit(next: List<SearchRepository.SearchHit>) {
            items.clear()
            items.addAll(next)
            notifyDataSetChanged()
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SearchHolder {
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(dp(8), dp(5), dp(8), dp(5))
                isClickable = true
                isFocusable = true
                val out = android.util.TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)) {
                    foreground = context.getDrawable(out.resourceId)
                }
            }
            val cover = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(0xff454545.toInt())
                }
                clipToOutline = true
            }
            root.addView(cover, LinearLayout.LayoutParams(dp(160), dp(100)))
            val textColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.TOP
                setPadding(dp(10), 0, 0, 0)
            }
            val title = TextView(context).apply {
                textSize = 14f
                includeFontPadding = false
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(resolveTextColor(context, android.R.attr.textColorPrimary, Color.DKGRAY))
            }
            val meta = TextView(context).apply {
                textSize = 12f
                maxLines = 3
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
            holder.meta.text = item.subtitle
            holder.cover.visibility = if (item.cover.isBlank()) View.GONE else View.VISIBLE
            val imageWidth = if (item.type == "bili_user") dp(72) else dp(160)
            val imageHeight = if (item.type == "bili_user") dp(72) else dp(100)
            holder.cover.layoutParams = (holder.cover.layoutParams as LinearLayout.LayoutParams).apply {
                width = imageWidth
                height = imageHeight
            }
            if (item.cover.isNotBlank()) imageLoader.load(item.cover, holder.cover, imageWidth)
            holder.itemView.setOnClickListener { onClick(item) }
        }

        private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
        companion object {
            private fun resolveTextColor(context: Context, attr: Int, fallback: Int): Int {
                val values = context.obtainStyledAttributes(intArrayOf(attr))
                return try {
                    values.getColorStateList(0)?.defaultColor ?: values.getColor(0, fallback)
                } catch (_: Exception) {
                    fallback
                } finally {
                    values.recycle()
                }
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
