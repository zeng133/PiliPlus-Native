package com.zeng133.piliplus.nativeapp

import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.FragmentActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnLayout
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.graphics.Typeface
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.util.Rational
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.data.HistoryRepository
import com.zeng133.piliplus.nativeapp.data.HistorySettingsStore
import com.zeng133.piliplus.nativeapp.data.VideoRepository
import com.zeng133.piliplus.nativeapp.data.VideoActionRepository
import com.zeng133.piliplus.nativeapp.model.PlayStream
import com.zeng133.piliplus.nativeapp.model.MediaStream
import com.zeng133.piliplus.nativeapp.model.VideoComment
import com.zeng133.piliplus.nativeapp.model.DanmakuItem
import com.zeng133.piliplus.nativeapp.model.VideoDetail
import com.zeng133.piliplus.nativeapp.model.VideoItem
import com.zeng133.piliplus.nativeapp.model.VideoSeasonEpisode
import com.zeng133.piliplus.nativeapp.model.VideoTag
import com.zeng133.piliplus.nativeapp.model.VideoRelationState
import com.zeng133.piliplus.nativeapp.model.VideoOwnerStats
import com.zeng133.piliplus.nativeapp.model.VideoOwnerRelation
import com.zeng133.piliplus.nativeapp.model.FavoriteFolder
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import com.zeng133.piliplus.nativeapp.nativeui.NativeImageLoader
import com.zeng133.piliplus.nativeapp.nativeui.PiliPlusIconFont
import com.zeng133.piliplus.nativeapp.nativeui.FlutterPlaybackView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Native UGC detail page following PiliPlus' player / uploader / title / stats / actions / intro / parts hierarchy. */
class VideoDetailActivity : FragmentActivity() {
    private val io = Executors.newSingleThreadExecutor()
    // Playback URL retrieval must not wait behind comments/danmaku network work.
    private val playbackIo = Executors.newSingleThreadExecutor()
    private val historyHeartbeatIo = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val destroyed = AtomicBoolean(false)
    private lateinit var repository: VideoRepository
    private lateinit var actionRepository: VideoActionRepository
    private lateinit var sessions: AccountSessionStore
    private lateinit var http: BiliHttpClient
    private lateinit var playerSettingsStore: PlayerSettingsStore
    private lateinit var playerView: FlutterPlaybackView
    private lateinit var appBarLayout: AppBarLayout
    private lateinit var playerContainer: FrameLayout
    private lateinit var detailTabsHostView: View
    private lateinit var detailBodyHost: FrameLayout
    private lateinit var detailPager: ViewPager2
    private lateinit var detailTabLayout: TabLayout
    private lateinit var introScrollView: NestedScrollView
    private lateinit var commentsScrollView: NestedScrollView
    private lateinit var content: LinearLayout
    private lateinit var introPage: LinearLayout
    private lateinit var commentsPage: LinearLayout
    private lateinit var commentsContent: LinearLayout
    private lateinit var danmakuToggleButton: FrameLayout
    private lateinit var danmakuToggleLabel: TextView
    private lateinit var danmakuDisabledMark: TextView
    private lateinit var commentFab: TextView
    private var danmakuEnabled = true
    private var playerIsPlaying = false
    private var selectedDetailTab = 0
    private var currentPositionMs = 0L
    private var pendingHistoryResumeMs = 0L
    private var historyResumeApplied = false
    private var historyHeartbeatCid = 0L
    private var lastHistoryHeartbeatSeconds = 0L
    private var lastPlayerWasActive = false
    private var historyCompletionReported = false
    @Volatile private var historyPauseStatusReady = false
    private lateinit var status: TextView
    private lateinit var titleView: TextView
    private lateinit var introView: TextView
    private var introDetailsContainer: LinearLayout? = null
    private lateinit var tagsContainer: LinearLayout
    private var followButton: TextView? = null
    private var ownerMetaView: TextView? = null
    private val actionCountViews = HashMap<Int, TextView>()
    private val actionIconViews = HashMap<Int, VideoActionIconView>()
    private var relationState = VideoRelationState()
    private var ownerStats = VideoOwnerStats()
    private var ownerRelation = VideoOwnerRelation()
    private var videoTags: List<VideoTag> = emptyList()
    private var relatedVideos: List<VideoItem> = emptyList()
    private var extrasLoadedAid = 0L
    private var tagsLoadedCid = 0L
    private var relatedLoadedAid = 0L
    private var actionCountsAid = 0L
    private var currentLikeCount = 0L
    private var currentCoinCount = 0L
    private var currentFavoriteCount = 0L
    private var currentShareCount = 0L
    private var actionBusy = false
    private var detail: VideoDetail? = null
    private var selectedCid = 0L
    private var selectedQuality = PlayerSettingsStore.DEFAULT_VIDEO_QUALITY
    private var stream: PlayStream? = null
    private var loadingStream = false
    private var loadingStreamCid = 0L
    private var activeStreamCid = 0L
    private var introExpanded = false
    private val descriptionLinkRegex = Regex(
        """https?://[^\s<>]+|(?<![A-Za-z0-9])av\d+|(?<![A-Za-z0-9])BV[0-9A-Za-z]{10}|(?<!\d)(?:\d{1,2}[:：])?\d{1,2}[:：]\d{2}(?!\d)""",
        RegexOption.IGNORE_CASE,
    )
    private var requestGeneration = 0
    private var detailRequestGeneration = 0
    private var finishingPage = false
    private var fullscreen = false
    private var savedSystemUiVisibility = 0
    private var requestedOrientationBeforeFullscreen: Int? = null
    private var normalPlayerHeight = 0
    private var minPlayerHeight = 0
    private var commentsAid = 0L
    private val comments = ArrayList<VideoComment>()
    private var commentsNextOffset = ""
    private var commentsHasMore = false
    private var commentsSortMode = 3
    private var commentsTotalCount = 0L
    private var commentsLoading = false
    private var commentsError: String? = null
    private var commentsContainer: LinearLayout? = null
    private var commentsHeader: TextView? = null
    private var commentsSortButton: TextView? = null
    private var commentSubmitting = false
    private var replySheetContainer: ReplySheetContainer? = null
    private var playbackCandidates: List<Pair<MediaStream, MediaStream?>> = emptyList()
    private var playbackCandidateIndex = 0
    private var legacyPlaybackCandidates: List<List<MediaStream>> = emptyList()
    private var legacyPlaybackIndex = 0
    private var activePlaybackQuality = PlayerSettingsStore.DEFAULT_VIDEO_QUALITY
    private var lastLoggedBuffering: Boolean? = null
    private var lastLoggedPaused: Boolean? = null
    private var danmakuCid = 0L
    private var danmakuGeneration = 0
    private val danmakuSegments = LinkedHashMap<Int, List<DanmakuItem>>()
    private val attemptedDanmakuSegments = HashSet<Int>()
    private val loadingDanmakuSegments = HashSet<Int>()

