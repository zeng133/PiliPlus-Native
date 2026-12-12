package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.data.RecommendationRepository
import com.zeng133.piliplus.nativeapp.model.VideoItem
import com.zeng133.piliplus.nativeapp.nativeui.RecommendationFeedView
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private data class Tab(val title: String, val subtitle: String)

    private val tabs = listOf(
        Tab("首页", "推荐视频"),
        Tab("动态", "动态功能正在迁移"),
        Tab("收藏", "收藏功能正在迁移"),
        Tab("我的", "账户与个人中心正在迁移")
    )

    private lateinit var toolbarTitle: TextView
    private lateinit var bottomNavigation: LinearLayout
    private lateinit var contentContainer: FrameLayout
    private lateinit var sessions: AccountSessionStore
    private lateinit var http: BiliHttpClient
    private lateinit var recommendationRepository: RecommendationRepository
    private val io = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var feedView: RecommendationFeedView? = null
    private var selectedTab = 0
    private var nextFreshIndex = 0
    private var isLoading = false
    private var hasLoaded = false
    private val videos = ArrayList<VideoItem>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        toolbarTitle = findViewById(R.id.toolbar_title)
        bottomNavigation = findViewById(R.id.bottom_navigation)
        contentContainer = findViewById(R.id.content_container)

        sessions = AccountSessionStore(this)
        http = BiliHttpClient(sessions)
        recommendationRepository = RecommendationRepository(http)

        selectedTab = savedInstanceState?.getInt("selected_tab") ?: 0
        renderTabs()
        selectTab(selectedTab)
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
        toolbarTitle.text = if (selectedTab == 0) "推荐" else tab.title
        for (i in 0 until bottomNavigation.childCount) {
            val item = bottomNavigation.getChildAt(i) as TextView
            val selected = i == selectedTab
            item.setTextColor(getColorCompat(if (selected) R.color.primary else R.color.text_secondary))
            item.isSelected = selected
        }

        contentContainer.removeAllViews()
        if (selectedTab == 0) {
            val feed = getOrCreateFeed()
            (feed.parent as? android.view.ViewGroup)?.removeView(feed)
            contentContainer.addView(feed, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
            if (!hasLoaded && !isLoading) loadRecommendations(refresh = true)
        } else {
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

    private fun getOrCreateFeed(): RecommendationFeedView {
        feedView?.let { return it }
        return RecommendationFeedView(
            context = this,
            onRefresh = { loadRecommendations(refresh = true) },
            onLoadMore = { loadRecommendations(refresh = false) },
            onVideoClick = { video ->
                Toast.makeText(this, "${video.bvid} · 视频详情正在迁移", Toast.LENGTH_SHORT).show()
            }
        ).also { feedView = it }
    }

    private fun loadRecommendations(refresh: Boolean) {
        if (isLoading) {
            if (refresh) feedView?.setRefreshing(false)
            return
        }
        isLoading = true
        val requestedIndex = if (refresh) 0 else nextFreshIndex
        feedView?.setLoading(true)
        if (refresh) feedView?.setRefreshing(true)

        io.execute {
            val result = runCatching {
                recommendationRepository.load(
                    freshIndex = requestedIndex,
                    pageSize = 20,
                    accountId = sessions.activeAccountId()
                )
            }
            mainHandler.post {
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

    private fun getColorCompat(colorId: Int): Int {
        @Suppress("DEPRECATION")
        return resources.getColor(colorId)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("selected_tab", selectedTab)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        io.shutdownNow()
        http.close()
        super.onDestroy()
    }
}
