package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.content.Context
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.fragment.app.Fragment
import androidx.core.view.doOnLayout
import androidx.core.widget.NestedScrollView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.data.CommentReplyItem
import com.zeng133.piliplus.nativeapp.data.ReplyRepository
import com.zeng133.piliplus.nativeapp.nativeui.NativeImageLoader
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * In-detail reply sheet, ported from PiliPlus VideoReplyController.replyReply().
 * It is rendered inside a BottomSheetBehavior container owned by
 * VideoDetailActivity; it is deliberately not a modal DialogFragment.
 */
class VideoReplyBottomSheet : Fragment() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val replies = ArrayList<CommentReplyItem>()
    private lateinit var sessions: AccountSessionStore
    private lateinit var repository: ReplyRepository
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var scroll: NestedScrollView
    private lateinit var replyList: LinearLayout
    private lateinit var status: TextView
    private lateinit var countLabel: TextView
    private lateinit var stickyCountLabel: TextView
    private lateinit var titleLabel: TextView
    private lateinit var rootHeaderBlock: LinearLayout
    private lateinit var originalSortHeader: LinearLayout
    private lateinit var stickySortHeader: LinearLayout
    private var aid = 0L
    private var ownerMid = 0L
    private var rootId = 0L
    private var bvid = ""
    private var rootUsername = ""
    private var rootAvatar = ""
    private var rootMessage = ""
    private var rootPublishTime = 0L
    private var rootReplyCount = 0L
    private var rootIsUp = false
    private var rootLikeCount = 0L
    private var initialReplyId = 0L
    private var selectedReplyId = 0L
    private var dialogId = 0L
    private var dialogMinFloor = 0L
    private var dialogueMode = false
    private var targetJumpDone = false
    private var targetParentId = 0L
    private var currentPage = 0
    private var totalCount = 0L
    private var hasMore = true
    private var loading = false
    private var sending = false
    private var loadGeneration = 0
    private var errorMessage: String? = null

    // The original MiniScaffold inside VideoReplyReplyPanel owns a second
    // persistent sheet. Keep its container/behavior separate so opening a
    // dialog thread never mutates or clears this floor thread's state.
    private var sheetCoordinator: CoordinatorLayout? = null
    private var nestedDialogContainer: FrameLayout? = null
    private var nestedDialogBehavior: BottomSheetBehavior<FrameLayout>? = null
    private var nestedDialogHasExpanded = false

    private val replyComposerLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && isAdded && view != null) {
                loadReplies(true)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val a = requireArguments()
        aid = a.getLong(ARG_AID)
        ownerMid = a.getLong(ARG_OWNER_MID)
        rootId = a.getLong(ARG_ROOT_ID)
        bvid = a.getString(ARG_BVID).orEmpty()
        rootUsername = a.getString(ARG_USERNAME).orEmpty().ifBlank { "用户" }
        rootAvatar = a.getString(ARG_AVATAR).orEmpty()
        rootMessage = a.getString(ARG_MESSAGE).orEmpty()
        rootPublishTime = a.getLong(ARG_PUBLISH_TIME)
        rootReplyCount = a.getLong(ARG_REPLY_COUNT)
        rootIsUp = a.getBoolean(ARG_IS_UP)
        rootLikeCount = a.getLong(ARG_LIKE_COUNT)
        initialReplyId = a.getLong(ARG_INITIAL_REPLY_ID)
        selectedReplyId = initialReplyId
        dialogId = a.getLong(ARG_DIALOG_ID)
        dialogueMode = dialogId > 0L
        targetParentId = rootId
        sessions = AccountSessionStore(requireContext())
        repository = ReplyRepository(BiliHttpClient(sessions), sessions)
    }

    override fun onCreateView(
        inflater: android.view.LayoutInflater,
        container: ViewGroup?,
        state: Bundle?,
    ): View {
        val ctx = requireContext()
        val coordinator = CoordinatorLayout(ctx)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor())
        }
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(14), 0)
        }
        titleLabel = TextView(ctx).apply {
            text = if (dialogueMode) "对话列表" else "评论详情"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor())
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(titleLabel, LinearLayout.LayoutParams(0, dp(45), 1f))
        top.addView(TextView(ctx).apply {
            text = "关闭"
            textSize = 14f
            setTextColor(secondaryColor())
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(4), 0)
            setOnClickListener { closePanel() }
        }, LinearLayout.LayoutParams(-2, dp(45)))
        root.addView(top, LinearLayout.LayoutParams(-1, dp(45)))
        root.addView(
            View(ctx).apply { setBackgroundColor(dividerColor()) },
            LinearLayout.LayoutParams(-1, dp(1)),
        )

        swipe = SwipeRefreshLayout(ctx).apply {
            setColorSchemeColors(ACCENT)
            setOnRefreshListener { loadReplies(true) }
        }
        scroll = NestedScrollView(ctx).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(18))
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
        }
        rootHeaderBlock = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(rootComment())
            addView(
                View(ctx).apply {
                    setBackgroundColor(if (isNight()) 0xff484848.toInt() else 0xffeeeeee.toInt())
                },
                LinearLayout.LayoutParams(-1, dp(6)).apply {
                    topMargin = dp(10)
                    bottomMargin = dp(10)
                },
            )
        }
        content.addView(rootHeaderBlock)
        originalSortHeader = createSortHeader(ctx, pinned = false)
        content.addView(originalSortHeader)
        status = TextView(ctx).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(secondaryColor())
            setPadding(dp(8), dp(24), dp(8), dp(24))
            visibility = View.GONE
        }
        content.addView(status, LinearLayout.LayoutParams(-1, -2))
        replyList = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        content.addView(replyList)
        scroll.addView(content, ViewGroup.LayoutParams(-1, -2))

        val scrollFrame = FrameLayout(ctx)
        swipe.addView(scroll, ViewGroup.LayoutParams(-1, -1))
        scrollFrame.addView(swipe, FrameLayout.LayoutParams(-1, -1))
        stickySortHeader = createSortHeader(ctx, pinned = true).apply {
            visibility = View.GONE
            elevation = dp(3).toFloat()
        }
        scrollFrame.addView(
            stickySortHeader,
            FrameLayout.LayoutParams(-1, dp(38), Gravity.TOP),
        )
        root.addView(scrollFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        scroll.setOnScrollChangeListener { v: NestedScrollView, _, y, _, _ ->
            val contentView = v.getChildAt(0) ?: return@setOnScrollChangeListener
            if (!dialogueMode && originalSortHeader.top > 0) {
                stickySortHeader.visibility =
                    if (y >= originalSortHeader.top) View.VISIBLE else View.GONE
            }
            if (y + v.height >= contentView.height - dp(180)) loadReplies(false)
        }
        applyModeUi()
        sheetCoordinator = coordinator
        coordinator.addView(
            root,
            CoordinatorLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        return coordinator
    }

    private fun createSortHeader(ctx: Context, pinned: Boolean): LinearLayout {
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(2), dp(6), dp(2))
            setBackgroundColor(backgroundColor())
        }
        val count = TextView(ctx).apply {
            text = "相关回复共" + rootReplyCount + "条"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor())
        }
        if (pinned) stickyCountLabel = count else countLabel = count
        header.addView(count, LinearLayout.LayoutParams(0, dp(34), 1f))
        header.addView(TextView(ctx).apply {
            text = "按时间排序"
            textSize = 12f
            setTextColor(secondaryColor())
        }, LinearLayout.LayoutParams(-2, dp(34)))
        return header
    }

    private fun applyModeUi() {
        if (!::titleLabel.isInitialized) return
        titleLabel.text = if (dialogueMode) "对话列表" else "评论详情"
        rootHeaderBlock.visibility = if (dialogueMode) View.GONE else View.VISIBLE
        originalSortHeader.visibility = if (dialogueMode) View.GONE else View.VISIBLE
        stickySortHeader.visibility = View.GONE
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        super.onViewCreated(view, state)
        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val nestedBehavior = nestedDialogBehavior
                    if (
                        nestedDialogContainer != null &&
                        nestedBehavior != null &&
                        nestedBehavior.state != BottomSheetBehavior.STATE_HIDDEN
                    ) {
                        nestedBehavior.state = BottomSheetBehavior.STATE_HIDDEN
                    } else {
                        closePanel()
                    }
                }
            },
        )
        applyModeUi()
        bindHeaderDragHandle()
        loadReplies(true)
    }

    /**
     * This is a persistent bottom sheet hosted by VideoDetailActivity's
     * CoordinatorLayout, not a modal dialog. Hiding it leaves the detail page
     * fully visible and does not dim or recreate the content underneath.
     */
    /**
     * PiliPlus' BottomSheet_ accepts a vertical drag only when the pointer
     * starts in the 45dp title-bar region. BottomSheetBehavior's default
     * whole-surface dragging is intentionally disabled; reproduce the
     * handle-only dismissal here without stealing gestures from the list.
     */
    private fun bindHeaderDragHandle() {
        if (!::titleLabel.isInitialized) return
        var startY = 0f
        var dragDistance = 0f
        titleLabel.setOnTouchListener { _, event ->
            val sheetView = view?.parent as? View ?: return@setOnTouchListener false
            val persistentHost = sheetView as? ReplySheetContainer
            val behavior = (sheetView.layoutParams as? CoordinatorLayout.LayoutParams)
                ?.behavior as? BottomSheetBehavior<*>
            if (persistentHost == null && behavior == null) return@setOnTouchListener false

            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    dragDistance = 0f
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    dragDistance = (event.rawY - startY).coerceAtLeast(0f)
                    sheetView.translationY = dragDistance
                    true
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    if (dragDistance >= dp(96)) {
                        if (persistentHost != null) {
                            persistentHost.dismissPanel()
                        } else {
                            sheetView.translationY = 0f
                            behavior?.state = BottomSheetBehavior.STATE_HIDDEN
                        }
                    } else if (persistentHost != null) {
                        persistentHost.restoreAfterDrag()
                    } else {
                        sheetView.animate()
                            .translationY(0f)
                            .setDuration(180L)
                            .start()
                    }
                    true
                }
                else -> true
            }
        }
    }

    private fun closePanel() {
        val container = view?.parent as? View
        if (container is ReplySheetContainer) {
            container.dismissPanel()
            return
        }
        val behavior = (container?.layoutParams as? CoordinatorLayout.LayoutParams)
            ?.behavior as? BottomSheetBehavior<*>
        if (behavior != null) {
            behavior.state = BottomSheetBehavior.STATE_HIDDEN
        } else {
            parentFragmentManager.beginTransaction()
                .remove(this)
                .commitAllowingStateLoss()
        }
    }

    private fun rootComment(): View = commentItem(
        id = rootId,
        parentId = rootId,
        dialogId = 0L,
        username = rootUsername,
        avatarUrl = rootAvatar,
        message = rootMessage,
        publishTime = rootPublishTime,
        likeCount = rootLikeCount,
        isUp = rootIsUp,
        isRoot = true,
    )

    private fun replyView(item: CommentReplyItem): View = commentItem(
        id = item.id,
        parentId = item.parentId,
        dialogId = item.dialogId,
        username = item.username,
        avatarUrl = item.avatar,
        message = item.message,
        publishTime = item.publishTime,
        likeCount = item.likeCount,
        isUp = item.isUp,
        isRoot = false,
    )

    /**
     * One shared comment-row renderer for the floor comment and its replies.
     * This replaces the former two unrelated simplified row layouts.
     */
    private fun commentItem(
        id: Long,
        parentId: Long,
        dialogId: Long,
        username: String,
        avatarUrl: String,
        message: String,
        publishTime: Long,
        likeCount: Long,
        isUp: Boolean,
        isRoot: Boolean,
    ): View {
        val ctx = requireContext()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, if (isRoot) dp(14) else dp(12), 0, dp(5))
            tag = id
        }
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val face = avatar()
        header.addView(face, LinearLayout.LayoutParams(dp(34), dp(34)))
        if (avatarUrl.isNotBlank()) NativeImageLoader.get(ctx).load(avatarUrl, face, dp(34))
        val identity = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(6), 0)
        }
        identity.addView(TextView(ctx).apply {
            text = username + if (isUp) "  UP" else ""
            textSize = 13f
            includeFontPadding = false
            setTextColor(secondaryColor())
            maxLines = 1
        })
        identity.addView(TextView(ctx).apply {
            text = formatTime(publishTime)
            textSize = 11f
            includeFontPadding = false
            setTextColor(secondaryColor())
            maxLines = 1
        })
        header.addView(identity, LinearLayout.LayoutParams(0, dp(34), 1f))
        row.addView(header)

        row.addView(TextView(ctx).apply {
            text = message
            textSize = 14f
            setTextColor(textColor())
            setLineSpacing(dp(7).toFloat(), 1f)
            setOnClickListener { setReplyTarget(id, username) }
        }, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(45)
            topMargin = dp(10)
        })

        val actions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actions.addView(TextView(ctx).apply {
            text = "↩  回复"
            textSize = 12f
            includeFontPadding = false
            setTextColor(secondaryColor())
            setOnClickListener { setReplyTarget(id, username) }
        }, LinearLayout.LayoutParams(-2, dp(32)))
        if (!isRoot && !dialogueMode && dialogId > 0L && id != dialogId) {
            actions.addView(TextView(ctx).apply {
                text = "查看对话"
                textSize = 12f
                includeFontPadding = false
                setTextColor(secondaryColor())
                setPadding(dp(8), 0, dp(8), 0)
                setOnClickListener { openDialog(dialogId) }
            }, LinearLayout.LayoutParams(-2, dp(32)))
        } else if (!isRoot && dialogueMode && parentId > 0L && parentId != rootId) {
            actions.addView(TextView(ctx).apply {
                text = "跳转回复"
                textSize = 12f
                includeFontPadding = false
                setTextColor(secondaryColor())
                setPadding(dp(8), 0, dp(8), 0)
                setOnClickListener { jumpToReply(parentId) }
            }, LinearLayout.LayoutParams(-2, dp(32)))
        }
        actions.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        if (likeCount > 0L) {
            actions.addView(TextView(ctx).apply {
                text = "♡  " + likeCount
                textSize = 12f
                includeFontPadding = false
                setTextColor(secondaryColor())
            }, LinearLayout.LayoutParams(-2, dp(32)))
        }
        row.addView(actions, LinearLayout.LayoutParams(-1, dp(32)).apply {
            leftMargin = dp(38)
            topMargin = dp(4)
        })
        if (!isRoot) {
            row.addView(
                View(ctx).apply { setBackgroundColor(dividerColor()) },
                LinearLayout.LayoutParams(-1, 1).apply { leftMargin = dp(45) },
            )
        }
        return row
    }

    private fun renderReplies() {
        if (!::replyList.isInitialized) return
        replyList.removeAllViews()
        if (!dialogueMode) {
            val countText = "相关回复共" + (totalCount.takeIf { it > 0 } ?: rootReplyCount) + "条"
            countLabel.text = countText
            stickyCountLabel.text = countText
        }
        status.visibility = View.GONE
        replies.forEach { item ->
            val row = replyView(item)
            replyList.addView(row)
            if (item.id == selectedReplyId && !targetJumpDone) {
                targetJumpDone = true
                row.post {
                    if (!isAdded || view == null) return@post
                    scroll.smoothScrollTo(0, row.top + replyList.top)
                    row.setBackgroundColor(if (isNight()) 0x55e66b9a else 0x33e66b9a)
                    row.postDelayed({
                        if (row.isAttachedToWindow) row.setBackgroundColor(Color.TRANSPARENT)
                    }, 1100L)
                }
            }
        }
        when {
            replies.isEmpty() && !loading && !errorMessage.isNullOrBlank() ->
                showStatus(errorMessage!!, true) { loadReplies(true) }
            replies.isEmpty() && !loading ->
                showStatus(if (dialogueMode) "暂无对话内容" else "还没有人回复，来抢沙发吧", false)
            loading ->
                showStatus(if (dialogueMode) "正在加载更多对话…" else "正在加载更多回复…", false)
            !errorMessage.isNullOrBlank() ->
                showStatus("加载失败，点击重试", true) { loadReplies(false) }
            hasMore ->
                showStatus(if (dialogueMode) "加载更多对话" else "加载更多回复", true) { loadReplies(false) }
            else ->
                showStatus(if (dialogueMode) "没有更多对话了" else "没有更多回复了", false)
        }
    }

    private fun showStatus(message: String, clickable: Boolean, action: (() -> Unit)? = null) {
        status.text = message
        status.visibility = View.VISIBLE
        status.isClickable = clickable
        status.setTextColor(if (clickable) ACCENT else secondaryColor())
        status.setOnClickListener { action?.invoke() }
    }

    private data class LoadedReplyPage(
        val items: List<CommentReplyItem>,
        val page: Int,
        val totalCount: Long,
        val hasMore: Boolean,
        val targetFound: Boolean,
        val nextMinFloor: Long,
    )

    private fun loadReplies(refresh: Boolean) {
        if (!::swipe.isInitialized || loading || (!refresh && !hasMore)) return
        loading = true
        errorMessage = null
        if (refresh) {
            currentPage = 0
            dialogMinFloor = 0L
            replies.clear()
            hasMore = true
            totalCount = rootReplyCount
            targetJumpDone = false
        }
        val page = if (refresh) 1 else currentPage + 1
        val requestedMinFloor = if (refresh) 0L else dialogMinFloor
        val requestedTargetId = if (refresh && !dialogueMode) initialReplyId else 0L
        val generation = ++loadGeneration
        swipe.isRefreshing = refresh
        if (replies.isEmpty()) {
            showStatus(if (dialogueMode) "正在加载对话…" else "正在加载回复…", false)
        } else {
            renderReplies()
        }
        val accountId = sessions.activeAccountId()
        io.execute {
            val result = runCatching {
                if (dialogueMode) {
                    val response = repository.loadDialogReplies(
                        aid = aid,
                        rootId = rootId,
                        dialogId = dialogId,
                        minFloor = requestedMinFloor,
                        accountId = accountId,
                        ownerMid = ownerMid,
                    )
                    LoadedReplyPage(
                        items = response.items,
                        page = page,
                        totalCount = response.items.size.toLong(),
                        hasMore = response.hasMore,
                        targetFound = false,
                        nextMinFloor = response.nextMinFloor,
                    )
                } else {
                    val response = repository.loadReplies(
                        aid = aid,
                        rootId = rootId,
                        page = page,
                        accountId = accountId,
                        ownerMid = ownerMid,
                        targetReplyId = requestedTargetId,
                    )
                    LoadedReplyPage(
                        items = response.items,
                        page = response.page,
                        totalCount = response.totalCount,
                        hasMore = response.hasMore,
                        targetFound = response.targetFound,
                        nextMinFloor = 0L,
                    )
                }
            }
            main.post {
                if (!isAdded || generation != loadGeneration || view == null) return@post
                loading = false
                swipe.isRefreshing = false
                result.onSuccess { response ->
                    if (refresh) replies.clear()
                    replies.addAll(response.items)
                    currentPage = response.page
                    if (!dialogueMode && response.totalCount > 0L) totalCount = response.totalCount
                    hasMore = response.hasMore
                    if (dialogueMode) {
                        dialogMinFloor = response.nextMinFloor
                    } else if (requestedTargetId > 0L && response.targetFound) {
                        selectedReplyId = requestedTargetId
                    }
                    errorMessage = null
                    if (requestedTargetId > 0L && !response.targetFound) {
                        AppDiagnostics.log(
                            "COMMENT_THREAD",
                            "target reply not found root=" + rootId + " target=" + requestedTargetId,
                        )
                    }
                }.onFailure {
                    errorMessage = it.message ?: if (dialogueMode) "对话加载失败" else "回复加载失败"
                }
                renderReplies()
            }
        }
    }

    private fun setReplyTarget(parentId: Long, username: String) {
        showReplyComposer(parentId.takeIf { it > 0 } ?: rootId, username.ifBlank { rootUsername })
    }

    private fun showReplyComposer(parentId: Long, username: String) {
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            Toast.makeText(requireContext(), "请先登录 Bilibili 账号", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(requireContext(), ReplyComposerActivity::class.java).apply {
            putExtra(ReplyComposerActivity.EXTRA_AID, aid)
            putExtra(ReplyComposerActivity.EXTRA_BVID, bvid)
            putExtra(ReplyComposerActivity.EXTRA_ROOT_ID, rootId)
            putExtra(ReplyComposerActivity.EXTRA_PARENT_ID, parentId)
            putExtra(ReplyComposerActivity.EXTRA_USERNAME, username)
        }
        replyComposerLauncher.launch(intent)
    }

    /**
     * Opens the dialog chain as a second persistent sheet owned by this
     * fragment's MiniScaffold equivalent. The current floor fragment is not
     * changed: its replies, scroll offset, sort state and loaded pages remain
     * alive underneath, exactly like the nested MiniScaffold in PiliPlus.
     */
    private fun openDialog(targetDialogId: Long) {
        if (targetDialogId <= 0L || dialogueMode || nestedDialogContainer != null) return
        val host = sheetCoordinator ?: return
        if (!isAdded || view == null) return

        val container = FrameLayout(requireContext()).apply {
            id = View.generateViewId()
            setBackgroundColor(backgroundColor())
            elevation = dp(8).toFloat()
            clipToPadding = false
        }

        val behavior = BottomSheetBehavior<FrameLayout>().apply {
            isHideable = true
            isDraggable = false
            skipCollapsed = true
            peekHeight = 0
            state = BottomSheetBehavior.STATE_HIDDEN
        }

        nestedDialogContainer = container
        nestedDialogBehavior = behavior
        nestedDialogHasExpanded = false

        behavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                if (newState == BottomSheetBehavior.STATE_EXPANDED) {
                    nestedDialogHasExpanded = true
                } else if (
                    newState == BottomSheetBehavior.STATE_HIDDEN &&
                    nestedDialogHasExpanded
                ) {
                    childFragmentManager.findFragmentByTag(NESTED_DIALOG_TAG)?.let { fragment ->
                        childFragmentManager.beginTransaction()
                            .remove(fragment)
                            .commitAllowingStateLoss()
                    }
                    if (container.parent === host) host.removeView(container)
                    if (nestedDialogContainer === container) {
                        nestedDialogContainer = null
                        nestedDialogBehavior = null
                        nestedDialogHasExpanded = false
                    }
                }
            }

            override fun onSlide(bottomSheet: View, slideOffset: Float) = Unit
        })

        // A conversation sheet overlays the complete thread panel viewport,
        // including its own 45dp title bar. It is not a replacement state and
        // it does not add a dim barrier.
        val params = CoordinatorLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ).apply {
            gravity = Gravity.BOTTOM
            this.behavior = behavior
        }
        host.addView(container, params)

        val dialogFragment = newInstance(
            aid = aid,
            bvid = bvid,
            ownerMid = ownerMid,
            rootId = rootId,
            username = rootUsername,
            avatar = rootAvatar,
            message = rootMessage,
            publishTime = rootPublishTime,
            replyCount = rootReplyCount,
            isUp = rootIsUp,
            likeCount = rootLikeCount,
            dialogId = targetDialogId,
        )
        childFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .add(container.id, dialogFragment, NESTED_DIALOG_TAG)
            .commitNow()

        // Wait for the container's first real measurement so the behavior
        // performs a bottom-up transition rather than jumping to its endpoint.
        container.doOnLayout {
            if (
                container.parent === host &&
                nestedDialogContainer === container
            ) {
                nestedDialogHasExpanded = true
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
    }

    private fun jumpToReply(replyId: Long) {
        if (replyId <= 0L) return
        val target = (0 until replyList.childCount)
            .map { replyList.getChildAt(it) }
            .firstOrNull { (it.tag as? Long) == replyId }
        if (target == null) {
            Toast.makeText(requireContext(), "父回复不在当前对话页", Toast.LENGTH_SHORT).show()
            return
        }
        scroll.smoothScrollTo(0, target.top + replyList.top)
        target.setBackgroundColor(if (isNight()) 0x55e66b9a else 0x33e66b9a)
        target.postDelayed({
            if (target.isAttachedToWindow) target.setBackgroundColor(Color.TRANSPARENT)
        }, 1100L)
    }

    private fun avatar() = ImageView(requireContext()).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xff999999.toInt()) }
        clipToOutline = true
    }
    private fun rounded(fill: Int, stroke: Int, radius: Float) = GradientDrawable().apply { cornerRadius = radius; setColor(fill); if (stroke != 0) setStroke(dp(1), stroke) }
    private fun resolveColor(attr: Int, fallback: Int): Int {
        val value = android.util.TypedValue()
        if (!requireContext().theme.resolveAttribute(attr, value, true)) return fallback
        return if (value.resourceId != 0) requireContext().getColor(value.resourceId) else value.data
    }
    private fun backgroundColor() = resolveColor(android.R.attr.colorBackground, 0xfff7f7f7.toInt())
    private fun textColor() = resolveColor(android.R.attr.textColorPrimary, 0xff212121.toInt())
    private fun secondaryColor() = resolveColor(android.R.attr.textColorSecondary, 0xff777777.toInt())
    private fun dividerColor() = if (isNight()) 0x33414141 else 0x22e8e8e8
    private fun isNight() = (resources.configuration.uiMode and 0x30) == 0x20
    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun formatTime(t: Long) = if (t <= 0) "" else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(t * 1000L))

    override fun onDestroyView() {
        loadGeneration++
        nestedDialogContainer = null
        nestedDialogBehavior = null
        nestedDialogHasExpanded = false
        sheetCoordinator = null
        super.onDestroyView()
    }

    override fun onDestroy() {
        loadGeneration++
        io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val ACCENT = 0xff00a1d6.toInt()
        private const val ARG_AID = "aid"
        private const val ARG_BVID = "bvid"
        private const val ARG_OWNER_MID = "owner_mid"
        private const val ARG_ROOT_ID = "root_id"
        private const val ARG_USERNAME = "username"
        private const val ARG_AVATAR = "avatar"
        private const val ARG_MESSAGE = "message"
        private const val ARG_PUBLISH_TIME = "publish_time"
        private const val ARG_REPLY_COUNT = "reply_count"
        private const val ARG_IS_UP = "is_up"
        private const val ARG_LIKE_COUNT = "like_count"
        private const val ARG_INITIAL_REPLY_ID = "initial_reply_id"
        private const val ARG_DIALOG_ID = "dialog_id"
        private const val NESTED_DIALOG_TAG = "video_reply_dialog_sheet"

        fun newInstance(
            aid: Long,
            bvid: String,
            ownerMid: Long,
            rootId: Long,
            username: String,
            avatar: String,
            message: String,
            publishTime: Long,
            replyCount: Long,
            isUp: Boolean,
            likeCount: Long = 0L,
            initialReplyId: Long = 0L,
            dialogId: Long = 0L,
        ) = VideoReplyBottomSheet().apply {
            arguments = Bundle().apply {
                putLong(ARG_AID, aid)
                putString(ARG_BVID, bvid)
                putLong(ARG_OWNER_MID, ownerMid)
                putLong(ARG_ROOT_ID, rootId)
                putString(ARG_USERNAME, username)
                putString(ARG_AVATAR, avatar)
                putString(ARG_MESSAGE, message)
                putLong(ARG_PUBLISH_TIME, publishTime)
                putLong(ARG_REPLY_COUNT, replyCount)
                putBoolean(ARG_IS_UP, isUp)
                putLong(ARG_LIKE_COUNT, likeCount)
                putLong(ARG_INITIAL_REPLY_ID, initialReplyId)
                putLong(ARG_DIALOG_ID, dialogId)
            }
        }
    }
}
