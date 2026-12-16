package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.content.Intent
import android.app.AlertDialog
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
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.Switch
import com.zeng133.piliplus.nativeapp.account.AccountRepository
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.account.LoginActivity
import com.zeng133.piliplus.nativeapp.data.RecommendationRepository
import com.zeng133.piliplus.nativeapp.data.FavoriteRepository
import com.zeng133.piliplus.nativeapp.model.FavoriteFolder
import com.zeng133.piliplus.nativeapp.nativeui.FavoriteFoldersView
import com.zeng133.piliplus.nativeapp.model.VideoItem
import com.zeng133.piliplus.nativeapp.nativeui.RecommendationFeedView
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private data class Tab(val title: String, val subtitle: String)

    private val tabs = listOf(
        Tab("首页", "推荐视频"),
        Tab("动态", "动态功能正在迁移"),
        Tab("收藏", "视频收藏夹"),
        Tab("我的", "账户与个人中心")
    )

    private lateinit var toolbarTitle: TextView
    private lateinit var bottomNavigation: LinearLayout
    private lateinit var contentContainer: FrameLayout
    private lateinit var sessions: AccountSessionStore
    private lateinit var http: BiliHttpClient
    private lateinit var accountRepository: AccountRepository
    private lateinit var recommendationRepository: RecommendationRepository
    private lateinit var favoriteRepository: FavoriteRepository
    private val io = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var feedView: RecommendationFeedView? = null
    private var favoriteFoldersView: FavoriteFoldersView? = null
    private val favoriteFolders = ArrayList<FavoriteFolder>()
    private var favoriteFoldersLoading = false
    private var favoriteFoldersLoaded = false
    private var favoriteFoldersHasMore = true
    private var favoriteFoldersNextPage = 1
    private var favoriteAccountId: String? = null
    private var favoriteRequestGeneration = 0
    private var selectedTab = 0
    private var nextFreshIndex = 0
    private var isLoading = false
    private var hasLoaded = false
    private var lastLoadedAccountId: String? = null
    private val videos = ArrayList<VideoItem>()
    private var pendingEnableDiagnosticLogs = false
    private var diagnosticsSwitch: Switch? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppDiagnostics.initialize(this)
        setContentView(R.layout.activity_main)

        toolbarTitle = findViewById(R.id.toolbar_title)
        findViewById<TextView>(R.id.toolbar_search).setOnClickListener {
            startActivity(Intent(this, SearchActivity::class.java))
        }
        bottomNavigation = findViewById(R.id.bottom_navigation)
        contentContainer = findViewById(R.id.content_container)

        sessions = AccountSessionStore(this)
        http = BiliHttpClient(sessions)
        accountRepository = AccountRepository(sessions, http)
        recommendationRepository = RecommendationRepository(http)
        favoriteRepository = FavoriteRepository(http)

        selectedTab = savedInstanceState?.getInt("selected_tab") ?: 0
        renderTabs()
        selectTab(selectedTab)
    }

    override fun onResume() {
        super.onResume()
        // SearchActivity sits above MainActivity. Reattach the retained feed
        // defensively when returning from another Activity; never recreate it.
        if (::contentContainer.isInitialized && selectedTab == 2 && ::sessions.isInitialized) {
            val activeId = sessions.activeAccountId()
            if (activeId.isNullOrBlank()) {
                favoriteFoldersView?.showLoginRequired()
            } else if (!favoriteFoldersLoaded || favoriteAccountId != activeId) {
                loadFavoriteFolders(refresh = true)
            }
        }
        if (::contentContainer.isInitialized && selectedTab == 0) {
            val feed = feedView
            if (feed != null && feed.parent !== contentContainer) {
                (feed.parent as? android.view.ViewGroup)?.removeView(feed)
                contentContainer.removeAllViews()
                contentContainer.addView(
                    feed,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
            if (!hasLoaded && !isLoading && !isFinishing && !isDestroyed) {
                loadRecommendations(refresh = true)
            }
        }
    }

    private fun renderTabs() {
        bottomNavigation.removeAllViews()
        tabs.forEachIndexed { index, tab ->
            val item = TextView(this).apply {
                text = tab.title
                gravity = Gravity.CENTER
                textSize = 13f
                isFocusable = true
                isClickable = true
                setPadding(4, 0, 4, 0)
                layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f)
                setOnClickListener { selectTab(index) }
            }
            bottomNavigation.addView(item)
        }
    }

    private fun selectTab(index: Int) {
        selectedTab = index.coerceIn(tabs.indices)
        val tab = tabs[selectedTab]
        toolbarTitle.text = when (selectedTab) {
            0 -> "推荐"
            2 -> "收藏"
            else -> tab.title
        }
        for (i in 0 until bottomNavigation.childCount) {
            val item = bottomNavigation.getChildAt(i) as TextView
            val selected = i == selectedTab
            item.setTextColor(getColorCompat(if (selected) R.color.primary else R.color.text_secondary))
            item.isSelected = selected
        }

        contentContainer.removeAllViews()
        when (selectedTab) {
            0 -> {
                val feed = getOrCreateFeed()
                (feed.parent as? android.view.ViewGroup)?.removeView(feed)
                contentContainer.addView(feed, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                ))
                val activeId = sessions.activeAccountId()
                if ((!hasLoaded || activeId != lastLoadedAccountId) && !isLoading) {
                    loadRecommendations(refresh = true)
                }
            }
            2 -> {
                val favorites = getOrCreateFavoriteFoldersView()
                (favorites.parent as? android.view.ViewGroup)?.removeView(favorites)
                contentContainer.addView(favorites, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                ))
                val activeId = sessions.activeAccountId()
                if (activeId.isNullOrBlank()) {
                    favorites.showLoginRequired()
                } else if ((!favoriteFoldersLoaded || favoriteAccountId != activeId) && !favoriteFoldersLoading) {
                    loadFavoriteFolders(refresh = true)
                }
            }
            3 -> renderAccountCenter()
            else -> {
                val placeholder = TextView(this).apply {
                    text = tab.subtitle
                    gravity = Gravity.CENTER
                    textSize = 15f
                    setTextColor(getColorCompat(R.color.text_secondary))
                }
                contentContainer.addView(placeholder, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                ))
            }
        }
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
        if (favoriteFoldersLoading) {
            if (refresh) favoriteFoldersView?.setRefreshing(false)
            return
        }
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            favoriteFoldersView?.showLoginRequired()
            return
        }
        if (!refresh && !favoriteFoldersHasMore) return

        favoriteFoldersLoading = true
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
                if (isFinishing || isDestroyed || requestGeneration != favoriteRequestGeneration) return@post
                favoriteFoldersLoading = false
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
        feedView?.setLoading(true)
        if (refresh) feedView?.setRefreshing(true)

        io.execute {
            val result = runCatching {
                recommendationRepository.load(
                    freshIndex = requestedIndex,
                    pageSize = 20,
                    accountId = requestedAccountId
                )
            }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                isLoading = false
                feedView?.setRefreshing(false)
                result.onSuccess { page ->
                    if (refresh) {
                        videos.clear()
                        nextFreshIndex = 0
                    }
                    videos.addAll(page)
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
        contentContainer.removeAllViews()
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(24))
        }
        scroll.addView(content)
        contentContainer.addView(scroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        val activeId = sessions.activeAccountId()
        content.addView(TextView(this).apply {
            text = if (activeId == null) "未登录" else "当前账号 UID：$activeId"
            textSize = 18f
            setTextColor(getColorCompat(R.color.text_primary))
        })
        content.addView(TextView(this).apply {
            text = "账号登录与切换已迁移到原生界面。Cookie 仅保存在本机应用数据中。"
            textSize = 13f
            setTextColor(getColorCompat(R.color.text_secondary))
            setPadding(0, dp(8), 0, dp(16))
        })

        content.addView(Button(this).apply {
            text = "登录 / 添加账号"
            setOnClickListener { startActivity(Intent(this@MainActivity, LoginActivity::class.java)) }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(48)
        ))

        val ids = sessions.accountIds()
        if (ids.isNotEmpty()) {
            content.addView(TextView(this).apply {
                text = "已保存的账号"
                textSize = 16f
                setTextColor(getColorCompat(R.color.text_primary))
                setPadding(0, dp(20), 0, dp(8))
            })
            ids.forEach { id ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                row.addView(TextView(this).apply {
                    text = if (id == activeId) "UID $id（当前）" else "UID $id"
                    textSize = 14f
                    setTextColor(getColorCompat(R.color.text_primary))
                }, LinearLayout.LayoutParams(0, dp(44), 1f))
                if (id != activeId) {
                    row.addView(Button(this).apply {
                        text = "切换"
                        setOnClickListener {
                            accountRepository.switchAccount(id)
                            resetFeedForAccountChange()
                            Toast.makeText(this@MainActivity, "已切换账号", Toast.LENGTH_SHORT).show()
                            renderAccountCenter()
                        }
                    })
                }
                row.addView(Button(this).apply {
                    text = "移除"
                    setOnClickListener {
                        AlertDialog.Builder(this@MainActivity)
                            .setMessage("确定移除账号 $id？")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("移除") { _, _ ->
                                accountRepository.removeAccount(id)
                                resetFeedForAccountChange()
                                renderAccountCenter()
                            }
                            .show()
                    }
                })
                content.addView(row)
            }
        }

        if (activeId != null) {
            content.addView(Button(this).apply {
                text = "退出当前账号"
                setOnClickListener {
                    accountRepository.removeAccount(activeId)
                    resetFeedForAccountChange()
                    renderAccountCenter()
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)
            ).apply { topMargin = dp(16) })
        }
        content.addView(Button(this).apply {
            text = "开源许可证"
            setOnClickListener {
                startActivity(Intent(this@MainActivity, OpenSourceLicensesActivity::class.java))
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(48)
        ).apply { topMargin = dp(20) })

        content.addView(TextView(this).apply {
            text = "设置"
            textSize = 17f
            setTextColor(getColorCompat(R.color.text_primary))
            setPadding(0, dp(24), 0, dp(8))
        })

        val playerSettingsButton = Button(this).apply {
            text = "播放器设置"
            isAllCaps = false
            setOnClickListener {
                startActivity(Intent(this@MainActivity, PlayerSettingsActivity::class.java))
            }
        }
        content.addView(
            playerSettingsButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48),
            ).apply { bottomMargin = dp(8) },
        )

        val diagnosticRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val diagnosticText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        diagnosticText.addView(TextView(this).apply {
            text = "启用诊断日志"
            textSize = 15f
            setTextColor(getColorCompat(R.color.text_primary))
        })
        diagnosticText.addView(TextView(this).apply {
            text = "排查详情页卡死、播放地址和 MPV 启动问题"
            textSize = 12f
            setTextColor(getColorCompat(R.color.text_secondary))
        })
        diagnosticRow.addView(diagnosticText, LinearLayout.LayoutParams(0, -2, 1f))
        val logSwitch = Switch(this).apply {
            isChecked = AppDiagnostics.isEnabled()
        }
        diagnosticsSwitch = logSwitch
        var changingDiagnosticsSwitch = false
        val diagnosticsListener = android.widget.CompoundButton.OnCheckedChangeListener { _, checked ->
            if (!changingDiagnosticsSwitch) {
                if (checked && !AppDiagnostics.canWriteDownloads(this@MainActivity)) {
                    pendingEnableDiagnosticLogs = true
                    changingDiagnosticsSwitch = true
                    logSwitch.isChecked = false
                    changingDiagnosticsSwitch = false
                    requestPermissions(
                        arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE),
                        REQUEST_DIAGNOSTIC_STORAGE
                    )
                } else {
                    AppDiagnostics.setEnabled(this@MainActivity, checked)
                    Toast.makeText(
                        this@MainActivity,
                        if (checked) "诊断日志已启用：Download/piliplus_logs" else "诊断日志已关闭",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        logSwitch.setOnCheckedChangeListener(diagnosticsListener)
        diagnosticRow.addView(logSwitch)
        content.addView(diagnosticRow)

        content.addView(TextView(this).apply {
            text = "日志目录：Download/piliplus_logs\n日志可能包含视频编号、接口路径、播放线路、设备线程状态和错误堆栈；不会记录 Cookie 或登录令牌。仅在此开关开启时写入。"
            textSize = 12f
            setTextColor(getColorCompat(R.color.text_secondary))
            setPadding(0, dp(2), 0, dp(12))
        })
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
        hasLoaded = false
        lastLoadedAccountId = null
        feedView?.submit(emptyList(), append = false)

        favoriteFolders.clear()
        favoriteFoldersNextPage = 1
        favoriteFoldersHasMore = true
        favoriteFoldersLoaded = false
        favoriteFoldersLoading = false
        favoriteRequestGeneration++
        favoriteAccountId = null
        favoriteFoldersView?.reset()
        if (selectedTab == 2) {
            val activeId = sessions.activeAccountId()
            if (activeId.isNullOrBlank()) favoriteFoldersView?.showLoginRequired()
            else loadFavoriteFolders(refresh = true)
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

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("selected_tab", selectedTab)
        super.onSaveInstanceState(outState)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_DIAGNOSTIC_STORAGE) {
            val granted = grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED
            val shouldEnable = pendingEnableDiagnosticLogs
            pendingEnableDiagnosticLogs = false
            if (granted && shouldEnable) {
                val toggle = diagnosticsSwitch
                if (toggle != null) {
                    toggle.isChecked = true
                } else {
                    AppDiagnostics.setEnabled(this, true)
                    Toast.makeText(this, "诊断日志已启用：Download/piliplus_logs", Toast.LENGTH_LONG).show()
                }
            } else {
                diagnosticsSwitch?.isChecked = false
                Toast.makeText(this, "没有存储权限，无法写入 Download/piliplus_logs", Toast.LENGTH_LONG).show()
            }
        }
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