    // Port of original PiliPlus VideoUtils.getCdnUrl() with the default
    // CDNService.backupUrl. Prefer a recognized UPOS mirror before a generic
    // edge/mcdn URL returned as the first item by the playurl API.
    private val piliMirrorRegex = Regex(
        """^https?://(?:upos-\w+-(?!302)\w+|(?:upos|proxy)-tf-[^/]+)\.(?:bilivideo|akamaized)\.(?:com|net)/upgcxcode""",
        RegexOption.IGNORE_CASE,
    )
    private val piliMcdnTfRegex = Regex(
        """^https?://(?:(?:(?:\d{1,3}\.){3}\d{1,3}|[^/]+\.mcdn\.bilivideo\.(?:com|cn|net))(?:\:\d{1,5})?/v\d/resource)""",
        RegexOption.IGNORE_CASE,
    )
    private val defaultPiliCdnHost = "upos-sz-mirrorali.bilivideo.com"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                closeDetailPage()
            }
        })
        AppDiagnostics.initialize(this)
        playerSettingsStore = PlayerSettingsStore(this)
        selectedQuality = playerSettingsStore.defaultVideoQuality
        danmakuEnabled = playerSettingsStore.danmakuEnabled
        pendingHistoryResumeMs = intent.getLongExtra(HistoryActivity.EXTRA_START_POSITION_MS, 0L).coerceAtLeast(0L)
        AppDiagnostics.log("DETAIL", "onCreate bvid=${intent.getStringExtra("bvid").orEmpty()} cid=${intent.getLongExtra("cid", 0L)} resumeMs=$pendingHistoryResumeMs defaultQuality=$selectedQuality")
        sessions = AccountSessionStore(this)
        http = BiliHttpClient(sessions)
        repository = VideoRepository(http)
        actionRepository = VideoActionRepository(http, sessions)
        syncHistoryPauseStatus()

        val root = CoordinatorLayout(this).apply {
            setBackgroundColor(bgColor())
        }
        appBarLayout = AppBarLayout(this).apply {
            setBackgroundColor(bgColor())
            elevation = 0f
            setLiftOnScroll(true)
        }
        playerView = FlutterPlaybackView(this).apply {
            listener = object : FlutterPlaybackView.Listener {
                override fun onPlaybackState(
                    paused: Boolean,
                    buffering: Boolean,
                    positionMs: Long,
                    durationMs: Long,
                ) {
                    if (!canUpdateUi()) return
                    currentPositionMs = positionMs
                    applyHistoryResumeIfNeeded(positionMs, durationMs)
                    maybeReportHistoryProgress(paused, buffering, positionMs, durationMs)
                    val activelyPlaying = !paused
                    if (playerIsPlaying != activelyPlaying) {
                        updatePlayerPlaybackPinning(activelyPlaying)
                    }
                    if (lastLoggedBuffering != buffering || lastLoggedPaused != paused) {
                        AppDiagnostics.log(
                            "PLAYBACK_STATE",
                            "paused=$paused buffering=$buffering positionMs=$positionMs durationMs=$durationMs"
                        )
                        lastLoggedBuffering = buffering
                        lastLoggedPaused = paused
                    }
                    loadDanmakuForPosition(positionMs)
                    setPlayerStatus(
                        when {
                            buffering -> "正在缓冲…"
                            durationMs > 0L && status.text.startsWith("正在缓冲") -> ""
                            else -> status.text.toString()
                        }
                    )
                }

                override fun onPlaybackError(message: String) {
                    if (!canUpdateUi()) return
                    AppDiagnostics.log("PLAYBACK_ERROR", message)
                    if (!tryNextPlaybackCandidate()) {
                        setPlayerStatus("播放失败：$message")
                    }
                }

                override fun onPlaybackDiagnostic(message: String) {
                    if (!canUpdateUi()) return
                    // Diagnostics belong in the diagnostics log, not over the video.
                    // The original player overlay stays clean while the app bar collapses.
                    AppDiagnostics.log("PLAYER_DIAGNOSTIC", message)
                }

                override fun onPrevious() = switchPart(-1)
                override fun onNext() = switchPart(1)
                override fun onSettings() = showPlaybackSettings()
                override fun onFullscreen(isVerticalVideo: Boolean) = toggleFullscreen(isVerticalVideo)
                override fun onFullscreenRequest(enter: Boolean, isVerticalVideo: Boolean) =
                    setFullscreen(enter, isVerticalVideo)
                override fun onBack() = closeDetailPage()
                override fun onHome() {
                    if (fullscreen) exitFullscreen()
                    startActivity(
                        Intent(this@VideoDetailActivity, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                    )
                    finish()
                }
                override fun onAudioTracks() = showMpvTrackDialog("audio")
                override fun onCast() = toast("投屏功能尚未迁移")
                override fun onToggleDanmaku(enabled: Boolean) {
                    syncDanmakuEnabledFromPlayer(enabled)
                }
                override fun onPictureInPicture() = enterPictureInPicture()
                override fun onEpisodes() {
                    detail?.let { showAllParts(it) } ?: toast("视频信息尚未加载")
                }
            }
            // Initialize the native overlay and Flutter control from the same
            // persisted host preference before the Dart command loop starts.
            setDanmakuEnabled(danmakuEnabled)
        }
        val density = resources.displayMetrics.density
        val widthDp = resources.displayMetrics.widthPixels / density
        val heightDp = resources.displayMetrics.heightPixels / density
        val shortSideDp = minOf(widthDp, heightDp)
        val longSideDp = maxOf(widthDp, heightDp)
        // Original VideoHeader uses kToolbarHeight as the collapsed sliver extent.
        minPlayerHeight = dp(56)
        normalPlayerHeight = dp((shortSideDp * 9f / 16f).toInt())
        playerContainer = FrameLayout(this).apply {
            minimumHeight = minPlayerHeight
            setBackgroundColor(Color.BLACK)
        }
        playerContainer.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        appBarLayout.addView(
            playerContainer,
            AppBarLayout.LayoutParams(-1, normalPlayerHeight).apply {
                scrollFlags = AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or
                    AppBarLayout.LayoutParams.SCROLL_FLAG_EXIT_UNTIL_COLLAPSED
            },
        )

        // Native Material TabLayout is coupled to ViewPager2 using TabLayoutMediator.
        // The source PiliPlus uses TabBar/TabBarView; the native version uses
        // the stock Android ViewPager2 scroll physics and Material indicator.
        // Original PlayerTabBarLayout reserves 56dp + 38dp + 14dp for
        // the right-side actions. The remaining tab strip is capped at
        // 96dp per tab and uses equal-width cells, matching Flutter TabBar.
        val tabsHost = FrameLayout(this).apply {
            setBackgroundColor(bgColor())
            clipChildren = false
        }
        // Original PlayerTabBarLayout paints a subtle full-width baseline
        // underneath the tab indicator and the two fixed action buttons.
        tabsHost.addView(
            View(this).apply { setBackgroundColor(0x22888888) },
            FrameLayout.LayoutParams(-1, dp(1), Gravity.BOTTOM),
        )
        detailTabsHostView = tabsHost
        detailTabLayout = TabLayout(this).apply {
            // Original PiliPlus buildTabBar constrains the strip to at most
            // 96dp per tab; the two labels therefore occupy separate,
            // equal-width cells instead of collapsing together.
            tabMode = TabLayout.MODE_FIXED
            tabGravity = TabLayout.GRAVITY_FILL
            setTabTextColors(secondaryColor(), textColor())
            setSelectedTabIndicatorColor(0xff00a1d6.toInt())
            setSelectedTabIndicatorHeight(dp(2))
            // Fit the indicator to the label rather than the whole tab cell.
            setTabIndicatorFullWidth(false)
            setTabIndicatorAnimationMode(TabLayout.INDICATOR_ANIMATION_MODE_LINEAR)
            setTabRippleColor(android.content.res.ColorStateList.valueOf(0x2600a1d6))
            setBackgroundColor(bgColor())
            setPadding(0, 0, 0, 0)
        }
        val tabStripWidthPx = minOf(
            dp(96 * 2),
            (resources.displayMetrics.widthPixels - dp(56 + 38 + 14)).coerceAtLeast(0),
        )
        tabsHost.addView(
            detailTabLayout,
            FrameLayout.LayoutParams(
                tabStripWidthPx,
                dp(45),
                Gravity.START or Gravity.CENTER_VERTICAL,
            ),
        )

        val shootDanmaku = TextView(this).apply {
            text = "发弹幕"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(secondaryColor())
            // Original TextButton uses zero horizontal padding inside a
            // fixed 56dp action slot.
            setPadding(0, 0, 0, 0)
            background = selectableItemBackgroundBorderless()
            isClickable = true
            isFocusable = true
            setOnClickListener { showDanmakuComposer() }
        }
        tabsHost.addView(
            shootDanmaku,
            FrameLayout.LayoutParams(dp(56), dp(32), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                rightMargin = dp(52) // 38dp switch + 14dp outer inset
            },
        )

        danmakuToggleButton = FrameLayout(this).apply {
            isClickable = true
            isFocusable = true
            background = selectableItemBackgroundBorderless()
            danmakuToggleLabel = TextView(this@VideoDetailActivity).apply {
                text = "弹"
                textSize = 19f
                gravity = Gravity.CENTER
                setTextColor(0xff00a1d6.toInt())
            }
            addView(
                danmakuToggleLabel,
                FrameLayout.LayoutParams(-1, -1).apply { bottomMargin = dp(5) },
            )
            danmakuDisabledMark = TextView(this@VideoDetailActivity).apply {
                text = "×"
                textSize = 11f
                gravity = Gravity.CENTER
                visibility = View.GONE
                setTextColor(secondaryColor())
            }
            addView(
                danmakuDisabledMark,
                FrameLayout.LayoutParams(dp(14), dp(14), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                    bottomMargin = dp(1)
                },
            )
            contentDescription = "关闭弹幕"
            setOnClickListener { setDanmakuEnabled(!danmakuEnabled) }
        }
        tabsHost.addView(
            danmakuToggleButton,
            FrameLayout.LayoutParams(dp(38), dp(38), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                rightMargin = dp(14)
            },
        )
        // The collapsible header contains only the player. The tab strip belongs
        // to the body viewport, just like MiniScaffold.body in the original app.
        root.addView(appBarLayout, CoordinatorLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Mirror the original PiliPlus TabBarView with Android's native
        // ViewPager2 (the same pager implementation used by the login screen).
        // The intro page owns the uploader/info/actions/related-video vertical
        // list; comments is a separate independently scrollable page.
        introPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(32))
        }
        introPage.addView(content, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        introScrollView = NestedScrollView(this).apply {
            clipToPadding = false
            isFillViewport = true
            isNestedScrollingEnabled = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(
                introPage,
                FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        commentsPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        commentsContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(32))
        }
        commentsPage.addView(commentsContent, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        commentsScrollView = NestedScrollView(this).apply {
            clipToPadding = false
            isFillViewport = true
            isNestedScrollingEnabled = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(
                commentsPage,
                FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        detailPager = ViewPager2(this).apply {
            // Match LoginActivity: use ViewPager2's stock Android gesture
            // arbitration, RecyclerView fling, and snap animation.
            orientation = ViewPager2.ORIENTATION_HORIZONTAL
            offscreenPageLimit = 1
            adapter = DetailPagerAdapter(
                listOf(
                    { introScrollView },
                    { commentsScrollView },
                ),
            )
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    AppDiagnostics.log("DETAIL_PAGER_PAGE", "selected=${position}")
                    applyDetailTabState(position)
                }
            })
        }
        installDetailPagerDiagnostics(detailPager)
        TabLayoutMediator(detailTabLayout, detailPager) { tab, position ->
            tab.text = when (position) {
                0 -> "简介"
                1 -> commentsTabText()
                else -> ""
            }
        }.attach()
        detailTabLayout.post {
            // Original TabBar uses zero label padding and 13sp labels.
            // The host already constrains each of the two cells to 96dp.
            val strip = detailTabLayout.getChildAt(0) as? ViewGroup ?: return@post
            fun applyOriginalTabStyle(view: View) {
                if (view is TextView) view.setTextSize(13f)
                if (view is ViewGroup) {
                    for (childIndex in 0 until view.childCount) {
                        applyOriginalTabStyle(view.getChildAt(childIndex))
                    }
                }
            }
            for (index in 0 until strip.childCount) {
                val tabView = strip.getChildAt(index)
                tabView.minimumWidth = 0
                tabView.setPadding(0, tabView.paddingTop, 0, tabView.paddingBottom)
                applyOriginalTabStyle(tabView)
            }
        }
        // One body host now owns the tab strip, pager and persistent reply sheet.
        // AppBarLayout.ScrollingViewBehavior keeps this whole viewport below the
        // shrinking player header; the reply sheet is overlaid inside this same
        // viewport instead of being measured against Activity screen coordinates.
        detailBodyHost = FrameLayout(this).apply {
            setBackgroundColor(bgColor())
            clipChildren = true
            clipToPadding = true
        }
        detailBodyHost.addView(
            tabsHost,
            FrameLayout.LayoutParams(-1, dp(45), Gravity.TOP),
        )
        detailBodyHost.addView(
            detailPager,
            FrameLayout.LayoutParams(-1, -1).apply {
                topMargin = dp(45)
            },
        )
        root.addView(
            detailBodyHost,
            CoordinatorLayout.LayoutParams(-1, -1).apply {
                behavior = AppBarLayout.ScrollingViewBehavior()
            },
        )
        commentFab = TextView(this).apply {
            text = "✎"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            elevation = dp(6).toFloat()
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0xff00a1d6.toInt())
            }
            visibility = View.GONE
            contentDescription = "发表评论"
            setOnClickListener { detail?.let(::showCommentComposer) }
        }
        detailBodyHost.addView(
            commentFab,
            FrameLayout.LayoutParams(dp(50), dp(50), Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(20)
                bottomMargin = dp(20)
            },
        )
        status = TextView(this).apply {
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(0x66000000)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            visibility = View.GONE
        }
        playerContainer.addView(
            status,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ),
        )
        setContentView(root)
        applyDetailTabState(0)
        // Warm up Flutter while detail metadata and the play URL are loading.
        // This keeps the first FlutterEngine/JVM native-library startup out of
        // the critical path after the UI has already switched to "buffering".
        playerView.post {
            if (canUpdateUi()) playerView.prepare()
        }

        val bvid = intent.getStringExtra("bvid").orEmpty()
        selectedCid = intent.getLongExtra("cid", 0L)
        if (bvid.isBlank()) {
            setPlayerStatus("缺少视频 BV 号")
            return
        }
        loadVideoDetail(bvid, selectedCid, resetPlayback = false)
    }

    private fun loadVideoDetail(
        bvid: String,
        requestedCid: Long,
        resetPlayback: Boolean,
    ) {
        if (bvid.isBlank() || destroyed.get()) return
        if (resetPlayback) {
            resetPlaybackForNewRequest()
            pendingHistoryResumeMs = 0L
            historyResumeApplied = true
        }
        val generation = ++detailRequestGeneration
        setPlayerStatus("正在加载视频详情…")
        val accountId = sessions.activeAccountId()
        val detailRequestedAt = SystemClock.elapsedRealtime()
        AppDiagnostics.log("DETAIL", "load detail submitted bvid=$bvid cid=$requestedCid generation=$generation")
        io.execute {
            val result = runCatching { repository.loadDetail(bvid, accountId) }
            AppDiagnostics.log(
                "DETAIL",
                "load detail finished elapsedMs=${SystemClock.elapsedRealtime() - detailRequestedAt} " +
                    "success=${result.isSuccess} generation=$generation",
                result.exceptionOrNull()
            )
            main.post {
                if (!canUpdateUi() || generation != detailRequestGeneration) return@post
                result.onSuccess { video ->
                    val requestedPageExists = requestedCid > 0L &&
                        (video.pages.isEmpty() || video.pages.any { it.cid == requestedCid })
                    selectedCid = if (requestedPageExists) requestedCid
                    else video.pages.firstOrNull()?.cid ?: requestedCid
                    detail = video
                    intent.putExtra("bvid", video.bvid)
                    intent.putExtra("cid", selectedCid)
                    playerView.setTitle(video.title)
                    videoTags = emptyList()
                    relatedVideos = emptyList()
                    extrasLoadedAid = 0L
                    tagsLoadedCid = 0L
                    relatedLoadedAid = 0L
                    ownerStats = VideoOwnerStats()
                    ownerRelation = VideoOwnerRelation()
                    relationState = VideoRelationState()
                    actionBusy = false
                    introExpanded = false
                    commentsLoading = false
                    renderDetail(video)
                    loadStream()
                    loadDetailExtras(video)
                    loadRelatedVideos(video)
                    AppDiagnostics.log(
                        "DETAIL",
                        "rendered bvid=${video.bvid} aid=${video.aid} cid=$selectedCid " +
                            "seasonSections=${video.ugcSeason?.sections?.size ?: 0}",
                    )
                }.onFailure {
                    setPlayerStatus("视频详情加载失败：${it.message}")
                    toast(it.message ?: "视频详情加载失败")
                    if (resetPlayback && detail != null) {
                        // The old detail object remains intact until the new
                        // BV is loaded. Restore its stream if the switch fails.
                        loadStream()
                    }
                    AppDiagnostics.log("DETAIL", "detail load failed bvid=$bvid generation=$generation", it)
                }
            }
        }
    }

    /**
     * PiliPlus keeps the video header pinned at its full height while playback
     * is active. When paused, the header may collapse to the 56dp toolbar extent.
     */
    private fun updatePlayerPlaybackPinning(isPlaying: Boolean) {
        val wasPlaying = playerIsPlaying
        playerIsPlaying = isPlaying
        if (!::playerContainer.isInitialized || fullscreen) return

        val params = playerContainer.layoutParams as? AppBarLayout.LayoutParams ?: return
        val wantedFlags = if (isPlaying) {
            0
        } else {
            AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or
                AppBarLayout.LayoutParams.SCROLL_FLAG_EXIT_UNTIL_COLLAPSED
        }
        if (params.scrollFlags != wantedFlags) {
            params.scrollFlags = wantedFlags
            playerContainer.layoutParams = params
        }

        // Original VideoDetailView jumps its outer nested scroll position to zero
        // when playback begins, so the pinned player is restored before staying put.
        if (isPlaying && !wasPlaying) {
            appBarLayout.setExpanded(true, false)
            val activePage = if (selectedDetailTab == 1) commentsScrollView else introScrollView
            activePage.post { activePage.scrollTo(0, 0) }
        }
    }

    /** Called by the detail-page switch; the player bridge propagates this to Flutter. */
    private fun setDanmakuEnabled(enabled: Boolean) {
        danmakuEnabled = enabled
        if (::playerSettingsStore.isInitialized) playerSettingsStore.danmakuEnabled = enabled
        if (::playerView.isInitialized) playerView.setDanmakuEnabled(enabled)
        updateDanmakuToggleButton()
    }

    /** Called when the Flutter player's own switch has already changed player state. */
    private fun syncDanmakuEnabledFromPlayer(enabled: Boolean) {
        danmakuEnabled = enabled
        if (::playerSettingsStore.isInitialized) playerSettingsStore.danmakuEnabled = enabled
        updateDanmakuToggleButton()
    }

    private fun selectableItemBackgroundBorderless(): android.graphics.drawable.Drawable? {
        val attributes = obtainStyledAttributes(
            intArrayOf(android.R.attr.selectableItemBackgroundBorderless),
        )
        return attributes.getDrawable(0).also { attributes.recycle() }
    }

    private fun configurePlayerHeader(video: VideoDetail) {
        val page = video.pages.firstOrNull { it.cid == selectedCid } ?: video.pages.firstOrNull()
        if (page != null && page.width > 0 && page.height > 0) {
            updatePlayerHeaderDimensions(page.width, page.height)
        }
    }

    private fun updatePlayerHeaderDimensions(videoWidth: Int, videoHeight: Int) {
        if (videoWidth <= 0 || videoHeight <= 0) return
        val density = resources.displayMetrics.density
        val widthDp = resources.displayMetrics.widthPixels / density
        val heightDp = resources.displayMetrics.heightPixels / density
        val shortSideDp = minOf(widthDp, heightDp)
        val longSideDp = maxOf(widthDp, heightDp)
        val isVerticalVideo = videoHeight > videoWidth
        val targetHeightDp = if (isVerticalVideo) {
            maxOf((longSideDp * 0.65f).toInt(), shortSideDp.toInt())
        } else {
            (shortSideDp * 9f / 16f).toInt()
        }
        val targetHeight = dp(targetHeightDp)
        val changed = normalPlayerHeight != targetHeight
        normalPlayerHeight = targetHeight
        if (!fullscreen && ::playerContainer.isInitialized) {
            val params = playerContainer.layoutParams as? AppBarLayout.LayoutParams
            if (params != null && params.height != targetHeight) {
                params.height = targetHeight
                params.scrollFlags = if (playerIsPlaying) 0 else (
                    AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or
                        AppBarLayout.LayoutParams.SCROLL_FLAG_EXIT_UNTIL_COLLAPSED
                    )
                playerContainer.layoutParams = params
                if (changed) appBarLayout.setExpanded(true, false)
                playerContainer.requestLayout()
            }
        }
    }

    private fun renderDetail(video: VideoDetail) {
        content.removeAllViews()
        configurePlayerHeader(video)

        // Original PiliPlus UGC panel order: uploader, title/stat/expanded
        // details, action strip, part selector, and then the related-video grid.
        val ownerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val avatar = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0xff555555.toInt())
            }
            clipToOutline = true
        }
        ownerRow.addView(avatar, LinearLayout.LayoutParams(dp(35), dp(35)))
        if (video.ownerFace.isNotBlank()) NativeImageLoader.get(this).load(video.ownerFace, avatar, dp(35))

        val ownerText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), 0, dp(8), 0)
        }
        ownerText.addView(label(video.ownerName.ifBlank { "UP主" }, 13f, false))
        val ownerMeta = label(
            listOfNotNull(
                ownerStats.followerCount.takeIf { it > 0L }?.let { "${compact(it)}粉丝" },
                ownerStats.archiveCount.takeIf { it > 0L }?.let { "${compact(it)}视频" },
            ).joinToString("  ").ifBlank { "UP主" },
            11f,
            false,
            secondaryColor(),
        )
        ownerMetaView = ownerMeta
        ownerText.addView(ownerMeta)
        ownerRow.addView(ownerText, LinearLayout.LayoutParams(0, dp(44), 1f))
        ownerRow.isClickable = true
        ownerRow.isFocusable = true
        ownerRow.setOnClickListener {
            if (video.ownerMid > 0L) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://space.bilibili.com/${video.ownerMid}")))
            }
        }

        val follow = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 13f
            minimumHeight = dp(32)
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { toggleFollow(video) }
        }
        followButton = follow
        updateFollowButton()
        ownerRow.addView(follow)
        content.addView(ownerRow)

        val titlePrefix = when {
            video.isUpowerExclusive -> "[充电专属] "
            video.isSteinGate -> "[互动视频] "
            else -> ""
        }
        titleView = label(titlePrefix + video.title, 16f, false)
        titleView.maxLines = 2
        titleView.setOnClickListener { toggleIntroExpanded() }
        content.addView(titleView, margin(top = 8, bottom = 7))

        val stats = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { toggleIntroExpanded() }
        }
        stats.addView(label("${compact(video.viewCount)}播放", 12f, false, secondaryColor()))
        stats.addView(label("  ${compact(video.danmakuCount)}弹幕", 12f, false, secondaryColor()))
        stats.addView(label("  ${formatDate(video.publishTime)}", 12f, false, secondaryColor()))
        content.addView(stats)

        val detailExtras = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (introExpanded) View.VISIBLE else View.GONE
        }
        introDetailsContainer = detailExtras
        val ids = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val bvidText = label(video.bvid, 13f, false, 0xff00a1d6.toInt())
        bvidText.setOnClickListener { copyText(video.bvid) }
        val aidText = label("av${video.aid}", 13f, false, 0xff00a1d6.toInt()).apply {
            setPadding(dp(10), dp(3), 0, dp(3))
            setOnClickListener { copyText("av${video.aid}") }
        }
        ids.addView(bvidText)
        ids.addView(aidText)
        detailExtras.addView(ids, margin(top = 8))

        introView = label("暂无简介", 13f, false).apply {
            text = buildVideoDescription(video)
            movementMethod = LinkMovementMethod.getInstance()
            linksClickable = true
            highlightColor = Color.TRANSPARENT
        }
        detailExtras.addView(introView, margin(top = 7))
        tagsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        detailExtras.addView(tagsContainer, margin(top = 7))
        content.addView(detailExtras)
        renderTags()

        if (actionCountsAid != video.aid) {
            actionCountsAid = video.aid
            currentLikeCount = video.likeCount
            currentCoinCount = video.coinCount
            currentFavoriteCount = video.favoriteCount
            currentShareCount = video.shareCount
            relationState = VideoRelationState()
        }
        actionCountViews.clear()
        actionIconViews.clear()
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        }
        val actionLabels = listOf(
            "点赞" to compact(currentLikeCount),
            "点踩" to "",
            "投币" to compact(currentCoinCount),
            "收藏" to compact(currentFavoriteCount),
            "缓存" to "",
            (if (relationState.watchLater) "已添加" else "再看") to "",
            "分享" to compact(currentShareCount),
        )
        actionLabels.forEachIndexed { index, item ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                background = selectableItemBackgroundBorderless()
                setOnClickListener { onDetailAction(index, video) }
                if (index == 0) setOnLongClickListener {
                    performTriple(video)
                    true
                }
            }
            val glyph = VideoActionIconView(this, index).apply {
                setIconState(actionColor(index), isActionSelected(index))
                contentDescription = item.first
            }
            val value = label(item.second.ifBlank { item.first }, 10f, false, secondaryColor()).apply {
                gravity = Gravity.CENTER
                maxLines = 1
            }
            cell.addView(glyph, LinearLayout.LayoutParams(-1, dp(25)))
            cell.addView(value, LinearLayout.LayoutParams(-1, dp(17)))
            actionIconViews[index] = glyph
            actionCountViews[index] = value
            actions.addView(cell, LinearLayout.LayoutParams(0, dp(46), 1f))
        }
        content.addView(actions, margin(top = 5, bottom = 6))
        updateActionViews(video)

        video.ugcSeason?.let { season ->
            val seasonCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(cardColor())
                }
                setPadding(dp(9), dp(8), dp(10), dp(8))
                setOnClickListener { showSeasonEpisodes(video) }
            }
            val seasonCover = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(5).toFloat()
                    setColor(cardColor())
                }
                clipToOutline = true
            }
            seasonCard.addView(seasonCover, LinearLayout.LayoutParams(dp(54), dp(54)))
            if (season.cover.isNotBlank()) {
                NativeImageLoader.get(this).load(season.cover, seasonCover, dp(108))
            }
            val seasonText = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(6), 0)
            }
            seasonText.addView(label("合集：${season.title}", 13f, true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            val totalEpisodes = season.sections.sumOf { it.episodes.size }
            val current = findCurrentSeasonEpisode(video)
            val currentText = current?.let { "正在播放：${it.third.title}" }
                ?: "共 ${season.sections.size} 个分区 · $totalEpisodes 集"
            seasonText.addView(label(currentText, 11f, false, secondaryColor()).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(4), 0, 0)
            })
            seasonCard.addView(seasonText, LinearLayout.LayoutParams(0, dp(54), 1f))
            seasonCard.addView(label("查看  ›", 12f, false, 0xff00a1d6.toInt()))
            content.addView(seasonCard, margin(top = 2, bottom = 7))
        }

        if (video.pages.size > 1) {
            val currentPage = video.pages.firstOrNull { it.cid == selectedCid } ?: video.pages.first()
            val pageHeader = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(7), 0, dp(3))
            }
            pageHeader.addView(label("视频选集", 13f, true))
            pageHeader.addView(label(
                "正在播放：${currentPage.title}",
                11f,
                false,
                secondaryColor(),
            ).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(8), 0, dp(4), 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            pageHeader.addView(label("共${video.pages.size}集  ›", 12f, false, 0xff00a1d6.toInt()).apply {
                setOnClickListener { showAllParts(video) }
            })
            content.addView(pageHeader)

            val horizontal = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            video.pages.forEach { page ->
                val selected = page.cid == selectedCid
                val item = TextView(this).apply {
                    text = "P${page.page}  ${page.title}"
                    textSize = 12f
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(9), 0, dp(9), 0)
                    setTextColor(if (selected) 0xff00a1d6.toInt() else textColor())
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(6).toFloat()
                        setColor(if (selected) {
                            if (isNight()) 0xff173b4a.toInt() else 0xffe5f7fc.toInt()
                        } else cardColor())
                    }
                    setOnClickListener { if (!selected) selectPart(video, page.cid) }
                }
                row.addView(item, LinearLayout.LayoutParams(dp(126), dp(45)).apply {
                    rightMargin = dp(8)
                })
            }
            horizontal.addView(row)
            content.addView(horizontal, margin(bottom = 7))
            // Match the original PagePanel: wait until the strip has a measured
            // viewport, then center the currently selected P in that viewport.
            horizontal.doOnLayout {
                val selectedIndex = video.pages.indexOfFirst { it.cid == selectedCid }
                val selectedView = row.getChildAt(selectedIndex)
                if (selectedView != null && horizontal.width > 0) {
                    val targetCenter = selectedView.left + selectedView.width / 2
                    horizontal.smoothScrollTo(
                        (targetCenter - horizontal.width / 2).coerceAtLeast(0),
                        0,
                    )
                }
            }
        }

        renderCommentsSection(video)
        updateActionViews(video)
        if (relatedLoadedAid == video.aid && relatedVideos.isNotEmpty()) renderRelatedVideos(video)
    }

    private fun buildVideoDescription(video: VideoDetail): SpannableStringBuilder {
        val result = SpannableStringBuilder()
        val segments = video.descriptionSegments
        if (segments.isEmpty()) {
            appendLinkifiedDescription(result, video.description)
        } else {
            segments.forEach { segment ->
                when (segment.type) {
                    // desc_v2 type 2 is an @mention; bizId is the target MID.
                    2 -> {
                        val mention = "@${segment.rawText}"
                        val start = result.length
                        result.append(mention)
                        if (segment.bizId > 0L) {
                            result.setSpan(
                                object : ClickableSpan() {
                                    override fun onClick(widget: View) {
                                        openDescriptionMember(segment.bizId)
                                    }
                                    override fun updateDrawState(ds: TextPaint) {
                                        ds.color = 0xff00a1d6.toInt()
                                        ds.isUnderlineText = false
                                    }
                                },
                                start,
                                result.length,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                    }
                    else -> appendLinkifiedDescription(result, segment.rawText)
                }
            }
        }
        if (result.isEmpty()) result.append("暂无简介")
        return result
    }

    private fun appendLinkifiedDescription(target: SpannableStringBuilder, text: String) {
        var cursor = 0
        for (match in descriptionLinkRegex.findAll(text)) {
            val startInText = match.range.first
            if (startInText < cursor) continue
            target.append(text.substring(cursor, startInText))
            val raw = match.value
            val link = raw.trimEnd('.', ',', '!', '?', ';', ':', '，', '。', '！', '？', '；', '、', '）', ')', '】', ']')
            val spanStart = target.length
            target.append(raw)
            val spanEnd = spanStart + link.length
            if (spanEnd > spanStart) {
                target.setSpan(
                    object : ClickableSpan() {
                        override fun onClick(widget: View) {
                            openDescriptionLink(link)
                        }
                        override fun updateDrawState(ds: TextPaint) {
                            ds.color = 0xff00a1d6.toInt()
                            ds.isUnderlineText = false
                        }
                    },
                    spanStart,
                    spanEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) target.append(text.substring(cursor))
    }

    private fun openDescriptionLink(value: String) {
        when {
            value.startsWith("http://", true) || value.startsWith("https://", true) ->
                openExternalDescriptionUrl(value)
            value.startsWith("BV", true) -> {
                runCatching {
                    startActivity(
                        Intent(this, VideoDetailActivity::class.java)
                            .putExtra("bvid", value)
                    )
                }.onFailure { toast("无法打开视频：${it.message}") }
            }
            value.startsWith("av", true) ->
                openExternalDescriptionUrl("https://www.bilibili.com/video/$value")
            else -> parseDescriptionTimestamp(value)?.let { seconds ->
                playerView.seekTo(seconds * 1000L)
                toast("已跳转至 ${formatDuration(seconds.toInt())}")
            }
        }
    }

    private fun openDescriptionMember(mid: Long) {
        openExternalDescriptionUrl("https://space.bilibili.com/$mid")
    }

    private fun openExternalDescriptionUrl(value: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(value)))
        }.onFailure { toast("没有可用应用打开此链接") }
    }

    private fun parseDescriptionTimestamp(value: String): Long? {
        val parts = value.replace('：', ':').split(':')
        if (parts.size !in 2..3) return null
        val numbers = parts.map { it.toLongOrNull() ?: return null }
        if (numbers.last() !in 0L..59L) return null
        if (numbers.size == 3 && numbers[1] !in 0L..59L) return null
        return if (numbers.size == 2) {
            numbers[0] * 60L + numbers[1]
        } else {
            numbers[0] * 3600L + numbers[1] * 60L + numbers[2]
        }
    }

    private fun toggleIntroExpanded() {
        introExpanded = !introExpanded
        if (::titleView.isInitialized) titleView.maxLines = if (introExpanded) Int.MAX_VALUE else 2
        introDetailsContainer?.visibility = if (introExpanded) View.VISIBLE else View.GONE
    }

    private fun loadDetailExtras(video: VideoDetail, forceRelation: Boolean = false) {
        val loadRelation = forceRelation || extrasLoadedAid != video.aid
        val loadTags = tagsLoadedCid != selectedCid
        if (!loadRelation && !loadTags) return
        if (loadRelation) extrasLoadedAid = video.aid
        if (loadTags) tagsLoadedCid = selectedCid
        val accountId = sessions.activeAccountId()
        val cid = selectedCid
        io.execute {
            val relation = if (loadRelation) {
                runCatching { actionRepository.loadRelationState(video.aid, video.bvid, accountId) }
            } else null
            val stats = if (loadRelation && video.ownerMid > 0L) {
                runCatching { repository.loadOwnerStats(video.ownerMid, accountId) }
            } else null
            val follow = if (loadRelation && !accountId.isNullOrBlank() && video.ownerMid > 0L) {
                runCatching { repository.loadOwnerRelation(video.ownerMid, accountId) }
            } else null
            val tags = if (loadTags) runCatching {
                repository.loadVideoTags(video.bvid, cid, accountId)
            } else null
            main.post {
                if (!canUpdateUi() || detail?.aid != video.aid) return@post
                if (loadRelation) {
                    relation?.onSuccess { relationState = it }
                    stats?.onSuccess { ownerStats = it }
                    follow?.onSuccess { ownerRelation = it }
                    updateFollowButton()
                    updateActionViews(video)
                    ownerMetaView?.text = listOfNotNull(
                        ownerStats.followerCount.takeIf { it > 0L }?.let { "${compact(it)}粉丝" },
                        ownerStats.archiveCount.takeIf { it > 0L }?.let { "${compact(it)}视频" },
                    ).joinToString("  ").ifBlank { "UP主" }
                }
                if (loadTags && selectedCid == cid) {
                    tags?.onSuccess { videoTags = it }
                    renderTags()
                }
            }
        }
    }

    private fun renderTags() {
        if (!::tagsContainer.isInitialized) return
        tagsContainer.removeAllViews()
        if (videoTags.isEmpty()) {
            tagsContainer.visibility = View.GONE
            return
        }
        tagsContainer.visibility = View.VISIBLE
        val maxRowWidth = resources.displayMetrics.widthPixels - dp(24)
        var row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        var rowWidth = 0
        videoTags.forEach { tag ->
            val chip = TextView(this).apply {
                text = tag.name
                textSize = 12f
                setTextColor(0xff00a1d6.toInt())
                setPadding(dp(7), dp(4), dp(7), dp(4))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(if (isNight()) 0xff353d41.toInt() else 0xfff1f4f6.toInt())
                }
                setOnClickListener {
                    startActivity(Intent(this@VideoDetailActivity, SearchActivity::class.java)
                        .putExtra("keyword", tag.name))
                }
            }
            chip.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            val width = chip.measuredWidth + dp(8)
            if (row.childCount > 0 && rowWidth + width > maxRowWidth) {
                tagsContainer.addView(row, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                rowWidth = 0
            }
            row.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(8); bottomMargin = dp(7) })
            rowWidth += width
        }
        if (row.childCount > 0) {
            tagsContainer.addView(row, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun loadRelatedVideos(video: VideoDetail) {
        if (relatedLoadedAid == video.aid) return
        relatedLoadedAid = video.aid
        val accountId = sessions.activeAccountId()
        io.execute {
            val result = runCatching { repository.loadRelatedVideos(video.bvid, accountId) }
            main.post {
                if (!canUpdateUi() || detail?.aid != video.aid) return@post
                result.onSuccess { items ->
                    relatedVideos = items
                    renderRelatedVideos(video)
                }.onFailure {
                    if (detail?.aid == video.aid) relatedLoadedAid = 0L
                    AppDiagnostics.log("DETAIL_RELATED", "related list failed aid=${video.aid}", it)
                }
            }
        }
    }

    private fun renderRelatedVideos(video: VideoDetail) {
        if (relatedVideos.isEmpty()) return
        content.addView(sectionTitle("相关视频").apply {
            setPadding(0, dp(12), 0, dp(6))
        })
        // Match PiliPlus VideoCardH: one vertical list, 160x100 cover on the left,
        // and title / uploader / stats on the right.
        relatedVideos.take(12).forEach { item ->
            val openVideo = {
                startActivity(Intent(this@VideoDetailActivity, VideoDetailActivity::class.java).apply {
                    putExtra("bvid", item.bvid)
                    putExtra("aid", item.aid)
                    putExtra("cid", item.cid)
                    putExtra("cover", item.cover)
                })
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                isClickable = true
                isFocusable = true
                setOnClickListener { openVideo() }
                setPadding(0, dp(5), 0, dp(5))
            }
            val coverFrame = FrameLayout(this)
            val cover = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(cardColor())
                }
                clipToOutline = true
            }
            coverFrame.addView(cover, FrameLayout.LayoutParams(-1, -1))
            NativeImageLoader.get(this).load(item.cover, cover, dp(160))
            val duration = item.durationSeconds.coerceAtLeast(0)
            val durationLabel = if (duration >= 3600) {
                String.format(Locale.US, "%d:%02d:%02d", duration / 3600, (duration % 3600) / 60, duration % 60)
            } else {
                String.format(Locale.US, "%d:%02d", duration / 60, duration % 60)
            }
            TextView(this).apply {
                text = durationLabel
                textSize = 10f
                setTextColor(Color.WHITE)
                setPadding(dp(4), dp(2), dp(4), dp(2))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(3).toFloat()
                    setColor(0xaa000000.toInt())
                }
                coverFrame.addView(
                    this,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM or Gravity.END,
                    ).apply {
                        rightMargin = dp(5)
                        bottomMargin = dp(5)
                    },
                )
            }
            row.addView(coverFrame, LinearLayout.LayoutParams(dp(160), dp(100)))

            val details = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, 0, 0)
            }
            details.addView(label(item.title, 13f, false).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            details.addView(label(
                item.ownerName.ifBlank { "UP主" },
                11f,
                false,
                secondaryColor(),
            ).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            details.addView(label(
                "${compact(item.viewCount)}播放",
                10f,
                false,
                secondaryColor(),
            ).apply {
                maxLines = 1
            }, margin(top = 3))
            row.addView(details, LinearLayout.LayoutParams(0, dp(100), 1f))
            content.addView(row, margin(bottom = 2))
        }
    }

    private fun updateFollowButton() {
        val button = followButton ?: return
        val following = ownerRelation.attribute != 0
        button.text = when (ownerRelation.attribute) {
            1 -> "悄悄关注"
            2 -> "已关注"
            4, 6 -> "已互关"
            128 -> "已拉黑"
            -10 -> "特别关注"
            else -> "关注"
        }
        button.isEnabled = !actionBusy && ownerRelation.attribute != 128
        button.setTextColor(if (following) secondaryColor() else Color.WHITE)
        button.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(if (following) cardColor() else 0xff00a1d6.toInt())
        }
    }

    private fun isActionSelected(index: Int): Boolean = when (index) {
        0 -> relationState.liked
        1 -> relationState.disliked
        2 -> relationState.coinCount > 0
        3 -> relationState.favorited
        5 -> relationState.watchLater
        else -> false
    }

    private fun actionColor(index: Int): Int {
        val selected = when (index) {
            0 -> relationState.liked
            1 -> relationState.disliked
            2 -> relationState.coinCount > 0
            3 -> relationState.favorited
            5 -> relationState.watchLater
            else -> false
        }
        return if (selected) 0xff00a1d6.toInt() else textColor()
    }

    private fun updateActionViews(video: VideoDetail) {
        actionIconViews.forEach { (index, icon) ->
            icon.setIconState(actionColor(index), isActionSelected(index))
        }
        actionCountViews[0]?.text = compact(currentLikeCount)
        actionCountViews[1]?.text = if (relationState.disliked) "已点踩" else "点踩"
        actionCountViews[2]?.text = compact(currentCoinCount)
        actionCountViews[3]?.text = compact(currentFavoriteCount)
        actionCountViews[4]?.text = "缓存"
        actionCountViews[5]?.text = if (relationState.watchLater) "已添加" else "再看"
        actionCountViews[6]?.text = compact(currentShareCount)
        updateFollowButton()
    }

    private fun onDetailAction(index: Int, video: VideoDetail) {
        when (index) {
            0 -> toggleLike(video)
            1 -> toggleDislike(video)
            2 -> showCoinDialog(video)
            3 -> showFavoriteFoldersDialog(video)
            4 -> toast("缓存面板正在迁移")
            5 -> toggleWatchLater(video)
            6 -> showShareDialog(video)
        }
    }

    private fun performDetailAction(
        name: String,
        operation: () -> Unit,
        onSuccess: () -> Unit,
    ) {
        if (actionBusy) return
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            toast("请先登录 Bilibili 账号")
            return
        }
        val currentDetail = detail ?: return
        actionBusy = true
        updateActionViews(currentDetail)
        io.execute {
            val result = runCatching { operation() }
            main.post {
                if (!canUpdateUi()) return@post
                actionBusy = false
                result.onSuccess {
                    onSuccess()
                    toast(name)
                }.onFailure {
                    toast(it.message ?: "${name}失败")
                    AppDiagnostics.log("DETAIL_ACTION", "$name failed", it)
                }
                detail?.let(::updateActionViews)
            }
        }
    }

    private fun toggleLike(video: VideoDetail) {
        val next = !relationState.liked
        performDetailAction(if (next) "点赞成功" else "已取消点赞", {
            actionRepository.toggleLike(video.aid, next, sessions.activeAccountId())
        }) {
            currentLikeCount = (currentLikeCount + if (next) 1 else -1).coerceAtLeast(0)
            relationState = relationState.copy(
                liked = next,
                disliked = if (next) false else relationState.disliked,
            )
        }
    }

    private fun toggleDislike(video: VideoDetail) {
        val next = !relationState.disliked
        val wasLiked = relationState.liked
        performDetailAction(if (next) "点踩成功" else "已取消点踩", {
            actionRepository.toggleDislike(video.aid, next, sessions.activeAccountId())
        }) {
            relationState = relationState.copy(
                disliked = next,
                liked = if (next) false else relationState.liked,
            )
            if (next && wasLiked) currentLikeCount = (currentLikeCount - 1).coerceAtLeast(0)
        }
    }

    private fun showCoinDialog(video: VideoDetail) {
        val remaining = (2 - relationState.coinCount).coerceIn(0, 2)
        if (remaining <= 0) {
            toast("这个视频已经投满两枚硬币")
            return
        }
        val options = if (remaining == 1) arrayOf("投 1 枚硬币") else
            arrayOf("投 1 枚硬币", "投 2 枚硬币")
        AlertDialog.Builder(this)
            .setTitle("投币")
            .setItems(options) { _, which ->
                val count = which + 1
                performDetailAction("投币成功", {
                    actionRepository.addCoin(video.aid, count, false, sessions.activeAccountId())
                }) {
                    currentCoinCount += count
                    relationState = relationState.copy(
                        coinCount = (relationState.coinCount + count).coerceAtMost(2)
                    )
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun performTriple(video: VideoDetail) {
        val previous = relationState
        performDetailAction("一键三连成功", {
            actionRepository.triple(video.aid, video.bvid, sessions.activeAccountId())
        }) {
            if (!previous.liked) currentLikeCount++
            if (previous.coinCount < 2) currentCoinCount += (2 - previous.coinCount)
            if (!previous.favorited) currentFavoriteCount++
            relationState = relationState.copy(
                liked = true,
                disliked = false,
                coinCount = 2,
                favorited = true,
            )
            extrasLoadedAid = 0L
            loadDetailExtras(video, forceRelation = true)
        }
    }

    private fun showFavoriteFoldersDialog(video: VideoDetail) {
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            toast("请先登录 Bilibili 账号")
            return
        }
        if (actionBusy) return
        actionBusy = true
        updateActionViews(video)
        io.execute {
            val result = runCatching {
                actionRepository.loadFavoriteFoldersForVideo(video.aid, accountId)
            }
            main.post {
                if (!canUpdateUi()) return@post
                actionBusy = false
                val folders = result.getOrElse {
                    toast(it.message ?: "收藏夹加载失败")
                    return@post
                }
                if (folders.isEmpty()) {
                    toast("没有可用的收藏夹")
                    updateActionViews(video)
                    return@post
                }
                val selected = BooleanArray(folders.size) { folders[it].favoriteState == 1 }
                AlertDialog.Builder(this)
                    .setTitle("收藏到文件夹")
                    .setMultiChoiceItems(
                        folders.map { it.title }.toTypedArray(),
                        selected,
                    ) { _, which, checked -> selected[which] = checked }
                    .setPositiveButton("保存") { _, _ ->
                        val addIds = folders.indices.filter { selected[it] && ! (folders[it].favoriteState == 1) }
                            .map { folders[it].id }
                        val removeIds = folders.indices.filter { !selected[it] && folders[it].favoriteState == 1 }
                            .map { folders[it].id }
                        if (addIds.isEmpty() && removeIds.isEmpty()) return@setPositiveButton
                        val wasFavorite = folders.any { it.favoriteState == 1 }
                        val willFavorite = selected.any { it }
                        performDetailAction("收藏状态已更新", {
                            actionRepository.updateFavoriteFolders(
                                video.aid,
                                addIds,
                                removeIds,
                                accountId,
                            )
                        }) {
                            if (wasFavorite != willFavorite) {
                                currentFavoriteCount = (
                                    currentFavoriteCount + if (willFavorite) 1 else -1
                                ).coerceAtLeast(0)
                            }
                            relationState = relationState.copy(favorited = willFavorite)
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }
    }

    private fun toggleWatchLater(video: VideoDetail) {
        val wasAdded = relationState.watchLater
        performDetailAction(if (wasAdded) "已移出稍后再看" else "已加入稍后再看", {
            actionRepository.toggleWatchLater(
                video.aid,
                video.bvid,
                wasAdded,
                sessions.activeAccountId(),
            )
        }) {
            relationState = relationState.copy(watchLater = !wasAdded)
        }
    }

    private fun toggleFollow(video: VideoDetail) {
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            toast("请先登录 Bilibili 账号")
            return
        }
        val isFollowing = ownerRelation.attribute != 0
        performDetailAction(if (isFollowing) "已取消关注" else "关注成功", {
            actionRepository.toggleFollow(video.ownerMid, isFollowing, accountId)
        }) {
            ownerRelation = ownerRelation.copy(attribute = if (isFollowing) 0 else 2)
        }
    }

    private fun showShareDialog(video: VideoDetail) {
        val partIndex = video.pages.indexOfFirst { it.cid == selectedCid }
        val videoUrl = buildString {
            append("https://www.bilibili.com/video/")
            append(video.bvid)
            if (partIndex > 0) append("/?p=${partIndex + 1}")
        }
        AlertDialog.Builder(this)
            .setTitle("分享视频")
            .setItems(arrayOf("复制链接", "分享…", "打开网页版")) { _, which ->
                when (which) {
                    0 -> copyText(videoUrl)
                    1 -> {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "${video.title}\n$videoUrl")
                        }
                        startActivity(Intent.createChooser(send, "分享视频"))
                    }
                    2 -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(videoUrl)))
                }
            }
            .show()
    }

    private fun findCurrentSeasonEpisode(video: VideoDetail): Triple<Int, Int, VideoSeasonEpisode>? {
        val season = video.ugcSeason ?: return null
        season.sections.forEachIndexed { sectionIndex, section ->
            section.episodes.forEachIndexed { episodeIndex, episode ->
                if (isCurrentSeasonEpisode(video, episode)) {
                    return Triple(sectionIndex, episodeIndex, episode)
                }
            }
        }
        return null
    }

    private fun isCurrentSeasonEpisode(video: VideoDetail, episode: VideoSeasonEpisode): Boolean {
        val sameVideo = episode.bvid.isNotBlank() && episode.bvid.equals(video.bvid, true)
        val sameAid = episode.aid > 0L && episode.aid == video.aid
        return (sameVideo || sameAid) &&
            (episode.cid == selectedCid || episode.pages.any { it.cid == selectedCid })
    }

    private fun showSeasonEpisodes(video: VideoDetail) {
        val season = video.ugcSeason ?: return
        if (season.sections.isEmpty()) return
        val current = findCurrentSeasonEpisode(video)
        var selectedSection = current?.first ?: 0
        var selectedEpisodeView: View? = null
        val dialog = BottomSheetDialog(this)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor())
            setPadding(dp(16), dp(10), dp(16), dp(12))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(label("合集：${season.title}", 16f, true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        heading.addView(label(
            "${season.sections.size} 个分区 · ${season.sections.sumOf { it.episodes.size }} 集",
            11f, false, secondaryColor(),
        ).apply { setPadding(0, dp(3), 0, 0) })
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        val jumpCurrent = label("跳至当前", 12f, false, 0xff00a1d6.toInt()).apply {
            setPadding(dp(10), dp(8), 0, dp(8))
        }
        header.addView(jumpCurrent)
        sheet.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val sectionScroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val sectionTabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sectionScroller.addView(sectionTabs)
        sheet.addView(sectionScroller, LinearLayout.LayoutParams(-1, dp(42)))
        sheet.addView(View(this).apply {
            setBackgroundColor(if (isNight()) 0xff454545.toInt() else 0xffe5e5e5.toInt())
        }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(3) })

        val episodeScroll = android.widget.ScrollView(this).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val episodeColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        episodeScroll.addView(episodeColumn, ViewGroup.LayoutParams(-1, -2))
        sheet.addView(episodeScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(5) })

        fun renderEpisodes(sectionIndex: Int, focusCurrent: Boolean) {
            selectedSection = sectionIndex.coerceIn(season.sections.indices)
            sectionTabs.removeAllViews()
            season.sections.forEachIndexed { index, section ->
                val selected = index == selectedSection
                val tab = TextView(this).apply {
                    text = section.title
                    textSize = 12f
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    setTextColor(if (selected) 0xff00a1d6.toInt() else secondaryColor())
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(7).toFloat()
                        setColor(if (selected) {
                            if (isNight()) 0xff173b4a.toInt() else 0xffe5f7fc.toInt()
                        } else Color.TRANSPARENT)
                    }
                    setOnClickListener { renderEpisodes(index, false) }
                }
                sectionTabs.addView(tab, LinearLayout.LayoutParams(-2, dp(36)).apply {
                    rightMargin = dp(7)
                })
            }

            episodeColumn.removeAllViews()
            selectedEpisodeView = null
            season.sections[selectedSection].episodes.forEachIndexed { episodeIndex, episode ->
                val currentItem = isCurrentSeasonEpisode(video, episode)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(7), dp(7), dp(7), dp(7))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(8).toFloat()
                        setColor(if (currentItem) {
                            if (isNight()) 0xff173b4a.toInt() else 0xffe5f7fc.toInt()
                        } else Color.TRANSPARENT)
                    }
                }
                val coverFrame = FrameLayout(this)
                val cover = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(6).toFloat()
                        setColor(cardColor())
                    }
                    clipToOutline = true
                }
                coverFrame.addView(cover, FrameLayout.LayoutParams(-1, -1))
                val coverUrl = episode.cover.ifBlank { season.cover }
                if (coverUrl.isNotBlank()) NativeImageLoader.get(this).load(coverUrl, cover, dp(112))
                val number = TextView(this).apply {
                    text = (episodeIndex + 1).toString()
                    textSize = 10f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    setPadding(dp(4), dp(1), dp(4), dp(1))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(4).toFloat()
                        setColor(0xaa000000.toInt())
                    }
                }
                coverFrame.addView(number, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                    setMargins(0, dp(4), dp(4), 0)
                })
                row.addView(coverFrame, LinearLayout.LayoutParams(dp(108), dp(66)).apply { marginEnd = dp(10) })

                val details = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                details.addView(label(
                    episode.title, 13f, currentItem,
                    if (currentItem) 0xff00a1d6.toInt() else textColor(),
                ).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                val meta = buildList {
                    add(formatDuration(episode.durationSeconds))
                    if (episode.viewCount > 0L) add("${compact(episode.viewCount)}播放")
                    if (episode.danmakuCount > 0L) add("${compact(episode.danmakuCount)}弹幕")
                    if (episode.badge.isNotBlank()) add(episode.badge)
                    if (currentItem) add("正在播放")
                }.joinToString(" · ")
                details.addView(label(meta, 10f, false, secondaryColor()).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, dp(4), 0, 0)
                })
                if (episode.pages.size > 1) {
                    val pageScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                    val pageRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    episode.pages.forEach { page ->
                        val sameEpisodeVideo = episode.bvid.equals(video.bvid, true) ||
                            (episode.aid > 0L && episode.aid == video.aid)
                        val pageSelected = currentItem && sameEpisodeVideo && page.cid == selectedCid
                        pageRow.addView(TextView(this).apply {
                            text = "P${page.page}"
                            textSize = 10f
                            gravity = Gravity.CENTER
                            setPadding(dp(7), dp(3), dp(7), dp(3))
                            setTextColor(if (pageSelected) 0xff00a1d6.toInt() else secondaryColor())
                            background = android.graphics.drawable.GradientDrawable().apply {
                                cornerRadius = dp(5).toFloat()
                                setColor(if (pageSelected) cardColor() else Color.TRANSPARENT)
                            }
                            setOnClickListener {
                                dialog.dismiss()
                                selectSeasonEpisode(video, episode.copy(
                                    cid = page.cid,
                                    title = "${episode.title} · ${page.title}",
                                ))
                            }
                        }, LinearLayout.LayoutParams(-2, dp(26)).apply {
                            rightMargin = dp(5)
                            topMargin = dp(4)
                        })
                    }
                    pageScroll.addView(pageRow)
                    details.addView(pageScroll)
                }
                row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                row.setOnClickListener {
                    dialog.dismiss()
                    if (!currentItem) selectSeasonEpisode(video, episode)
                }
                episodeColumn.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(3) })
                if (currentItem) selectedEpisodeView = row
            }
            if (focusCurrent) {
                episodeScroll.post { selectedEpisodeView?.let { episodeScroll.smoothScrollTo(0, it.top) } }
            } else {
                episodeScroll.scrollTo(0, 0)
            }
        }

        jumpCurrent.setOnClickListener {
            val match = findCurrentSeasonEpisode(video) ?: return@setOnClickListener
            renderEpisodes(match.first, true)
        }
        renderEpisodes(selectedSection, true)
        dialog.setContentView(sheet)
        dialog.setOnShowListener {
            val maxHeight = (resources.displayMetrics.heightPixels * 0.82f).toInt()
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { bottom ->
                bottom.layoutParams = bottom.layoutParams.apply { height = maxHeight }
            }
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dialog.behavior.skipCollapsed = true
        }
        dialog.show()
    }

    private fun selectSeasonEpisode(video: VideoDetail, episode: VideoSeasonEpisode) {
        val targetBvid = episode.bvid.ifBlank {
            if (episode.aid == video.aid) video.bvid else ""
        }
        if (targetBvid.isBlank()) {
            toast("该合集视频缺少 BV 号，暂时无法切换")
            return
        }
        val targetCid = episode.cid.takeIf { it > 0L } ?: episode.pages.firstOrNull()?.cid ?: 0L
        if (targetCid <= 0L) {
            toast("该合集视频缺少 CID")
            return
        }
        if (targetBvid.equals(video.bvid, true) && video.pages.any { it.cid == targetCid }) {
            selectPart(video, targetCid)
        } else {
            loadVideoDetail(targetBvid, targetCid, resetPlayback = true)
        }
    }

    private fun selectPart(video: VideoDetail, cid: Long) {
        if (cid <= 0L || cid == selectedCid) return
        flushHistoryProgress()
        selectedCid = cid
        resetPlaybackForNewRequest()
        renderDetail(video)
        loadStream()
        loadDetailExtras(video)
    }

    private fun showAllParts(video: VideoDetail) {
        if (video.pages.isEmpty()) return
        val selectedIndex = video.pages.indexOfFirst { it.cid == selectedCid }.coerceAtLeast(0)
        val dialog = BottomSheetDialog(this)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor())
            setPadding(dp(16), dp(10), dp(16), dp(12))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        titleColumn.addView(label("视频选集", 16f, true))
        titleColumn.addView(
            label("共 ${video.pages.size} P · 当前 P${video.pages[selectedIndex].page}", 11f, false, secondaryColor())
                .apply { setPadding(0, dp(3), 0, 0) }
        )
        header.addView(titleColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(label("跳至当前", 12f, false, 0xff00a1d6.toInt()).apply {
            setPadding(dp(10), dp(8), dp(2), dp(8))
            setOnClickListener {
                (header.getTag() as? RecyclerView)?.smoothScrollToPosition(selectedIndex)
            }
        })
        sheet.addView(header, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })
        val divider = View(this).apply { setBackgroundColor(if (isNight()) 0xff454545.toInt() else 0xffe5e5e5.toInt()) }
        sheet.addView(divider, LinearLayout.LayoutParams(-1, dp(1)))
        val list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@VideoDetailActivity)
            overScrollMode = View.OVER_SCROLL_NEVER
            itemAnimator = null
            setHasFixedSize(true)
            adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount(): Int = video.pages.size

                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                    val row = LinearLayout(parent.context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(8), dp(7), dp(8), dp(7))
                        isClickable = true
                        isFocusable = true
                        background = selectableItemBackgroundBorderless()
                    }
                    return object : RecyclerView.ViewHolder(row) {}
                }

                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                    val page = video.pages[position]
                    val selected = page.cid == selectedCid
                    val row = holder.itemView as LinearLayout
                    row.removeAllViews()
                    row.background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(8).toFloat()
                        setColor(
                            if (selected) {
                                if (isNight()) 0xff173b4a.toInt() else 0xffe5f7fc.toInt()
                            } else Color.TRANSPARENT
                        )
                    }
                    val coverFrame = FrameLayout(this@VideoDetailActivity).apply {
                        background = android.graphics.drawable.GradientDrawable().apply {
                            cornerRadius = dp(6).toFloat()
                            setColor(cardColor())
                        }
                        clipToOutline = true
                    }
                    val cover = ImageView(this@VideoDetailActivity).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    coverFrame.addView(cover, FrameLayout.LayoutParams(-1, -1))
                    val pageCover = page.firstFrame.ifBlank { video.cover }
                    if (pageCover.isNotBlank()) {
                        NativeImageLoader.get(this@VideoDetailActivity).load(pageCover, cover, dp(112))
                    }
                    val number = TextView(this@VideoDetailActivity).apply {
                        text = page.page.toString()
                        textSize = 10f
                        gravity = Gravity.CENTER
                        setTextColor(Color.WHITE)
                        setPadding(dp(4), dp(1), dp(4), dp(1))
                        background = android.graphics.drawable.GradientDrawable().apply {
                            cornerRadius = dp(4).toFloat()
                            setColor(0xaa000000.toInt())
                        }
                    }
                    coverFrame.addView(number, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.END,
                    ).apply { setMargins(0, dp(4), dp(4), 0) })
                    row.addView(coverFrame, LinearLayout.LayoutParams(dp(112), dp(68)).apply {
                        marginEnd = dp(11)
                    })
                    val details = LinearLayout(this@VideoDetailActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    details.addView(label(
                        page.title.ifBlank { "P${page.page}" },
                        13f,
                        selected,
                        if (selected) 0xff00a1d6.toInt() else textColor(),
                    ).apply {
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    details.addView(label(
                        "P${page.page} · ${formatDuration(page.durationSeconds)}",
                        11f,
                        false,
                        secondaryColor(),
                    ).apply { setPadding(0, dp(5), 0, 0) })
                    row.addView(details, LinearLayout.LayoutParams(0, dp(68), 1f))
                    if (selected) {
                        row.addView(label("正在播放", 10f, true, 0xff00a1d6.toInt()).apply {
                            setPadding(dp(5), 0, 0, 0)
                        })
                    }
                    row.setOnClickListener {
                        dialog.dismiss()
                        if (!selected) selectPart(video, page.cid)
                    }
                }
            }
        }
        header.setTag(list)
        sheet.addView(list, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(8)
        })
        dialog.setContentView(sheet)
        dialog.setOnShowListener {
            val maxHeight = (resources.displayMetrics.heightPixels * 0.78f).toInt()
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { bottom ->
                bottom.layoutParams = bottom.layoutParams.apply { height = maxHeight }
            }
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dialog.behavior.skipCollapsed = true
            list.scrollToPosition(selectedIndex)
        }
        dialog.show()
    }

    private fun showDanmakuComposer() {
        val video = detail ?: return
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            toast("登录后即可发送弹幕")
            return
        }
        val input = EditText(this).apply {
            hint = "发送一条弹幕（最多 100 字）"
            textSize = 15f
            setSingleLine(true)
            filters = arrayOf(android.text.InputFilter.LengthFilter(100))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("发送弹幕")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("发送", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val message = input.text?.toString()?.trim().orEmpty()
                if (message.isBlank()) {
                    input.error = "弹幕内容不能为空"
                    return@setOnClickListener
                }
                val cid = selectedCid
                val positionMs = currentPositionMs
                val sendAccountId = sessions.activeAccountId()
                dialog.dismiss()
                io.execute {
                    val result = runCatching {
                        actionRepository.sendDanmaku(
                            cid = cid,
                            bvid = video.bvid,
                            message = message,
                            progressMs = positionMs,
                            accountId = sendAccountId,
                        )
                    }
                    main.post {
                        if (!canUpdateUi()) return@post
                        result.onSuccess {
                            if (selectedCid == cid) {
                                val index = (positionMs.coerceAtLeast(0L) / 360_000L).toInt() + 1
                                val local = DanmakuItem(
                                    id = 0L,
                                    progressMs = positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                                    mode = 1,
                                    fontSize = 25,
                                    color = 0x00ffffff,
                                    text = message,
                                )
                                danmakuSegments[index] = danmakuSegments[index].orEmpty() + local
                                playerView.setDanmakuItems(
                                    danmakuSegments.values.flatten()
                                )
                            }
                            toast("弹幕发送成功")
                        }.onFailure {
                            toast(it.message ?: "弹幕发送失败")
                            AppDiagnostics.log("DETAIL_DANMAKU", "send failed cid=$cid", it)
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun updateDanmakuToggleButton() {
        if (!::danmakuToggleButton.isInitialized) return
        danmakuToggleLabel.setTextColor(
            if (danmakuEnabled) 0xff00a1d6.toInt() else secondaryColor(),
        )
        danmakuDisabledMark.visibility = if (danmakuEnabled) View.GONE else View.VISIBLE
        danmakuDisabledMark.setTextColor(secondaryColor())
        danmakuToggleButton.contentDescription = if (danmakuEnabled) "关闭弹幕" else "开启弹幕"
    }

    /**
     * Observe ViewPager2's internal RecyclerView without taking ownership of
     * touch events. One compact record is written per gesture only when the
     * app's diagnostic logging switch is enabled.
     */
    private fun installDetailPagerDiagnostics(pager: ViewPager2) {
        val recycler = pager.getChildAt(0) as? RecyclerView ?: run {
            AppDiagnostics.log("DETAIL_PAGER_INIT", "internal RecyclerView unavailable")
            return
        }
        val touchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        AppDiagnostics.log(
            "DETAIL_PAGER_INIT",
            "orientation=horizontal pages=2 touchSlop=${touchSlop} " +
                "nestedIntro=${introScrollView.isNestedScrollingEnabled} " +
                "nestedComments=${commentsScrollView.isNestedScrollingEnabled}"
        )

        var recordGesture = false
        var downX = 0f
        var downY = 0f
        var downTime = 0L
        var maxDx = 0f
        var maxDy = 0f

        recycler.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(
                rv: RecyclerView,
                event: android.view.MotionEvent,
            ): Boolean {
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        recordGesture = AppDiagnostics.isEnabled()
                        if (recordGesture) {
                            downX = event.x
                            downY = event.y
                            downTime = event.eventTime
                            maxDx = 0f
                            maxDy = 0f
                        }
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        if (recordGesture) {
                            maxDx = maxOf(maxDx, kotlin.math.abs(event.x - downX))
                            maxDy = maxOf(maxDy, kotlin.math.abs(event.y - downY))
                        }
                    }
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL -> {
                        if (recordGesture) {
                            val dx = event.x - downX
                            val dy = event.y - downY
                            val direction = when {
                                maxDx <= touchSlop && maxDy <= touchSlop -> "tap"
                                maxDx > maxDy -> "horizontal"
                                else -> "vertical"
                            }
                            AppDiagnostics.log(
                                "DETAIL_PAGER_GESTURE",
                                "direction=${direction} dx=${"%.1f".format(Locale.US, dx)} " +
                                    "dy=${"%.1f".format(Locale.US, dy)} " +
                                    "maxDx=${"%.1f".format(Locale.US, maxDx)} " +
                                    "maxDy=${"%.1f".format(Locale.US, maxDy)} " +
                                    "durationMs=${event.eventTime - downTime} " +
                                    "cancelled=${event.actionMasked == android.view.MotionEvent.ACTION_CANCEL} " +
                                    "page=${pager.currentItem} scrollState=${pager.scrollState}"
                            )
                        }
                        recordGesture = false
                    }
                }
                // Diagnostics must never intercept or consume the gesture.
                return false
            }
        })

        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                if (!AppDiagnostics.isEnabled()) return
                val state = when (newState) {
                    RecyclerView.SCROLL_STATE_IDLE -> "idle"
                    RecyclerView.SCROLL_STATE_DRAGGING -> "dragging"
                    RecyclerView.SCROLL_STATE_SETTLING -> "settling"
                    else -> "unknown"
                }
                AppDiagnostics.log(
                    "DETAIL_PAGER_STATE",
                    "state=${state} page=${pager.currentItem}"
                )
            }
        })
    }

    private fun setDetailTab(index: Int) {
        val nextTab = index.coerceIn(0, 1)
        if (!::detailPager.isInitialized) {
            selectedDetailTab = nextTab
            return
        }
        if (detailPager.currentItem != nextTab) {
            detailPager.setCurrentItem(nextTab, true)
        }
    }

    private fun applyDetailTabState(index: Int) {
        val nextTab = index.coerceIn(0, 1)
        selectedDetailTab = nextTab
        if (!::commentFab.isInitialized) return
        commentFab.visibility = if (nextTab == 1) View.VISIBLE else View.GONE
        updateDanmakuToggleButton()
        if (nextTab == 1 && comments.isEmpty() && !commentsLoading && commentsError == null) {
            detail?.let { loadComments(it, append = false) }
        }
    }

    private fun commentsTabText(): String =
        if (commentsTotalCount > 0L) "评论 ${compact(commentsTotalCount)}" else "评论"

    private fun setPlayerStatus(message: String) {
        if (!::status.isInitialized) return
        status.text = message
        status.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
    }

    private fun updateCommentsTabTitle() {
        if (!::detailTabLayout.isInitialized) return
        detailTabLayout.getTabAt(1)?.text = commentsTabText()
    }

    private fun renderCommentsSection(video: VideoDetail) {
        commentsContent.removeAllViews()
        if (commentsAid != video.aid) {
            commentsAid = video.aid
            comments.clear()
            commentsNextOffset = ""
            commentsHasMore = false
            commentsTotalCount = video.replyCount
            commentsError = null
            commentsLoading = false
        }
        val commentHeading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(4))
        }
        commentsHeader = label(
            if (commentsSortMode == 3) "按热度排序" else "按时间排序",
            13f,
            false,
            textColor(),
        )
        commentHeading.addView(commentsHeader, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        commentsSortButton = label(
            if (commentsSortMode == 3) "最热 ⇅" else "最新 ⇅",
            13f,
            false,
            secondaryColor(),
        ).apply {
            setPadding(dp(8), dp(7), dp(2), dp(7))
            setOnClickListener { toggleCommentSort(video) }
        }
        commentHeading.addView(commentsSortButton)
        updateCommentsTabTitle()
        commentsContent.addView(commentHeading)
        commentsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        commentsContent.addView(commentsContainer)
        renderCommentItems()
        if (selectedDetailTab == 1 && comments.isEmpty() &&
            !commentsLoading && commentsError == null
        ) {
            loadComments(video, append = false)
        }
    }

    private fun renderCommentItems() {
        val container = commentsContainer ?: return
        container.removeAllViews()
        if (comments.isEmpty() && commentsLoading) {
            container.addView(label("正在加载评论…", 12f, false, secondaryColor()))
            return
        }
        if (comments.isEmpty() && !commentsError.isNullOrBlank()) {
            container.addView(label(commentsError.orEmpty(), 12f, false, secondaryColor()))
            container.addView(label("点击重试", 12f, true, 0xff00a1d6.toInt()).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener { detail?.let { loadComments(it, append = false) } }
            })
            return
        }
        if (comments.isEmpty()) {
            container.addView(label("暂时没有评论", 12f, false, secondaryColor()))
        } else {
            comments.forEach { comment ->
                container.addView(commentView(comment))
            }
        }
        if (commentsLoading) {
            container.addView(label("正在加载更多评论…", 12f, false, secondaryColor()).apply {
                gravity = Gravity.CENTER
            })
        } else if (!commentsError.isNullOrBlank() && comments.isNotEmpty()) {
            container.addView(label("加载失败：点击重试", 12f, true, 0xff00a1d6.toInt()).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(12))
                setOnClickListener { detail?.let { loadComments(it, append = true) } }
            })
        } else if (commentsHasMore) {
            container.addView(label("加载更多评论", 12f, true, 0xff00a1d6.toInt()).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(12))
                setOnClickListener { detail?.let { loadComments(it, append = true) } }
            })
        }
    }

    private fun toggleCommentSort(video: VideoDetail) {
        if (commentsLoading || commentSubmitting) return
        commentsSortMode = if (commentsSortMode == 3) 2 else 3
        comments.clear()
        commentsNextOffset = ""
        commentsHasMore = false
        commentsError = null
        commentsTotalCount = video.replyCount
        commentsSortButton?.text = if (commentsSortMode == 3) "最热 ⇅" else "最新 ⇅"
        commentsHeader?.text = if (commentsSortMode == 3) "按热度排序" else "按时间排序"
        renderCommentItems()
        loadComments(video, append = false)
    }

    private fun showCommentComposer(video: VideoDetail) {
        if (commentSubmitting) return
        if (sessions.activeAccountId().isNullOrBlank()) {
            toast("请先登录 Bilibili 账号")
            return
        }
        val input = EditText(this).apply {
            hint = "发一条友善的评论…"
            textSize = 15f
            minimumHeight = dp(46)
            maxLines = 4
            setTextColor(textColor())
            setHintTextColor(secondaryColor())
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(cardColor())
                setStroke(dp(1), if (isNight()) 0xff555555.toInt() else 0xffdddddd.toInt())
            }
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("发表评论")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("发布", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val message = input.text?.toString()?.trim().orEmpty()
                if (message.isBlank()) {
                    input.error = "评论内容不能为空"
                    return@setOnClickListener
                }
                if (submitComment(video, message)) dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun submitComment(video: VideoDetail, message: String): Boolean {
        if (commentSubmitting) return false
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            toast("请先登录 Bilibili 账号")
            return false
        }
        commentSubmitting = true
        commentFab.isEnabled = false
        commentFab.alpha = 0.55f
        io.execute {
            val result = runCatching {
                actionRepository.addComment(video.aid, message, accountId)
            }
            main.post {
                if (!canUpdateUi() || detail?.aid != video.aid) return@post
                commentSubmitting = false
                commentFab.isEnabled = true
                commentFab.alpha = 1f
                result.onSuccess {
                    commentsTotalCount += 1
                    comments.clear()
                    commentsNextOffset = ""
                    commentsHasMore = false
                    commentsError = null
                    updateCommentsTabTitle()
                    toast("评论发表成功")
                    loadComments(video, append = false)
                }.onFailure {
                    toast(it.message ?: "评论发表失败")
                    AppDiagnostics.log("DETAIL_COMMENTS", "comment submission failed aid=${video.aid}", it)
                }
            }
        }
        return true
    }

    private fun loadComments(video: VideoDetail, append: Boolean) {
        if (commentsLoading) return
        if (append && !commentsHasMore) return
        commentsLoading = true
        commentsError = null
        renderCommentItems()
        val requestedOffset = if (append) commentsNextOffset else ""
        val accountId = sessions.activeAccountId()
        io.execute {
            val result = runCatching {
                repository.loadComments(
                    video.aid,
                    accountId,
                    requestedOffset,
                    ownerMid = video.ownerMid,
                    mode = commentsSortMode,
                )
            }
            main.post {
                if (!canUpdateUi() || detail?.aid != video.aid || commentsAid != video.aid) return@post
                commentsLoading = false
                result.onSuccess { page ->
                    if (!append) comments.clear()
                    comments.addAll(page.comments)
                    commentsNextOffset = page.nextOffset
                    commentsHasMore = page.hasMore
                    commentsTotalCount = page.totalCount.takeIf { it > 0L } ?: video.replyCount
                    commentsHeader?.text = if (commentsSortMode == 3) "按热度排序" else "按时间排序"
                    updateCommentsTabTitle()
                    commentsError = null
                    AppDiagnostics.log(
                        "DETAIL_COMMENTS",
                        "loaded aid=${video.aid} append=$append count=${page.comments.size} total=${commentsTotalCount} hasMore=${page.hasMore}"
                    )
                }.onFailure { error ->
                    commentsError = error.message ?: "评论加载失败"
                    AppDiagnostics.log("DETAIL_COMMENTS", "load failed aid=${video.aid}", error)
                }
                renderCommentItems()
            }
        }
    }

    /**
     * Mirrors PiliPlus ReplyItemGrpc + ReplyLayout for the main comment floor:
     * 12dp outer inset, 34dp avatar, 12dp identity gap, 10dp header/content
     * gap, 14sp body, a separate 32dp action row and an inset reply preview.
     */
    private fun commentView(comment: VideoComment): View {
        val wideLayout = resources.displayMetrics.widthPixels /
            resources.displayMetrics.density > 360f
        val contentIndent = if (wideLayout) dp(45) else 0
        val textColor = textColor()
        val secondary = secondaryColor()
        val hasReplyPreview = comment.replyCount > 0L || comment.previewReplies.isNotEmpty()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(14), 0, if (hasReplyPreview) 0 else dp(5))
            isClickable = true
            isFocusable = true
            setOnClickListener { openCommentThread(comment) }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val avatar = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(cardColor())
            }
            clipToOutline = true
        }
        header.addView(avatar, LinearLayout.LayoutParams(dp(34), dp(34)))
        if (comment.avatar.isNotBlank()) {
            NativeImageLoader.get(this).load(comment.avatar, avatar, dp(34))
        }

        val identity = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(6), 0)
        }
        val nameLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        nameLine.addView(TextView(this).apply {
            text = comment.username
            textSize = 13f
            includeFontPadding = false
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(secondary)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (comment.isUp) {
            nameLine.addView(TextView(this).apply {
                text = "UP"
                textSize = 9f
                includeFontPadding = false
                setTextColor(0xff00a1d6.toInt())
                setPadding(dp(3), dp(1), dp(3), dp(1))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(2).toFloat()
                    setStroke(dp(1), 0xff00a1d6.toInt())
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4) })
        }
        identity.addView(nameLine, LinearLayout.LayoutParams(-1, -2))
        identity.addView(TextView(this).apply {
            text = if (comment.publishTime > 0L) {
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                    .format(Date(comment.publishTime * 1000L))
            } else ""
            textSize = 11f
            includeFontPadding = false
            setTextColor(secondary)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        header.addView(
            identity,
            LinearLayout.LayoutParams(0, dp(34), 1f),
        )
        column.addView(header)

        val message = TextView(this).apply {
            text = comment.message
            textSize = 14f
            setTextColor(textColor)
            setLineSpacing(dp(7).toFloat(), 1f)
            maxLines = 6
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { openCommentThread(comment) }
        }
        column.addView(
            message,
            LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = contentIndent
                topMargin = dp(10)
            },
        )

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actions.addView(TextView(this).apply {
            text = "↩  回复"
            textSize = 12f
            includeFontPadding = false
            setTextColor(secondary)
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { openCommentThread(comment) }
        }, LinearLayout.LayoutParams(-2, dp(32)))
        actions.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        if (comment.likeCount > 0L) {
            actions.addView(TextView(this).apply {
                text = "♡  ${compact(comment.likeCount)}"
                textSize = 12f
                includeFontPadding = false
                setTextColor(secondary)
                gravity = Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(-2, dp(32)))
        }
        column.addView(
            actions,
            LinearLayout.LayoutParams(-1, dp(32)).apply {
                leftMargin = dp(38)
                topMargin = dp(4)
            },
        )

        if (hasReplyPreview) {
            val previewPanel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(6).toFloat()
                    setColor(cardColor())
                }
            }
            comment.previewReplies.take(3).forEachIndexed { index, preview ->
                val row = TextView(this).apply {
                    val content = SpannableStringBuilder()
                    val nameStart = content.length
                    content.append(preview.username)
                    content.setSpan(
                        ForegroundColorSpan(0xff00a1d6.toInt()),
                        nameStart,
                        content.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    if (preview.isUp) {
                        content.append(" · UP")
                    }
                    content.append(if (preview.parentId == preview.rootId) ": " else " ")
                    content.append(preview.message)
                    text = content
                    textSize = 14f
                    setTextColor(textColor)
                    setLineSpacing(dp(4).toFloat(), 1f)
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(
                        dp(8),
                        if (index == 0) dp(8) else dp(4),
                        dp(8),
                        dp(4),
                    )
                    setOnClickListener { openCommentThread(comment, preview.id) }
                }
                previewPanel.addView(row, LinearLayout.LayoutParams(-1, -2))
            }
            if (comment.previewReplies.size.toLong() < comment.replyCount) {
                previewPanel.addView(TextView(this).apply {
                    text = buildString {
                        if (comment.previewReplies.any { it.isUp }) append("UP主等人 ")
                        append("共${comment.replyCount}条回复")
                    }
                    textSize = 12f
                    includeFontPadding = false
                    setTextColor(0xff00a1d6.toInt())
                    setPadding(dp(8), dp(6), dp(8), dp(8))
                    setOnClickListener { openCommentThread(comment) }
                }, LinearLayout.LayoutParams(-1, -2))
            }
            column.addView(
                previewPanel,
                LinearLayout.LayoutParams(-1, -2).apply {
                    leftMargin = contentIndent
                    rightMargin = dp(6)
                    topMargin = dp(5)
                    bottomMargin = dp(12)
                },
            )
        }

        val divider = View(this).apply {
            setBackgroundColor(if (isNight()) 0x33414141 else 0x22e8e8e8)
        }
        column.addView(
            divider,
            LinearLayout.LayoutParams(-1, (resources.displayMetrics.density * 0.3f + 0.5f).toInt().coerceAtLeast(1)).apply {
                leftMargin = contentIndent
            },
        )
        return column
    }

    private fun openCommentThread(comment: VideoComment, initialReplyId: Long = 0L) {
        val video = detail ?: return
        if (replySheetContainer != null ||
            supportFragmentManager.findFragmentByTag("video_reply_bottom_sheet") != null
        ) return

        // Match MiniScaffold: the sheet is a child of the detail body viewport,
        // whose top follows the player AppBar as it collapses. Its bottom is
        // therefore always the bottom of the same viewport as tabs and pager.
        val host = detailBodyHost
        if (host.width <= 0 || host.height <= 0) {
            host.post { if (!isFinishing && replySheetContainer == null) openCommentThread(comment, initialReplyId) }
            return
        }

        val sheetContainer = ReplySheetContainer(this).apply {
            id = View.generateViewId()
            isClickable = true
            isFocusable = true
            elevation = dp(12).toFloat()
            setBackgroundColor(bgColor())
        }
        replySheetContainer = sheetContainer
        sheetContainer.onDismissRequested = {
            supportFragmentManager.findFragmentByTag("video_reply_bottom_sheet")?.let {
                supportFragmentManager.beginTransaction()
                    .remove(it)
                    .commitNowAllowingStateLoss()
            }
            if (sheetContainer.parent === host) host.removeView(sheetContainer)
            if (replySheetContainer === sheetContainer) replySheetContainer = null
        }
        host.addView(
            sheetContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        val panel = VideoReplyBottomSheet.newInstance(
            aid = video.aid,
            bvid = video.bvid,
            ownerMid = video.ownerMid,
            rootId = comment.id,
            username = comment.username,
            avatar = comment.avatar,
            message = comment.message,
            publishTime = comment.publishTime,
            replyCount = comment.replyCount,
            isUp = comment.isUp,
            likeCount = comment.likeCount,
            initialReplyId = initialReplyId,
        )
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .add(sheetContainer.id, panel, "video_reply_bottom_sheet")
            .commitNow()

        // Slide from the viewport bottom; no screen-location sampling or
        // AppBar offset listener is needed because the host itself moves.
        sheetContainer.doOnLayout {
            if (sheetContainer.parent === host && replySheetContainer === sheetContainer) {
                sheetContainer.showFromBottom()
            }
        }
    }

    private fun resetPlaybackForNewRequest() {
        // Persist the last position before the player is reset (part or quality change).
        flushHistoryProgress()
        // Prevent a delayed response for the previous P from replacing the current P.
        requestGeneration++
        currentPositionMs = 0L
        loadingStream = false
        loadingStreamCid = 0L
        activeStreamCid = 0L
        stream = null
        playbackCandidates = emptyList()
        legacyPlaybackCandidates = emptyList()
        playbackCandidateIndex = 0
        legacyPlaybackIndex = 0
        if (::playerView.isInitialized) runCatching { playerView.stop() }
    }

    private fun loadStream() {
        val video = detail ?: return
        val cid = selectedCid
        if (cid <= 0 || destroyed.get()) return
        if (danmakuCid != cid) {
            danmakuGeneration++
            danmakuCid = cid
            danmakuSegments.clear()
            attemptedDanmakuSegments.clear()
            loadingDanmakuSegments.clear()
            if (::playerView.isInitialized) playerView.setDanmakuItems(emptyList())
        }
        if (loadingStream && loadingStreamCid == cid) return
        loadingStream = true
        loadingStreamCid = cid
        val generation = ++requestGeneration
        setPlayerStatus("正在获取播放地址…")
        val accountId = AccountSessionStore(this).activeAccountId()
        val quality = selectedQuality
        val partDuration = video.pages.firstOrNull { it.cid == cid }?.durationSeconds
            ?.takeIf { it > 0 } ?: video.durationSeconds
        val queuedAt = SystemClock.elapsedRealtime()
        AppDiagnostics.log(
            "PLAYURL",
            "request queued generation=$generation bvid=${video.bvid} aid=${video.aid} cid=$cid quality=$quality expectedDuration=$partDuration"
        )
        playbackIo.execute {
            val startedAt = SystemClock.elapsedRealtime()
            AppDiagnostics.log(
                "PLAYURL",
                "request worker started queueDelayMs=${startedAt - queuedAt}"
            )
            val result = runCatching {
                repository.loadPlayStream(
                    video.bvid, video.aid, cid, quality, accountId,
                    expectedDurationSeconds = partDuration,
                )
            }
            AppDiagnostics.log(
                "PLAYURL",
                "request finished elapsedMs=${SystemClock.elapsedRealtime() - startedAt} success=${result.isSuccess}" +
                    result.getOrNull()?.let { " videoTracks=${it.videoStreams.size} audioTracks=${it.audioStreams.size} durl=${it.legacyStreams.size} acceptedQualities=${it.acceptedQualities.map { q -> q.id }}" }.orEmpty(),
                result.exceptionOrNull()
            )
            main.post {
                AppDiagnostics.log("PLAYURL", "result callback posted generation=$generation")
                if (!canUpdateUi() || generation != requestGeneration || selectedCid != cid) {
                    AppDiagnostics.log("PLAYURL", "discard stale response generation=$generation current=$requestGeneration selectedCid=$selectedCid")
                    return@post
                }
                loadingStream = false
                loadingStreamCid = 0L
                result.onSuccess {
                    stream = it
                    activeStreamCid = cid
                    setPlayerStatus("已获取播放流信息")
                    renderStream(it)
                }.onFailure { setPlayerStatus("播放信息获取失败：${it.message}") }
            }
        }
    }

    private fun syncHistoryPauseStatus() {
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank() || !sessions.get(accountId).loggedIn) {
            historyPauseStatusReady = true
            return
        }
        // Queue before heartbeat submissions on the same serial executor so a
        // server-side paused state is known before any progress report is sent.
        runCatching {
            historyHeartbeatIo.execute {
                val result = runCatching {
                    HistoryRepository(http, sessions).pauseStatus(accountId)
                }
                result.onSuccess { paused ->
                    HistorySettingsStore(this).paused = paused
                    AppDiagnostics.log("HISTORY", "pause status synchronized paused=$paused")
                }.onFailure {
                    AppDiagnostics.log("HISTORY", "pause status sync failed; using cached value", it)
                }
                main.post {
                    if (!destroyed.get()) historyPauseStatusReady = true
                }
            }
        }.onFailure {
            AppDiagnostics.log("HISTORY", "pause status request could not be queued", it)
            historyPauseStatusReady = true
        }
    }

    private fun applyHistoryResumeIfNeeded(positionMs: Long, durationMs: Long) {
        if (historyResumeApplied || pendingHistoryResumeMs <= 0L || durationMs <= 0L) return
        val target = pendingHistoryResumeMs.coerceAtMost((durationMs - 1_000L).coerceAtLeast(0L))
        if (target <= 0L || positionMs >= (target - 2_000L).coerceAtLeast(0L)) {
            pendingHistoryResumeMs = 0L
            historyResumeApplied = true
            return
        }
        historyResumeApplied = true
        AppDiagnostics.log("HISTORY", "resume playback positionMs=$target durationMs=$durationMs")
        playerView.postDelayed({
            if (canUpdateUi() && !destroyed.get()) playerView.seekTo(target)
        }, 350L)
    }

    private fun maybeReportHistoryProgress(
        paused: Boolean,
        buffering: Boolean,
        positionMs: Long,
        durationMs: Long,
        force: Boolean = false,
    ) {
        if (selectedCid <= 0L || positionMs <= 0L) return
        if (historyHeartbeatCid != selectedCid) {
            historyHeartbeatCid = selectedCid
            lastHistoryHeartbeatSeconds = 0L
            lastPlayerWasActive = false
            historyCompletionReported = false
        }
        if (!historyPauseStatusReady) return
        if (HistorySettingsStore(this).paused) {
            lastPlayerWasActive = false
            return
        }
        val accountId = sessions.activeAccountId() ?: return
        val session = sessions.get(accountId)
        if (!session.loggedIn || session.cookies["SESSDATA"].isNullOrBlank()) return
        if ((session.csrf ?: session.cookies["bili_jct"]).isNullOrBlank()) return
        val bvid = detail?.bvid ?: intent.getStringExtra("bvid").orEmpty()
        if (bvid.isBlank()) return

        val progressSeconds = (positionMs / 1000L).coerceAtLeast(0L)
        if (progressSeconds <= 0L) return
        val advanced = progressSeconds - lastHistoryHeartbeatSeconds
        val completed = durationMs > 0L &&
            positionMs >= (durationMs - 1_000L).coerceAtLeast(0L) &&
            !buffering && !historyCompletionReported
        val shouldSend = when {
            completed -> true
            force -> advanced >= 1L
            paused -> lastPlayerWasActive && advanced >= 2L
            !buffering -> advanced >= 5L
            else -> false
        }
        lastPlayerWasActive = !paused && !buffering
        if (!shouldSend) return

        val playedTime = if (completed) -1L else progressSeconds
        val reportCid = selectedCid
        lastHistoryHeartbeatSeconds = progressSeconds
        if (completed) historyCompletionReported = true
        AppDiagnostics.log(
            "HISTORY",
            "heartbeat queued cid=$reportCid playedTime=$playedTime positionMs=$positionMs paused=$paused force=$force"
        )
        runCatching {
            historyHeartbeatIo.execute {
                runCatching {
                    actionRepository.reportPlaybackProgress(
                        bvid = bvid,
                        cid = reportCid,
                        playedTimeSeconds = playedTime,
                        accountId = accountId,
                    )
                }.onSuccess {
                    AppDiagnostics.log("HISTORY", "heartbeat success cid=$reportCid playedTime=$playedTime")
                }.onFailure {
                    AppDiagnostics.log("HISTORY", "heartbeat failed cid=$reportCid playedTime=$playedTime", it)
                }
            }
        }.onFailure {
            AppDiagnostics.log("HISTORY", "heartbeat executor rejected request", it)
        }
    }

    private fun flushHistoryProgress() {
        if (!::playerView.isInitialized || selectedCid <= 0L || currentPositionMs <= 0L) return
        val durationMs = detail?.pages?.firstOrNull { it.cid == selectedCid }?.durationSeconds
            ?.takeIf { it > 0 }?.toLong()?.times(1000L)
            ?: (detail?.durationSeconds?.toLong()?.times(1000L) ?: 0L)
        maybeReportHistoryProgress(
            paused = true,
            buffering = false,
            positionMs = currentPositionMs,
            durationMs = durationMs,
            force = true,
        )
    }

    private fun loadDanmakuForPosition(positionMs: Long) {
        val cid = selectedCid
        if (cid <= 0L || danmakuCid != cid || destroyed.get()) return
        val currentSegment = (positionMs.coerceAtLeast(0L) / 360_000L).toInt() + 1
        requestDanmakuSegment(cid, currentSegment)
        requestDanmakuSegment(cid, currentSegment + 1)
        val keepFrom = (currentSegment - 1).coerceAtLeast(1)
        val expired = danmakuSegments.keys.filter { it < keepFrom || it > currentSegment + 1 }
        expired.forEach { danmakuSegments.remove(it) }
        if (expired.isNotEmpty()) {
            playerView.setDanmakuItems(danmakuSegments.values.flatten())
        }
    }

    private fun requestDanmakuSegment(cid: Long, segmentIndex: Int) {
        if (segmentIndex <= 0 || segmentIndex in danmakuSegments ||
            segmentIndex in attemptedDanmakuSegments || segmentIndex in loadingDanmakuSegments
        ) return
        attemptedDanmakuSegments.add(segmentIndex)
        loadingDanmakuSegments.add(segmentIndex)
        val generation = danmakuGeneration
        val accountId = AccountSessionStore(this).activeAccountId()
        val bvid = detail?.bvid.orEmpty()
        io.execute {
            val result = runCatching {
                repository.loadDanmakuSegment(cid, segmentIndex, accountId, bvid, detail?.aid ?: 0L)
            }
            main.post {
                loadingDanmakuSegments.remove(segmentIndex)
                if (!canUpdateUi() || generation != danmakuGeneration ||
                    selectedCid != cid || danmakuCid != cid) return@post
                result.onSuccess { items ->
                    danmakuSegments[segmentIndex] = items
                    val merged = danmakuSegments.values.flatten()
                    playerView.setDanmakuItems(merged)
                }
            }
        }
    }

    private fun renderStream(value: PlayStream) {
        // Quality is selected from the player settings overlay, not the intro panel.
        preparePlayback(value)
    }

    private fun preparePlayback(value: PlayStream) {
        AppDiagnostics.log(
            "PLAYBACK_SELECT",
            "select tracks selectedQuality=$selectedQuality returnedQuality=${value.quality} videoCount=${value.videoStreams.size} audioCount=${value.audioStreams.size} durlCount=${value.legacyStreams.size}"
        )
        if (!::playerView.isInitialized) return
        playbackCandidates = emptyList()
        legacyPlaybackCandidates = emptyList()

        // PiliPlus uses accept_quality + support_formats before choosing a codec.
        val qualityOptions = value.acceptQualityIds.ifEmpty {
            value.acceptedQualities.map { it.id }.ifEmpty {
                value.videoStreams.map { it.id }.distinct()
            }
        }
        val targetQuality = qualityOptions.filter { it <= selectedQuality }.maxOrNull()
            ?: qualityOptions.minOrNull()
            ?: value.quality
        val targetFormat = value.acceptedQualities.firstOrNull { it.id == targetQuality }
        val targetVideos = value.videoStreams.filter { it.id == targetQuality }
        val codecOptions = targetFormat?.codecs?.takeIf { it.isNotEmpty() }
            ?: targetVideos.map { it.codecs }.filter { it.isNotBlank() }
        val preferredCodec = listOf("avc1", "av01")
            .firstOrNull { prefix -> codecOptions.any { it.startsWith(prefix, true) } }
            ?: codecOptions.firstOrNull()?.substringBefore(".")
        val orderedVideos = targetVideos.sortedWith(
            compareBy<MediaStream> {
                if (preferredCodec != null && it.codecs.startsWith(preferredCodec, true)) 0 else 1
            }.thenByDescending { it.bandwidth }
        )
        orderedVideos.firstOrNull()?.let {
            updatePlayerHeaderDimensions(it.width, it.height)
        }

        // Match PiliPlus' default Wi-Fi audio preference: Hi-Res first,
        // then Dolby, 192K, 132K and 64K. The previous native code capped
        // selection at rank 40, silently discarding Hi-Res and Dolby tracks.
        fun audioRank(id: Int): Int = when (id) {
            30251 -> 60
            30255, 30250 -> 50
            30280 -> 40
            30232 -> 30
            30216 -> 20
            else -> 0
        }
        val selectedAudioRank = value.audioStreams.map { audioRank(it.id) }
            .filter { it <= 60 }.maxOrNull()
            ?: value.audioStreams.maxOfOrNull { audioRank(it.id) }
        val orderedAudios = value.audioStreams
            .filter { selectedAudioRank == null || audioRank(it.id) == selectedAudioRank }
            .sortedByDescending { it.bandwidth }
        val candidates = ArrayList<Pair<MediaStream, MediaStream?>>()
        orderedVideos.forEach { video ->
            val videoUrls = orderedPiliCdnUrls(video)
            val audio = orderedAudios.firstOrNull()
            val audioUrls: List<String?> = if (audio == null) listOf(null) else
                orderedPiliCdnUrls(audio, isAudio = true).map { it as String? }
            videoUrls.forEach { videoUrl ->
                audioUrls.forEach { audioUrl ->
                    candidates += video.copy(url = videoUrl) to audio?.let { it.copy(url = audioUrl!!) }
                }
            }
        }
        playbackCandidates = candidates.take(16)
        AppDiagnostics.log(
            "PLAYBACK_SELECT",
            "candidate count=${playbackCandidates.size} targetQuality=$targetQuality preferredCodec=$preferredCodec audioRank=$selectedAudioRank"
        )
        playbackCandidateIndex = 0
        activePlaybackQuality = value.quality

        if (playbackCandidates.isNotEmpty()) {
            runCatching { playCandidate(0) }
                .onFailure { setPlayerStatus("MPV 初始化播放失败：${it.message ?: it.javaClass.simpleName}") }
            return
        }
        if (value.legacyStreams.isNotEmpty()) {
            prepareLegacyPlayback(value)
        } else {
            setPlayerStatus("没有可用的视频轨道")
        }
    }

    /** Original PiliPlus passes both tracks to MPV as a single EDL media URL. */
    private fun playCandidate(index: Int) {
        val pair = playbackCandidates.getOrNull(index) ?: return
        playbackCandidateIndex = index
        setPlayerStatus("正在缓冲：${qualityName(activePlaybackQuality)}（线路 ${index + 1}/${playbackCandidates.size}）")
        AppDiagnostics.log(
            "PLAYBACK_START",
            "DASH candidate=${index + 1}/${playbackCandidates.size} videoCodec=${pair.first.codecs} videoId=${pair.first.id} audioId=${pair.second?.id} videoUrlLength=${pair.first.url.length} audioUrlLength=${pair.second?.url?.length ?: 0}"
        )
        AppDiagnostics.logSafeUrl("PLAYBACK_VIDEO_URL", pair.first.url)
        pair.second?.url?.let { AppDiagnostics.logSafeUrl("PLAYBACK_AUDIO_URL", it) }
        AppDiagnostics.log(
            "PLAYBACK_AUDIO",
            "candidate hasAudio=${pair.second != null} audioId=${pair.second?.id} audioCodec=${pair.second?.codecs} audioUrlLength=${pair.second?.url?.length ?: 0}"
        )
        playerView.playNetwork(pair.first.url, pair.second?.url)
    }

    /** Original PiliPlus uses durl when the playurl response has no DASH streams. */
    private fun prepareLegacyPlayback(value: PlayStream) {
        val segments = value.legacyStreams
        val orderedUrls = segments.map { segment ->
            orderedPiliCdnUrls(segment).ifEmpty { listOf(segment.url) }
        }
        val maxCandidateIndex = (orderedUrls.maxOfOrNull { it.size } ?: 1) - 1
        legacyPlaybackCandidates = (0..maxCandidateIndex).map { candidateIndex ->
            segments.mapIndexed { segmentIndex, segment ->
                val urls = orderedUrls[segmentIndex]
                segment.copy(url = urls.getOrElse(candidateIndex) { urls.first() })
            }
        }.take(8)
        legacyPlaybackIndex = 0
        if (legacyPlaybackCandidates.isEmpty()) {
            setPlayerStatus("没有可用的 DURL 播放地址")
            return
        }
        playLegacyCandidate(0)
    }

    private fun playLegacyCandidate(index: Int) {
        val segments = legacyPlaybackCandidates.getOrNull(index) ?: return
        legacyPlaybackIndex = index
        setPlayerStatus("正在缓冲：兼容播放（线路 ${index + 1}/${legacyPlaybackCandidates.size}）")
        AppDiagnostics.log(
            "PLAYBACK_START",
            "DURL candidate=${index + 1}/${legacyPlaybackCandidates.size} segments=${segments.size} totalDurationMs=${segments.sumOf { it.durationMs }}"
        )
        segments.forEachIndexed { segmentIndex, segment ->
            AppDiagnostics.logSafeUrl("DURL_SEGMENT_${segmentIndex + 1}", segment.url)
        }
        playerView.playLegacySegments(segments)
    }

    private fun tryNextPlaybackCandidate(): Boolean {
        if (destroyed.get() || !::playerView.isInitialized) return false
        if (playbackCandidates.isEmpty() && legacyPlaybackCandidates.isNotEmpty()) {
            val next = legacyPlaybackIndex + 1
            if (next >= legacyPlaybackCandidates.size) return false
            return runCatching { playLegacyCandidate(next); true }.getOrDefault(false)
        }
        if (playbackCandidates.isEmpty()) return false

        // Never promote a deliberately muted video-only probe as a successful
        // playback result. Keep a paired DASH audio track for every retry.
        val next = playbackCandidateIndex + 1
        if (next >= playbackCandidates.size) {
            AppDiagnostics.log(
                "PLAYBACK_RETRY",
                "all audio-enabled DASH candidates exhausted count=${playbackCandidates.size}"
            )
            return false
        }
        AppDiagnostics.log(
            "PLAYBACK_RETRY",
            "switching to audio-enabled DASH candidate=${next + 1}/${playbackCandidates.size}"
        )
        return runCatching { playCandidate(next); true }.getOrDefault(false)
    }


    private fun orderedPiliCdnUrls(stream: MediaStream, isAudio: Boolean = false): List<String> {
        val urls = (listOf(stream.url) + stream.backupUrls)
            .filter { it.isNotBlank() }
            .distinct()
        if (urls.isEmpty()) return emptyList()
        val preferred = selectPiliPlusCdnUrl(urls, isAudio)
        AppDiagnostics.log(
            "CDN_SELECT",
            "audio=" + isAudio +
                " inputCount=" + urls.size +
                " selectedHost=" + Uri.parse(preferred).host.orEmpty() +
                " originalHost=" + Uri.parse(urls.first()).host.orEmpty()
        )
        return listOf(preferred) + urls.filterNot { it == preferred }
    }

    /**
     * Original PiliPlus CDN selection for CDNService.backupUrl. Signed query
     * strings are preserved when the host is rewritten.
     */
    private fun selectPiliPlusCdnUrl(urls: List<String>, isAudio: Boolean = false): String {
        if (urls.isEmpty()) return ""
        var mcdnTf: String? = null
        var mcdnUpgcxcode: String? = null
        var last = urls.first()

        for (url in urls) {
            last = url
            val uri = Uri.parse(url)
            val host = uri.host.orEmpty()

            if (piliMirrorRegex.containsMatchIn(url)) {
                if (uri.getQueryParameter("os") == "mcdn") {
                    mcdnUpgcxcode = url
                } else {
                    // PiliPlus' default CDNService.backupUrl keeps the UPOS mirror as-is.
                    return url
                }
            }

            if (piliMcdnTfRegex.containsMatchIn(url)) {
                mcdnTf = url
                continue
            }

            if (uri.encodedPath.orEmpty().contains("/upgcxcode/")) {
                mcdnUpgcxcode = url
                continue
            }

            if (host.endsWith("szbdyd.com", ignoreCase = true)) {
                val targetHost = uri.getQueryParameter("xy_usource") ?: defaultPiliCdnHost
                return uri.buildUpon()
                    .scheme("https")
                    .authority(targetHost)
                    .build()
                    .toString()
            }
        }

        if (mcdnUpgcxcode != null) {
            return Uri.parse(mcdnUpgcxcode)
                .buildUpon()
                .authority(defaultPiliCdnHost)
                .build()
                .toString()
        }
        if (mcdnTf != null) {
            return Uri.Builder()
                .scheme("https")
                .authority("proxy-tf-all-ws.bilivideo.com")
                .appendQueryParameter("url", mcdnTf)
                .build()
                .toString()
        }
        return last
    }

    private fun sectionTitle(value: String) = label(value, 15f, true).apply {
        setPadding(0, dp(12), 0, dp(8))
    }

    private fun label(
        value: String,
        size: Float,
        bold: Boolean,
        color: Int = textColor(),
    ) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(3), 0, dp(3))
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(if (isNight()) 0xff414141.toInt() else 0xffe8e8e8.toInt())
        layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply {
            topMargin = dp(5); bottomMargin = dp(9)
        }
    }

    private fun margin(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top); bottomMargin = dp(bottom)
        }

    private fun compact(value: Long): String = when {
        value >= 100_000_000 -> "${value / 100_000_000}亿"
        value >= 10_000 -> "${value / 10_000}万"
        else -> value.toString()
    }

    private fun formatDate(seconds: Long): String =
        if (seconds <= 0) "" else SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(seconds * 1000))

    private fun formatDuration(seconds: Int): String = "%d:%02d".format(seconds / 60, seconds % 60)

    private fun qualityName(id: Int): String = when (id) {
        127 -> "8K"; 126 -> "杜比视界"; 125 -> "HDR"; 120 -> "4K"
        116 -> "1080P 60帧"; 112 -> "1080P 高码率"; 80 -> "1080P"
        74 -> "720P 60帧"; 64 -> "720P"; 32 -> "480P"; 16 -> "360P"
        else -> "${id}P"
    }

    private fun copyText(value: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("PiliPlus", value))
        toast("已复制")
    }

    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun isNight() = (resources.configuration.uiMode and 0x30) == 0x20
    private fun bgColor() = if (isNight()) 0xff303030.toInt() else Color.WHITE
    private fun cardColor() = if (isNight()) 0xff424242.toInt() else 0xfff1f2f3.toInt()
    private fun textColor() = if (isNight()) Color.WHITE else 0xff212121.toInt()
    private fun secondaryColor() = if (isNight()) 0xffaaaaaa.toInt() else 0xff666666.toInt()

    private fun canUpdateUi(): Boolean = !destroyed.get() && !isFinishing && !isDestroyed

    private fun enterPictureInPicture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            toast("当前 Android 版本不支持画中画")
            return
        }
        if (fullscreen) exitFullscreen()
        runCatching {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }.onFailure {
            toast("无法进入画中画：${it.message ?: "系统不支持"}")
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (!::detailTabsHostView.isInitialized) return
        detailTabsHostView.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        detailPager.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        if (::commentFab.isInitialized) {
            commentFab.visibility = if (!isInPictureInPictureMode && selectedDetailTab == 1) {
                View.VISIBLE
            } else {
                View.GONE
            }
        }
        if (isInPictureInPictureMode) {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        } else if (!fullscreen) {
            window.decorView.systemUiVisibility = savedSystemUiVisibility
        }
    }

    private fun toggleFullscreen(isVerticalVideo: Boolean) =
        setFullscreen(!fullscreen, isVerticalVideo)

    private fun setFullscreen(enter: Boolean, isVerticalVideo: Boolean = false) {
        if (!::playerView.isInitialized || enter == fullscreen) return
        if (!enter) {
            exitFullscreen()
            return
        }

        val decor = window.decorView
        fullscreen = true
        savedSystemUiVisibility = decor.systemUiVisibility
        requestedOrientationBeforeFullscreen = requestedOrientation

        detailBodyHost.visibility = View.GONE
        if (::status.isInitialized) status.visibility = View.GONE
        playerContainer.minimumHeight = 0
        playerContainer.layoutParams = AppBarLayout.LayoutParams(-1, ViewGroup.LayoutParams.MATCH_PARENT).apply {
            scrollFlags = 0
        }
        appBarLayout.layoutParams = CoordinatorLayout.LayoutParams(-1, ViewGroup.LayoutParams.MATCH_PARENT)
        appBarLayout.setExpanded(true, false)

        @Suppress("DEPRECATION")
        decor.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
        val insetsController = WindowInsetsControllerCompat(window, decor)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController.hide(WindowInsetsCompat.Type.systemBars())

        requestedOrientation = if (isVerticalVideo) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        AppDiagnostics.log(
            "PLAYER_FULLSCREEN",
            "enter vertical=$isVerticalVideo orientation=$requestedOrientation"
        )
        playerView.notifyFullscreenChanged(true)
        playerView.requestLayout()
    }

    private fun restoreFullscreenOrientation() {
        val previous = requestedOrientationBeforeFullscreen ?: return
        requestedOrientationBeforeFullscreen = null
        requestedOrientation = previous
    }

    private fun restoreFullscreenSystemBars() {
        val decor = window.decorView
        @Suppress("DEPRECATION")
        decor.systemUiVisibility = savedSystemUiVisibility
        val controller = WindowInsetsControllerCompat(window, decor)
        if ((savedSystemUiVisibility and View.SYSTEM_UI_FLAG_FULLSCREEN) != 0) {
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
        if ((savedSystemUiVisibility and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) != 0) {
            controller.hide(WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.show(WindowInsetsCompat.Type.navigationBars())
        }
    }

    private fun exitFullscreen() {
        if (!fullscreen) return
        fullscreen = false
        detailBodyHost.visibility = View.VISIBLE
        commentFab.visibility = if (selectedDetailTab == 1) View.VISIBLE else View.GONE
        if (::status.isInitialized) {
            status.visibility = if (status.text.isBlank()) View.GONE else View.VISIBLE
        }
        playerContainer.minimumHeight = minPlayerHeight
        playerContainer.layoutParams = AppBarLayout.LayoutParams(-1, normalPlayerHeight).apply {
            scrollFlags = if (playerIsPlaying) 0 else (
                AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or
                    AppBarLayout.LayoutParams.SCROLL_FLAG_EXIT_UNTIL_COLLAPSED
                )
        }
        appBarLayout.layoutParams = CoordinatorLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT)
        appBarLayout.setExpanded(true, false)
        restoreFullscreenSystemBars()
        restoreFullscreenOrientation()
        AppDiagnostics.log("PLAYER_FULLSCREEN", "exit orientationRestored=$requestedOrientation")
        playerView.notifyFullscreenChanged(false)
        playerContainer.requestLayout()
        playerView.requestLayout()
    }

    private fun switchPart(offset: Int) {
        val video = detail ?: return
        val index = video.pages.indexOfFirst { it.cid == selectedCid }
        val target = video.pages.getOrNull(index + offset) ?: return
        if (target.cid == selectedCid) return
        flushHistoryProgress()
        selectedCid = target.cid
        resetPlaybackForNewRequest()
        renderDetail(video)
        loadStream()
    }

    private fun showPlaybackSettings() {
        AlertDialog.Builder(this)
            .setTitle("播放设置")
            .setItems(arrayOf("视频清晰度", "播放速度", "音轨选择", "字幕选择", "画面比例")) { _, which ->
                when (which) {
                    0 -> showQualityDialog()
                    1 -> showPlaybackSpeedDialog()
                    2 -> showMpvTrackDialog("audio")
                    3 -> showMpvTrackDialog("sub")
                    4 -> showVideoAspectDialog()
                }
            }
            .show()
    }

    private fun showQualityDialog() {
        val available = stream?.acceptedQualities.orEmpty()
        if (available.isEmpty()) {
            toast("当前视频没有可切换的清晰度")
            return
        }
        val labels = available.map { quality ->
            quality.description.ifBlank { qualityName(quality.id) }
        }.toTypedArray()
        val selected = available.indexOfFirst { it.id == selectedQuality }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("视频清晰度")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                val quality = available[which]
                dialog.dismiss()
                if (quality.id != selectedQuality) {
                    selectedQuality = quality.id
                    resetPlaybackForNewRequest()
                    loadStream()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showPlaybackSpeedDialog() {
        val speeds = listOf(0.5, 0.75, 1.0, 1.25, 1.5, 2.0, 3.0)
        val labels = speeds.map { speed ->
            if (speed == 1.0) "1.0x（正常）" else "${speed}x"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("播放速度")
            .setItems(labels) { _, which -> playerView.setPlaybackSpeed(speeds[which]) }
            .show()
    }

    private fun showMpvTrackDialog(type: String) {
        val tracks = playerView.getTracks().filter { it.type == type }
        val disabledLabel = if (type == "audio") "关闭音频" else "关闭字幕"
        val entries = listOf(disabledLabel) + tracks.map { track ->
            buildString {
                append(if (track.selected) "✓ " else "")
                append(track.title.ifBlank { if (type == "audio") "音轨" else "字幕" })
                if (track.language.isNotBlank()) append(" · ${track.language}")
                if (track.codec.isNotBlank()) append(" · ${track.codec}")
                if (track.external) append(" · 外挂")
                append(" (#${track.id})")
            }
        }
        if (tracks.isEmpty()) {
            toast(if (type == "audio") "当前没有可切换的音轨" else "当前没有字幕轨")
            return
        }
        val selected = tracks.indexOfFirst { it.selected }.let { if (it < 0) 0 else it + 1 }
        AlertDialog.Builder(this)
            .setTitle(if (type == "audio") "选择音轨" else "选择字幕")
            .setSingleChoiceItems(entries.toTypedArray(), selected) { dialog, which ->
                val track = tracks.getOrNull(which - 1)
                if (type == "audio") playerView.selectAudioTrack(track?.id)
                else playerView.selectSubtitleTrack(track?.id)
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showVideoAspectDialog() {
        val aspects = listOf(
            "自动" to "-1",
            "16:9" to "16:9",
            "4:3" to "4:3",
            "1:1" to "1:1",
            "2.35:1" to "2.35:1",
        )
        AlertDialog.Builder(this)
            .setTitle("画面比例")
            .setItems(aspects.map { it.first }.toTypedArray()) { _, which ->
                playerView.setVideoAspect(aspects[which].second)
            }
            .show()
    }

    private fun closeDetailPage() {
        if (fullscreen) {
            exitFullscreen()
            return
        }
        if (finishingPage) return
        finishingPage = true
        runCatching { if (::playerView.isInitialized) playerView.pause() }
        finish()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::appBarLayout.isInitialized) appBarLayout.requestLayout()
        if (::playerContainer.isInitialized) playerContainer.requestLayout()
        if (::playerView.isInitialized) playerView.requestLayout()
    }

    override fun onStop() {
        AppDiagnostics.log("DETAIL", "onStop")
        flushHistoryProgress()
        runCatching { if (::playerView.isInitialized) playerView.pause() }
        super.onStop()
    }

    override fun onDestroy() {
        AppDiagnostics.log("DETAIL", "onDestroy")
        if (fullscreen) {
            fullscreen = false
            restoreFullscreenSystemBars()
            restoreFullscreenOrientation()
        }
        flushHistoryProgress()
        historyHeartbeatIo.shutdown()
        destroyed.set(true)
        requestGeneration++
        main.removeCallbacksAndMessages(null)
        io.shutdownNow()
        playbackIo.shutdownNow()
        runCatching { if (::playerView.isInitialized) playerView.release() }
        Thread({
            runCatching { io.awaitTermination(2, TimeUnit.SECONDS) }
            runCatching { playbackIo.awaitTermination(2, TimeUnit.SECONDS) }
            runCatching { historyHeartbeatIo.awaitTermination(3, TimeUnit.SECONDS) }
            runCatching { http.close() }
        }, "detail-http-cleanup").start()
        super.onDestroy()
    }
}

/**
 * Persistent reply-sheet host inside the detail body's moving viewport.
 * Unlike BottomSheetBehavior, this container is not positioned relative to the
 * Activity root; it is laid out by DetailBodyHost and slides from that host's
 * own bottom edge.
 */
internal class ReplySheetContainer(context: Context) : FrameLayout(context) {
    var onDismissRequested: (() -> Unit)? = null
    private var dismissing = false

    fun showFromBottom() {
        animate().cancel()
        dismissing = false
        translationY = height.toFloat()
        animate()
            .translationY(0f)
            .setDuration(260L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.5f))
            .start()
    }

    fun restoreAfterDrag() {
        dismissing = false
        animate().cancel()
        animate()
            .translationY(0f)
            .setDuration(180L)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()
    }

    fun dismissPanel() {
        if (dismissing) return
        dismissing = true
        animate().cancel()
        animate()
            .translationY(height.toFloat().coerceAtLeast(0f))
            .setDuration(220L)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction {
                if (isAttachedToWindow) onDismissRequested?.invoke()
            }
            .start()
    }
}

/**
 * Same native ViewPager2 page-factory pattern as LoginActivity. The pager owns
 * horizontal gesture arbitration; the pages themselves own vertical scrolling.
 */
private class DetailPagerAdapter(
    private val pageFactories: List<() -> View>,
) : RecyclerView.Adapter<DetailPageHolder>() {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DetailPageHolder {
        val page = FrameLayout(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        return DetailPageHolder(page)
    }

    override fun onBindViewHolder(holder: DetailPageHolder, position: Int) {
        val container = holder.itemView as FrameLayout
        container.removeAllViews()
        val page = pageFactories[position]()
        (page.parent as? ViewGroup)?.removeView(page)
        container.addView(page, FrameLayout.LayoutParams(-1, -1))
    }

    override fun getItemCount(): Int = pageFactories.size
}


/** Original PiliPlus custom glyphs and Font Awesome glyphs used by its action row. */
private class VideoActionIconView(
    context: Context,
    private val kind: Int,
) : TextView(context) {
    private val density = resources.displayMetrics.density
    private val coinOutline = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }

    init {
        gravity = Gravity.CENTER
        includeFontPadding = false
        isClickable = false
        isFocusable = false
        textSize = 22f
    }

    fun setIconState(color: Int, isSelected: Boolean) {
        setTextColor(color)
        coinOutline.color = color
        when (kind) {
            0 -> {
                typeface = if (isSelected) {
                    PiliPlusIconFont.awesome(context)
                } else {
                    PiliPlusIconFont.regular(context)
                }
                text = PiliPlusIconFont.glyph(0xf164)
                textSize = 22f
            }
            1 -> {
                typeface = if (isSelected) {
                    PiliPlusIconFont.awesome(context)
                } else {
                    PiliPlusIconFont.regular(context)
                }
                text = PiliPlusIconFont.glyph(0xf165)
                textSize = 22f
            }
            2 -> {
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                text = "B"
                textSize = 12f
                invalidate()
            }
            3 -> {
                typeface = if (isSelected) {
                    PiliPlusIconFont.awesome(context)
                } else {
                    PiliPlusIconFont.regular(context)
                }
                text = PiliPlusIconFont.glyph(0xf005)
                textSize = 22f
            }
            4 -> {
                typeface = PiliPlusIconFont.custom(context)
                text = PiliPlusIconFont.glyph(PiliPlusIconFont.DOWNLOAD)
                textSize = 23f
            }
            5 -> {
                typeface = if (isSelected) {
                    PiliPlusIconFont.awesome(context)
                } else {
                    PiliPlusIconFont.regular(context)
                }
                text = PiliPlusIconFont.glyph(0xf017)
                textSize = 22f
            }
            else -> {
                typeface = PiliPlusIconFont.awesome(context)
                text = PiliPlusIconFont.glyph(0xf14d)
                textSize = 22f
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (kind == 2) {
            val radius = minOf(9f * density, height / 2f - density).coerceAtLeast(1f)
            canvas.drawCircle(width / 2f, height / 2f, radius, coinOutline)
        }
        super.onDraw(canvas)
    }
}

private class DetailPageHolder(view: View) : RecyclerView.ViewHolder(view)
