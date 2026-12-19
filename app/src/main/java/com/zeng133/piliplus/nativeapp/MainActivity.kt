package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.content.Intent
import android.app.AlertDialog
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.zeng133.piliplus.nativeapp.account.AccountRepository
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.account.AccountSummary
import com.zeng133.piliplus.nativeapp.account.LoginActivity
import com.zeng133.piliplus.nativeapp.data.RecommendationRepository
import com.zeng133.piliplus.nativeapp.data.HotRepository
import com.zeng133.piliplus.nativeapp.data.FavoriteRepository
import com.zeng133.piliplus.nativeapp.model.FavoriteFolder
import com.zeng133.piliplus.nativeapp.nativeui.FavoriteFoldersView
import com.zeng133.piliplus.nativeapp.nativeui.MinePageView
import com.zeng133.piliplus.nativeapp.nativeui.PiliPlusIconFont
import com.zeng133.piliplus.nativeapp.model.VideoItem
import com.zeng133.piliplus.nativeapp.nativeui.RecommendationFeedView
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private data class Tab(
        val title: String,
        val subtitle: String,
        val normalGlyph: Int,
        val selectedGlyph: Int,
        val customFont: Boolean = false,
    )

    // Original PiliPlus navigation: 首页、动态、我的. Favorites belong inside My.
    private val tabs = listOf(
        Tab("首页", "推荐视频", 0xf015, 0xf015),
        Tab(
            "动态", "动态功能正在迁移",
            PiliPlusIconFont.MOTION_PHOTOS_ON_OUTLINED,
            PiliPlusIconFont.MOTION_PHOTOS_ON,
            customFont = true,
        ),
        Tab("我的", "账户与个人中心", 0xf2bd, 0xf007)
    )

    private lateinit var toolbarTitle: TextView
    private lateinit var toolbarSearch: TextView
    private lateinit var toolbarAvatar: android.widget.ImageView
    private lateinit var bottomNavigation: LinearLayout
    private lateinit var contentContainer: FrameLayout
    private lateinit var sessions: AccountSessionStore
    private lateinit var homeSettings: HomeSettingsStore
    private lateinit var http: BiliHttpClient
    private lateinit var accountRepository: AccountRepository
    private lateinit var recommendationRepository: RecommendationRepository
    private lateinit var hotRepository: HotRepository
    private lateinit var favoriteRepository: FavoriteRepository
    private val io = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var feedView: RecommendationFeedView? = null
    private var hotFeedView: RecommendationFeedView? = null
    private var homeRoot: LinearLayout? = null
    private var homeFeedContainer: FrameLayout? = null
    private var homeTabs: List<TextView> = emptyList()
    private var homeTabTargets: List<Int> = emptyList()
    private var homeSubTab = 0
    private var appliedHomeFilterSignature = ""
    private val hotVideos = ArrayList<VideoItem>()
    private var hotLoaded = false
    private var hotLoading = false
    private var hotHasMore = true
    private var hotNextPage = 1
    private var minePageView: MinePageView? = null
    private var mineSummary: AccountSummary? = null
    private var mineLoading = false
    private var mineLoadingAccountId: String? = null
    private var mineLoadedAccountId: String? = null
    private var mineRequestGeneration = 0
    private var showingFavoritesList = false
    private var favoriteFoldersView: FavoriteFoldersView? = null
    private val favoriteFolders = ArrayList<FavoriteFolder>()
    private var favoriteFoldersLoading = false
    private var favoriteLoadingAccountId: String? = null
    private var favoriteFoldersLoaded = false
    private var favoriteFoldersHasMore = true
    private var favoriteFoldersNextPage = 1
    private var favoriteAccountId: String? = null
    private var favoriteRequestGeneration = 0
    private var selectedTab = 0
    private var nextFreshIndex = 0
    private var recommendationRequestGeneration = 0
    private var isLoading = false
    private var hasLoaded = false
    private var lastLoadedAccountId: String? = null
    private val videos = ArrayList<VideoItem>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppDiagnostics.initialize(this)
        setContentView(R.layout.activity_main)

        toolbarTitle = findViewById(R.id.toolbar_title)
        toolbarSearch = findViewById(R.id.toolbar_search)
        toolbarAvatar = findViewById(R.id.toolbar_avatar)
        toolbarTitle.setOnClickListener {
            if (selectedTab == 0) startActivity(Intent(this, SearchActivity::class.java))
        }
        toolbarAvatar.setOnClickListener { selectTab(2) }
        bottomNavigation = findViewById(R.id.bottom_navigation)
        contentContainer = findViewById(R.id.content_container)

        sessions = AccountSessionStore(this)
        homeSettings = HomeSettingsStore(this)
        homeSubTab = homeSettings.defaultHomeTab.coerceIn(0, if (homeSettings.showHotTab) 1 else 0)
        http = BiliHttpClient(sessions)
        accountRepository = AccountRepository(sessions, http)
        recommendationRepository = RecommendationRepository(http, sessions)
        hotRepository = HotRepository(http)
        favoriteRepository = FavoriteRepository(http)

        selectedTab = savedInstanceState?.getInt("selected_tab") ?: 0
        renderTabs()
        selectTab(selectedTab)
    }

    override fun onResume() {
        super.onResume()
        if (!::contentContainer.isInitialized) return

        when (selectedTab) {
            0 -> {
                refreshHomeFilterState()
                if (!homeSettings.showHotTab && homeSubTab == 1) homeSubTab = 0
                if (homeRoot != null && homeTabs.size != (if (homeSettings.showHotTab) 2 else 1)) {
                    val oldRoot = homeRoot
                    oldRoot?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
                    homeFeedContainer?.removeAllViews()
                    homeRoot = null
                    homeFeedContainer = null
                    homeTabs = emptyList()
                }
                val home = getOrCreateHomeContent()
                if (home.parent !== contentContainer) {
                    (home.parent as? android.view.ViewGroup)?.removeView(home)
                    contentContainer.removeAllViews()
                    contentContainer.addView(home, FrameLayout.LayoutParams(-1, -1))
                }
                if (homeSubTab == 0 && !hasLoaded && !isLoading) loadRecommendations(refresh = true)
                if (homeSubTab == 1 && !hotLoaded && !hotLoading) loadHot(refresh = true)
            }
            2 -> {
                if (showingFavoritesList) {
                    val activeId = sessions.activeAccountId()
                    if (activeId.isNullOrBlank()) favoriteFoldersView?.showLoginRequired()
                    else if (!favoriteFoldersLoaded || favoriteAccountId != activeId) loadFavoriteFolders(refresh = true)
                } else {
                    val mine = getOrCreateMineView()
                    if (mine.parent !== contentContainer) {
                        (mine.parent as? android.view.ViewGroup)?.removeView(mine)
                        contentContainer.removeAllViews()
                        contentContainer.addView(mine, FrameLayout.LayoutParams(-1, -1))
                    }
                    refreshMineIfNeeded()
                }
            }
        }
    }

    private fun renderTabs() {
        bottomNavigation.removeAllViews()
        tabs.forEachIndexed { index, tab ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                foreground = selectableItemBackground()
                setOnClickListener { selectTab(index) }
            }
            val iconContainer = FrameLayout(this).apply {
                background = bottomTabPill(index == selectedTab)
            }
            val icon = TextView(this).apply {
                text = PiliPlusIconFont.glyph(
                    if (index == selectedTab) tab.selectedGlyph else tab.normalGlyph
                )
                typeface = if (tab.customFont) {
                    PiliPlusIconFont.custom(this@MainActivity)
                } else {
                    PiliPlusIconFont.awesome(this@MainActivity)
                }
                includeFontPadding = false
                textSize = 23f
                gravity = Gravity.CENTER
                setTextColor(getColorCompat(
                    if (index == selectedTab) R.color.primary else R.color.text_secondary
                ))
            }
            iconContainer.addView(icon, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
            item.addView(iconContainer, LinearLayout.LayoutParams(dp(56), dp(34)))
            val label = TextView(this).apply {
                text = tab.title
                gravity = Gravity.CENTER
                textSize = 12f
                setTextColor(getColorCompat(
                    if (index == selectedTab) R.color.text_primary else R.color.text_secondary
                ))
                typeface = if (index == selectedTab) {
                    android.graphics.Typeface.DEFAULT_BOLD
                } else {
                    android.graphics.Typeface.DEFAULT
                }
                setPadding(0, dp(3), 0, 0)
            }
            item.addView(label, LinearLayout.LayoutParams(-1, dp(22)))
            bottomNavigation.addView(item, LinearLayout.LayoutParams(0, -1, 1f))
        }
    }

    private fun bottomTabPill(selected: Boolean): android.graphics.drawable.Drawable? {
        if (!selected) return null
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(22).toFloat()
            setColor(0x334caf8a)
        }
    }

    private fun updateBottomNavigationSelection() {
        for (index in 0 until bottomNavigation.childCount) {
            val item = bottomNavigation.getChildAt(index) as? LinearLayout ?: continue
            val selected = index == selectedTab
            val iconContainer = item.getChildAt(0) as? FrameLayout ?: continue
            val icon = iconContainer.getChildAt(0) as? TextView ?: continue
            val label = item.getChildAt(1) as? TextView ?: continue
            val tab = tabs[index]
            iconContainer.background = bottomTabPill(selected)
            icon.text = PiliPlusIconFont.glyph(if (selected) tab.selectedGlyph else tab.normalGlyph)
            icon.typeface = if (tab.customFont) {
                PiliPlusIconFont.custom(this)
            } else {
                PiliPlusIconFont.awesome(this)
            }
            icon.setTextColor(getColorCompat(
                if (selected) R.color.primary else R.color.text_secondary
            ))
            label.setTextColor(getColorCompat(
                if (selected) R.color.text_primary else R.color.text_secondary
            ))
            label.typeface = if (selected) {
                android.graphics.Typeface.DEFAULT_BOLD
            } else {
                android.graphics.Typeface.DEFAULT
            }
        }
    }

    private fun selectableItemBackground(): android.graphics.drawable.Drawable? {
        val attributes = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        return try {
            attributes.getDrawable(0)
        } finally {
            attributes.recycle()
        }
    }

    private fun selectTab(index: Int) {
        selectedTab = index.coerceIn(tabs.indices)
        showingFavoritesList = false
        toolbarSearch.visibility = View.GONE
        toolbarAvatar.visibility = if (selectedTab == 0) View.VISIBLE else View.GONE
        toolbarTitle.isClickable = selectedTab == 0
        toolbarTitle.background = if (selectedTab == 0) getDrawable(R.drawable.bg_home_search) else null
        toolbarTitle.textSize = if (selectedTab == 0) 14f else 20f
        toolbarTitle.setTextColor(
            getColorCompat(if (selectedTab == 0) R.color.text_secondary else R.color.text_primary)
        )
        toolbarTitle.gravity = Gravity.CENTER_VERTICAL
        toolbarTitle.setPadding(if (selectedTab == 0) dp(14) else dp(18), 0, dp(12), 0)
        toolbarTitle.text = when (selectedTab) {
            0 -> "⌕  搜索视频"
            1 -> "动态"
            else -> "我的"
        }
        if (selectedTab == 0) {
            val face = mineSummary?.profile?.avatar.orEmpty()
            if (face.isNotBlank()) {
                com.zeng133.piliplus.nativeapp.nativeui.NativeImageLoader.get(this)
                    .load(face, toolbarAvatar, dp(38))
            } else {
                toolbarAvatar.setImageResource(android.R.drawable.ic_menu_myplaces)
            }
        }
        updateBottomNavigationSelection()

        contentContainer.removeAllViews()
        when (selectedTab) {
            0 -> {
                refreshHomeFilterState()
                homeSubTab = homeSettings.defaultHomeTab.coerceIn(0, if (homeSettings.showHotTab) 1 else 0)
                if (homeRoot != null && homeTabs.size != (if (homeSettings.showHotTab) 2 else 1)) {
                    homeRoot?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
                    homeFeedContainer?.removeAllViews()
                    homeRoot = null
                    homeFeedContainer = null
                    homeTabs = emptyList()
                }
                val home = getOrCreateHomeContent()
                (home.parent as? android.view.ViewGroup)?.removeView(home)
                contentContainer.addView(home, FrameLayout.LayoutParams(-1, -1))
                showHomeSubTab(homeSubTab)
            }
            1 -> {
                contentContainer.addView(TextView(this).apply {
                    text = "动态功能正在迁移"
                    gravity = Gravity.CENTER
                    textSize = 14f
                    setTextColor(getColorCompat(R.color.text_secondary))
                }, FrameLayout.LayoutParams(-1, -1))
            }
            2 -> renderAccountCenter()
        }
    }

    private fun refreshHomeFilterState() {
        val signature = homeSettings.filterSignature()
        if (signature == appliedHomeFilterSignature) return
        appliedHomeFilterSignature = signature
        recommendationRequestGeneration++
        isLoading = false
        hasLoaded = false
        lastLoadedAccountId = null
        nextFreshIndex = 0
        hotLoaded = false
        hotNextPage = 1
        hotHasMore = true
        videos.clear()
        hotVideos.clear()
        feedView?.submit(emptyList(), append = false)
        hotFeedView?.submit(emptyList(), append = false)
    }

    private fun filterHomeVideos(values: List<VideoItem>): List<VideoItem> {
        val minimumViews = homeSettings.minimumPlayCount.toLong()
        val minimumDuration = homeSettings.minimumDurationSeconds
        val minimumLikeRatio = homeSettings.minimumLikeRatioPercent
        val blocked = homeSettings.blockedTitleKeywords
            .split('\n', ',', '，', ';', '；')
            .map { it.trim().lowercase(java.util.Locale.ROOT) }
            .filter { it.isNotEmpty() }
        return values.filter { item ->
            if (minimumViews > 0L && item.viewCount < minimumViews) return@filter false
            if (minimumDuration > 0 && item.durationSeconds < minimumDuration) return@filter false
            if (minimumLikeRatio > 0) {
                val ratio = if (item.viewCount > 0L) item.likeCount * 100.0 / item.viewCount else 0.0
                if (ratio < minimumLikeRatio) return@filter false
            }
            val title = item.title.lowercase(java.util.Locale.ROOT)
            if (blocked.any { title.contains(it) }) return@filter false
            true
        }
    }

    private fun getOrCreateHomeContent(): LinearLayout {
        homeRoot?.let { return it }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
        }
        homeTabTargets = if (homeSettings.showHotTab) listOf(0, 1) else listOf(0)
        homeTabs = homeTabTargets.map { target ->
            val title = if (target == 0) "推荐" else "热门"
            TextView(this).apply {
                text = title
                gravity = Gravity.CENTER
                textSize = 14f
                isClickable = true
                isFocusable = true
                val attrs = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
                background = attrs.getDrawable(0)
                attrs.recycle()
                setOnClickListener { selectHomeSubTab(target) }
                tabRow.addView(this, LinearLayout.LayoutParams(dp(64), dp(42)))
            }
        }
        root.addView(tabRow, LinearLayout.LayoutParams(-1, dp(42)))
        homeFeedContainer = FrameLayout(this)
        root.addView(homeFeedContainer, LinearLayout.LayoutParams(-1, 0, 1f))
        homeRoot = root
        updateHomeTabStyles()
        return root
    }

    private fun selectHomeSubTab(index: Int) {
        refreshHomeFilterState()
        homeSubTab = index.coerceIn(0, if (homeSettings.showHotTab) 1 else 0)
        homeSettings.defaultHomeTab = homeSubTab
        updateHomeTabStyles()
        showHomeSubTab(homeSubTab)
    }

    private fun updateHomeTabStyles() {
        homeTabs.forEachIndexed { index, view ->
            val selected = index == homeSubTab
            view.setTextColor(getColorCompat(if (selected) R.color.primary else R.color.text_secondary))
            view.typeface = if (selected) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        }
    }

    private fun showHomeSubTab(index: Int) {
        val host = homeFeedContainer ?: return
        val selected = index.coerceIn(0, if (homeSettings.showHotTab) 1 else 0)
        homeSubTab = selected
        updateHomeTabStyles()
        host.removeAllViews()
        if (selected == 0) {
            val feed = getOrCreateFeed()
            (feed.parent as? android.view.ViewGroup)?.removeView(feed)
            host.addView(feed, FrameLayout.LayoutParams(-1, -1))
            val activeId = sessions.activeAccountId()
            if ((!hasLoaded || activeId != lastLoadedAccountId) && !isLoading) loadRecommendations(refresh = true)
        } else {
            val feed = getOrCreateHotFeed()
            (feed.parent as? android.view.ViewGroup)?.removeView(feed)
            host.addView(feed, FrameLayout.LayoutParams(-1, -1))
            if (!hotLoaded && !hotLoading) loadHot(refresh = true)
        }
    }

    private fun getOrCreateHotFeed(): RecommendationFeedView {
        hotFeedView?.let { return it }
        return RecommendationFeedView(
            context = this,
            onRefresh = { loadHot(refresh = true) },
            onLoadMore = { loadHot(refresh = false) },
            onVideoClick = { video ->
                startActivity(Intent(this, VideoDetailActivity::class.java).apply {
                    putExtra("bvid", video.bvid)
                    putExtra("aid", video.aid)
                    putExtra("cid", video.cid)
                    putExtra("cover", video.cover)
                })
            },
        ).also { hotFeedView = it }
    }

    private fun loadHot(refresh: Boolean) {
        if (hotLoading) {
            if (refresh) hotFeedView?.setRefreshing(false)
            return
        }
        if (!refresh && !hotHasMore) return
        hotLoading = true
        val page = if (refresh) 1 else hotNextPage
        val accountId = sessions.activeAccountId()
        hotFeedView?.setLoading(true)
        if (refresh) hotFeedView?.setRefreshing(true)
        io.execute {
            val result = runCatching { hotRepository.load(page, 20, accountId) }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                hotLoading = false
                hotFeedView?.setRefreshing(false)
                hotFeedView?.setLoading(false)
                result.onSuccess { values ->
                    if (refresh) hotVideos.clear()
                    hotVideos.addAll(filterHomeVideos(values))
                    hotNextPage = page + 1
                    hotHasMore = values.size >= 20
                    hotLoaded = true
                    hotFeedView?.submit(hotVideos.toList(), append = !refresh)
                }.onFailure {
                    hotFeedView?.showError("热门视频加载失败：" + (it.message ?: "网络异常"), hotVideos.isNotEmpty())
                }
            }
        }
    }

    private fun getOrCreateMineView(): MinePageView {
        minePageView?.let { return it }
        return MinePageView(
            context = this,
            onRefresh = { refreshMine() },
            onLogin = { startActivity(Intent(this, LoginActivity::class.java)) },
            onOpenUser = { uid ->
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://space.bilibili.com/" + uid)))
            },
            onSearch = { startActivity(Intent(this, SearchActivity::class.java)) },
            onReplyHistory = { Toast.makeText(this, "评论记录正在迁移", Toast.LENGTH_SHORT).show() },
            onIncognito = { Toast.makeText(this, "无痕模式正在迁移", Toast.LENGTH_SHORT).show() },
            onTheme = { Toast.makeText(this, "主题切换可在外观设置中配置", Toast.LENGTH_SHORT).show() },
            onSwitchAccount = { showAccountSwitcher() },
            onImportCookie = { showCookieImportDialog() },
            onSettings = { startActivity(Intent(this, SettingsActivity::class.java)) },
            onShowAllFavorites = { showAllFavorites() },
            onOpenFavorite = { folder -> openFavoriteFolder(folder) },
            onHistory = {
                val id = sessions.activeAccountId()
                if (id.isNullOrBlank() || !sessions.get(id).loggedIn) {
                    startActivity(Intent(this, LoginActivity::class.java))
                } else {
                    startActivity(Intent(this, HistoryActivity::class.java))
                }
            },
            onSubscriptions = { Toast.makeText(this, "我的订阅正在迁移", Toast.LENGTH_SHORT).show() },
            onWatchLater = { Toast.makeText(this, "稍后再看正在迁移", Toast.LENGTH_SHORT).show() },
        ).also { minePageView = it }
    }

    private fun openFavoriteFolder(folder: FavoriteFolder) {
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            Toast.makeText(this, "请先登录账号", Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(Intent(this, FavoriteFolderActivity::class.java).apply {
            putExtra(FavoriteFolderActivity.EXTRA_MEDIA_ID, folder.id)
            putExtra(FavoriteFolderActivity.EXTRA_ACCOUNT_ID, accountId)
            putExtra(FavoriteFolderActivity.EXTRA_TITLE, folder.title)
        })
    }

    private fun refreshMineIfNeeded() {
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            mineRequestGeneration++
            mineLoading = false
            mineLoadingAccountId = null
            mineSummary = null
            mineLoadedAccountId = null
            minePageView?.setProfile(null, loggedIn = false)
            favoriteRequestGeneration++
            favoriteFoldersLoading = false
            favoriteLoadingAccountId = null
            favoriteFolders.clear()
            favoriteFoldersLoaded = false
            favoriteAccountId = null
            minePageView?.showFavoritesLoginRequired()
            return
        }

        if (mineLoading && mineLoadingAccountId != accountId) {
            mineRequestGeneration++
            mineLoading = false
            mineLoadingAccountId = null
        }
        if (mineLoadedAccountId != null && mineLoadedAccountId != accountId) {
            mineSummary = null
            mineLoadedAccountId = null
            minePageView?.setProfile(null, loggedIn = true, loading = true)
        }

        if (favoriteFoldersLoading && favoriteLoadingAccountId != accountId) {
            favoriteRequestGeneration++
            favoriteFoldersLoading = false
            favoriteLoadingAccountId = null
        }
        if (favoriteAccountId != accountId && favoriteLoadingAccountId != accountId) {
            favoriteFolders.clear()
            favoriteFoldersLoaded = false
            favoriteFoldersNextPage = 1
            favoriteFoldersHasMore = true
            favoriteAccountId = null
            minePageView?.submitFavorites(emptyList())
        }

        if (mineLoadedAccountId != accountId || mineSummary == null) loadMineSummary(accountId)
        if (!favoriteFoldersLoaded || favoriteAccountId != accountId) loadFavoriteFolders(refresh = true)
    }

    private fun refreshMine() {
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            minePageView?.setRefreshing(false)
            minePageView?.setProfile(null, loggedIn = false)
            minePageView?.showFavoritesLoginRequired()
            return
        }
        loadMineSummary(accountId)
        loadFavoriteFolders(refresh = true)
    }

    private fun loadMineSummary(accountId: String) {
        if (mineLoading && mineLoadingAccountId == accountId) return
        mineRequestGeneration++
        mineLoading = true
        mineLoadingAccountId = accountId
        val generation = mineRequestGeneration
        minePageView?.setProfile(mineSummary, loggedIn = true, loading = true)
        io.execute {
            val result = runCatching { accountRepository.currentSummary(accountId) }
            mainHandler.post {
                if (generation != mineRequestGeneration) return@post
                mineLoading = false
                mineLoadingAccountId = null
                if (isFinishing || isDestroyed || sessions.activeAccountId() != accountId) return@post
                minePageView?.setRefreshing(false)
                result.onSuccess { summary ->
                    mineSummary = summary
                    mineLoadedAccountId = accountId
                    minePageView?.setProfile(summary, loggedIn = true)
                }.onFailure {
                    minePageView?.setProfile(mineSummary, loggedIn = true)
                    minePageView?.showError("账号信息加载失败：" + (it.message ?: "网络异常"))
                    AppDiagnostics.log("MINE", "profile load failed uid=" + accountId, it)
                }
            }
        }
    }

    private fun showAccountSwitcher() {
        val ids = sessions.accountIds()
        val active = sessions.activeAccountId()
        if (ids.isEmpty()) {
            startActivity(Intent(this, LoginActivity::class.java))
            return
        }
        AlertDialog.Builder(this)
            .setTitle("切换账号")
            .setSingleChoiceItems(
                ids.map { if (it == active) "UID " + it + "（当前）" else "UID " + it }.toTypedArray(),
                ids.indexOf(active).coerceAtLeast(0),
            ) { dialog, which ->
                accountRepository.switchAccount(ids[which])
                dialog.dismiss()
                resetFeedForAccountChange()
                renderAccountCenter()
                Toast.makeText(this, "已切换账号", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("添加账号") { _, _ -> startActivity(Intent(this, LoginActivity::class.java)) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showAllFavorites() {
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            startActivity(Intent(this, LoginActivity::class.java))
            return
        }
        showingFavoritesList = true
        toolbarTitle.text = "我的收藏"
        toolbarSearch.visibility = View.GONE
        toolbarAvatar.visibility = View.GONE
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(12), 0)
        }
        bar.addView(NativeBackButton(this) { renderAccountCenter() }, LinearLayout.LayoutParams(dp(48), dp(52)))
        bar.addView(TextView(this).apply {
            text = "收藏夹"
            textSize = 17f
            setTextColor(getColorCompat(R.color.text_primary))
        })
        root.addView(bar)
        val folders = getOrCreateFavoriteFoldersView()
        (folders.parent as? android.view.ViewGroup)?.removeView(folders)
        root.addView(folders, LinearLayout.LayoutParams(-1, 0, 1f))
        contentContainer.removeAllViews()
        contentContainer.addView(root, FrameLayout.LayoutParams(-1, -1))
        if (!favoriteFoldersLoaded || favoriteAccountId != accountId) loadFavoriteFolders(refresh = true)
    }

    private fun getOrCreateFeed(): RecommendationFeedView {
        feedView?.let { return it }
        return RecommendationFeedView(
            context = this,
            onRefresh = { loadRecommendations(refresh = true) },
            onLoadMore = { loadRecommendations(refresh = false) },
            onVideoClick = { video ->
                startActivity(Intent(this, VideoDetailActivity::class.java).apply {
                    putExtra("bvid", video.bvid)
                    putExtra("aid", video.aid)
                    putExtra("cid", video.cid)
                    putExtra("cover", video.cover)
                })
            }
        ).also { feedView = it }
    }

    private fun getOrCreateFavoriteFoldersView(): FavoriteFoldersView {
        favoriteFoldersView?.let { return it }
        return FavoriteFoldersView(
            context = this,
            onRefresh = { loadFavoriteFolders(refresh = true) },
            onLoadMore = { loadFavoriteFolders(refresh = false) },
            onFolderClick = { folder ->
                val accountId = sessions.activeAccountId()
                if (accountId.isNullOrBlank()) {
                    Toast.makeText(this, "请先登录账号", Toast.LENGTH_SHORT).show()
                } else {
                    startActivity(Intent(this, FavoriteFolderActivity::class.java).apply {
                        putExtra(FavoriteFolderActivity.EXTRA_MEDIA_ID, folder.id)
                        putExtra(FavoriteFolderActivity.EXTRA_ACCOUNT_ID, accountId)
                        putExtra(FavoriteFolderActivity.EXTRA_TITLE, folder.title)
                    })
                }
            },
            onLoginClick = {
                startActivity(Intent(this, LoginActivity::class.java))
            },
        ).also { favoriteFoldersView = it }
    }

    private fun loadFavoriteFolders(refresh: Boolean) {
        val accountId = sessions.activeAccountId()
        if (favoriteFoldersLoading) {
            if (favoriteLoadingAccountId == accountId) {
                if (refresh) favoriteFoldersView?.setRefreshing(false)
                return
            }
            favoriteRequestGeneration++
            favoriteFoldersLoading = false
            favoriteLoadingAccountId = null
        }
        if (accountId.isNullOrBlank()) {
            favoriteFoldersView?.showLoginRequired()
            minePageView?.showFavoritesLoginRequired()
            return
        }
        if (!refresh && !favoriteFoldersHasMore) return

        favoriteFoldersLoading = true
        favoriteLoadingAccountId = accountId
        val requestGeneration = favoriteRequestGeneration
        val requestedPage = if (refresh || favoriteAccountId != accountId) 1 else favoriteFoldersNextPage
        favoriteFoldersView?.setLoading(true)
        if (refresh) favoriteFoldersView?.setRefreshing(true)

        io.execute {
            val result = runCatching {
                favoriteRepository.loadFolders(
                    accountId = accountId,
                    page = requestedPage,
                    pageSize = FAVORITE_PAGE_SIZE,
                )
            }
            mainHandler.post {
                if (requestGeneration != favoriteRequestGeneration) return@post
                favoriteFoldersLoading = false
                favoriteLoadingAccountId = null
                if (isFinishing || isDestroyed || sessions.activeAccountId() != accountId) return@post
                favoriteFoldersView?.setRefreshing(false)
                favoriteFoldersView?.setLoading(false)
                result.onSuccess { page ->
                    if (refresh || favoriteAccountId != accountId) {
                        favoriteFolders.clear()
                        favoriteFoldersNextPage = 1
                    }
                    favoriteFolders.addAll(page.folders)
                    favoriteFoldersNextPage = requestedPage + 1
                    favoriteFoldersHasMore = page.hasMore
                    favoriteFoldersLoaded = true
                    favoriteAccountId = accountId
                    favoriteFoldersView?.submit(page.folders, append = !refresh && requestedPage > 1)
                    minePageView?.submitFavorites(favoriteFolders.toList())
                    AppDiagnostics.log(
                        "FAVORITES",
                        "folders loaded account=$accountId page=$requestedPage count=${page.folders.size} total=${page.totalCount} hasMore=${page.hasMore}"
                    )
                }.onFailure { error ->
                    AppDiagnostics.log("FAVORITES", "folder load failed account=$accountId page=$requestedPage", error)
                    favoriteFoldersView?.showError(
                        "收藏夹加载失败：${error.message ?: "网络异常"}",
                        hasContent = favoriteFolders.isNotEmpty(),
                    )
                    if (favoriteFolders.isNotEmpty()) {
                        Toast.makeText(this, "收藏夹加载失败，请稍后重试", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun loadRecommendations(refresh: Boolean) {
        if (isLoading) {
            if (refresh) feedView?.setRefreshing(false)
            return
        }
        isLoading = true
        val requestedIndex = if (refresh) 0 else nextFreshIndex
        val requestedAccountId = sessions.activeAccountId()
        val requestGeneration = ++recommendationRequestGeneration
        val requestedSource = homeSettings.recommendationSource
        feedView?.setLoading(true)
        if (refresh) feedView?.setRefreshing(true)

        io.execute {
            val result = runCatching {
                recommendationRepository.load(
                    freshIndex = requestedIndex,
                    pageSize = 20,
                    accountId = requestedAccountId,
                    source = requestedSource,
                )
            }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                if (requestGeneration != recommendationRequestGeneration) return@post
                isLoading = false
                feedView?.setRefreshing(false)
                result.onSuccess { page ->
                    if (refresh) {
                        videos.clear()
                        nextFreshIndex = 0
                    }
                    videos.addAll(filterHomeVideos(page))
                    nextFreshIndex = requestedIndex + 1
                    hasLoaded = true
                    lastLoadedAccountId = requestedAccountId
                    feedView?.submit(videos.toList(), append = false)
                }.onFailure { error ->
                    feedView?.showError(
                        "推荐加载失败：${error.message ?: "网络异常"}",
                        hasContent = videos.isNotEmpty()
                    )
                    if (videos.isNotEmpty()) {
                        Toast.makeText(this, "加载失败，请稍后重试", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun renderAccountCenter() {
        showingFavoritesList = false
        toolbarTitle.text = "我的"
        toolbarSearch.visibility = View.GONE
        toolbarAvatar.visibility = View.GONE
        val mine = getOrCreateMineView()
        (mine.parent as? android.view.ViewGroup)?.removeView(mine)
        contentContainer.removeAllViews()
        contentContainer.addView(mine, FrameLayout.LayoutParams(-1, -1))
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            refreshMineIfNeeded()
            mine.setProfile(null, loggedIn = false)
            mine.showFavoritesLoginRequired()
        } else {
            refreshMineIfNeeded()
            mine.setProfile(mineSummary, loggedIn = true, loading = mineSummary == null)
            mine.submitFavorites(
                if (favoriteAccountId == accountId) favoriteFolders.toList() else emptyList()
            )
        }
    }

    private fun showCookieImportDialog() {
        val input = EditText(this).apply {
            hint = "SESSDATA=...; bili_jct=...; DedeUserID=..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
            setTextSize(14f)
        }
        val padding = dp(20)
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, dp(8), padding, 0)
            addView(input, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(144)
            ))
        }
        AlertDialog.Builder(this)
            .setTitle("导入 Bilibili Cookie")
            .setView(wrapper)
            .setNegativeButton("取消", null)
            .setPositiveButton("验证并登录") { _, _ ->
                val cookie = input.text.toString()
                if (cookie.isBlank()) {
                    Toast.makeText(this, "请先粘贴 Cookie", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                Toast.makeText(this, "正在验证账号…", Toast.LENGTH_SHORT).show()
                io.execute {
                    val result = runCatching { accountRepository.importCookie(cookie) }
                    mainHandler.post {
                        result.onSuccess { profile ->
                            resetFeedForAccountChange()
                            Toast.makeText(
                                this,
                                "登录成功：${profile.name}（${profile.mid}）",
                                Toast.LENGTH_LONG
                            ).show()
                            renderAccountCenter()
                        }.onFailure { error ->
                            Toast.makeText(
                                this,
                                "登录失败：${error.message ?: "Cookie 无效"}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
            .show()
    }

    private fun resetFeedForAccountChange() {
        videos.clear()
        nextFreshIndex = 0
        hotVideos.clear()
        hotLoaded = false
        hotNextPage = 1
        mineSummary = null
        mineLoadedAccountId = null
        mineLoading = false
        mineLoadingAccountId = null
        mineRequestGeneration++
        minePageView?.setProfile(null, loggedIn = false)
        minePageView?.submitFavorites(emptyList())
        hasLoaded = false
        lastLoadedAccountId = null
        feedView?.submit(emptyList(), append = false)

        favoriteFolders.clear()
        favoriteFoldersNextPage = 1
        favoriteFoldersHasMore = true
        favoriteFoldersLoaded = false
        favoriteFoldersLoading = false
        favoriteLoadingAccountId = null
        favoriteRequestGeneration++
        favoriteAccountId = null
        favoriteFoldersView?.reset()
        if (selectedTab == 2) {
            val activeId = sessions.activeAccountId()
            if (activeId.isNullOrBlank()) {
                favoriteFoldersView?.showLoginRequired()
                minePageView?.showFavoritesLoginRequired()
            } else if (showingFavoritesList) {
                loadFavoriteFolders(refresh = true)
            } else {
                refreshMineIfNeeded()
            }
        }
    }

    private fun getColorCompat(colorId: Int): Int {
        @Suppress("DEPRECATION")
        return resources.getColor(colorId)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val REQUEST_DIAGNOSTIC_STORAGE = 4107
        private const val FAVORITE_PAGE_SIZE = 20
    }

    @Deprecated("Deprecated in Android API")
    override fun onBackPressed() {
        if (showingFavoritesList) {
            renderAccountCenter()
            return
        }
        if (selectedTab != 0) {
            selectTab(0)
            return
        }
        super.onBackPressed()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("selected_tab", selectedTab)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        io.shutdown()
        val client = http
        Thread({
            try {
                if (!io.awaitTermination(4, java.util.concurrent.TimeUnit.SECONDS)) {
                    io.shutdownNow()
                    io.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS)
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                io.shutdownNow()
            } finally {
                client.close()
            }
        }, "MainActivity-cleanup").apply {
            isDaemon = true
            start()
        }
        super.onDestroy()
    }
}
