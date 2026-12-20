package com.zeng133.piliplus.nativeapp

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.getSystemService
import androidx.fragment.app.Fragment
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
    private lateinit var replyInput: EditText
    private lateinit var sendButton: TextView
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
    private var targetParentId = 0L
    private var currentPage = 0
    private var totalCount = 0L
    private var hasMore = true
    private var loading = false
    private var sending = false
    private var loadGeneration = 0
    private var errorMessage: String? = null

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
        targetParentId = rootId
        sessions = AccountSessionStore(requireContext())
        repository = ReplyRepository(BiliHttpClient(sessions), sessions)
    }

    override fun onCreateView(inflater: android.view.LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor())
        }
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(14), 0)
        }
        top.addView(TextView(ctx).apply {
            text = "评论详情"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor())
            gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(0, dp(45), 1f))
        top.addView(TextView(ctx).apply {
            text = "关闭"
            textSize = 14f
            setTextColor(secondaryColor())
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(4), 0)
            setOnClickListener { closePanel() }
        }, LinearLayout.LayoutParams(-2, dp(45)))
        root.addView(top, LinearLayout.LayoutParams(-1, dp(45)))
        root.addView(View(ctx).apply { setBackgroundColor(dividerColor()) }, LinearLayout.LayoutParams(-1, dp(1)))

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
        content.addView(rootComment())
        content.addView(View(ctx).apply { setBackgroundColor(if (isNight()) 0xff484848.toInt() else 0xffeeeeee.toInt()) },
            LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(10); bottomMargin = dp(10) })
        val heading = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        countLabel = TextView(ctx).apply {
            text = "相关回复共${rootReplyCount}条"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor())
        }
        heading.addView(countLabel, LinearLayout.LayoutParams(0, -2, 1f))
        heading.addView(TextView(ctx).apply {
            text = "按时间排序"
            textSize = 12f
            setTextColor(secondaryColor())
        })
        content.addView(heading)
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
        scroll.setOnScrollChangeListener { v: NestedScrollView, _, y, _, _ ->
            val child = v.getChildAt(0) ?: return@setOnScrollChangeListener
            if (y + v.height >= child.height - dp(180)) loadReplies(false)
        }
        swipe.addView(scroll, ViewGroup.LayoutParams(-1, -1))
        root.addView(swipe, LinearLayout.LayoutParams(-1, 0, 1f))

        val composer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        replyInput = EditText(ctx).apply {
            textSize = 14f
            maxLines = 1
            filters = arrayOf(InputFilter.LengthFilter(1000))
            hint = "回复 @${rootUsername}"
            setTextColor(textColor())
            setHintTextColor(secondaryColor())
            setPadding(dp(12), 0, dp(12), 0)
            background = rounded(resolveColor(com.google.android.material.R.attr.colorSurface, backgroundColor()), ACCENT, dp(8).toFloat())
        }
        composer.addView(replyInput, LinearLayout.LayoutParams(0, dp(42), 1f))
        sendButton = TextView(ctx).apply {
            text = "发送"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(ACCENT, ACCENT, dp(18).toFloat())
            setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { sendReply() }
        }
        composer.addView(sendButton, LinearLayout.LayoutParams(-2, dp(38)).apply { leftMargin = dp(8) })
        root.addView(composer, LinearLayout.LayoutParams(-1, -2))
        return root
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        super.onViewCreated(view, state)
        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    closePanel()
                }
            },
        )
        loadReplies(true)
    }

    /**
     * This is a persistent bottom sheet hosted by VideoDetailActivity's
     * CoordinatorLayout, not a modal dialog. Hiding it leaves the detail page
     * fully visible and does not dim or recreate the content underneath.
     */
    private fun closePanel() {
        val container = view?.parent as? View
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

    private fun rootComment(): View {
        val ctx = requireContext()
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(14), 0, dp(5)) }
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val avatar = avatar()
        header.addView(avatar, LinearLayout.LayoutParams(dp(34), dp(34)))
        if (rootAvatar.isNotBlank()) NativeImageLoader.get(ctx).load(rootAvatar, avatar, dp(34))
        val identity = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(6), 0) }
        identity.addView(TextView(ctx).apply { text = rootUsername + if (rootIsUp) "  UP" else ""; textSize = 13f; includeFontPadding = false; setTextColor(secondaryColor()) })
        identity.addView(TextView(ctx).apply { text = formatTime(rootPublishTime); textSize = 11f; includeFontPadding = false; setTextColor(secondaryColor()) })
        header.addView(identity, LinearLayout.LayoutParams(0, dp(34), 1f))
        row.addView(header)
        row.addView(TextView(ctx).apply {
            text = rootMessage; textSize = 14f; setTextColor(textColor()); setLineSpacing(dp(7).toFloat(), 1f)
            setOnClickListener { setReplyTarget(rootId, rootUsername) }
        }, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(45); topMargin = dp(10) })
        row.addView(TextView(ctx).apply {
            text = "↩  回复"; textSize = 12f; includeFontPadding = false; setTextColor(secondaryColor())
            setOnClickListener { setReplyTarget(rootId, rootUsername) }
        }, LinearLayout.LayoutParams(-1, dp(32)).apply { leftMargin = dp(38); topMargin = dp(4) })
        return row
    }

    private fun replyView(item: CommentReplyItem): View {
        val ctx = requireContext()
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, dp(5)) }
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val avatar = avatar()
        header.addView(avatar, LinearLayout.LayoutParams(dp(30), dp(30)))
        if (item.avatar.isNotBlank()) NativeImageLoader.get(ctx).load(item.avatar, avatar, dp(30))
        val identity = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(6), 0) }
        identity.addView(TextView(ctx).apply { text = item.username + if (item.isUp) "  UP" else ""; textSize = 13f; includeFontPadding = false; setTextColor(secondaryColor()); maxLines = 1 })
        identity.addView(TextView(ctx).apply { text = formatTime(item.publishTime); textSize = 11f; includeFontPadding = false; setTextColor(secondaryColor()) })
        header.addView(identity, LinearLayout.LayoutParams(0, dp(30), 1f))
        row.addView(header)
        row.addView(TextView(ctx).apply {
            text = item.message; textSize = 14f; setTextColor(textColor()); setLineSpacing(dp(6).toFloat(), 1f)
            setOnClickListener { setReplyTarget(item.id, item.username) }
        }, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(40); topMargin = dp(8) })
        val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        actions.addView(TextView(ctx).apply {
            text = "↩  回复"; textSize = 12f; includeFontPadding = false; setTextColor(secondaryColor())
            setOnClickListener { setReplyTarget(item.id, item.username) }
        }, LinearLayout.LayoutParams(-2, dp(30)))
        actions.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        if (item.likeCount > 0) actions.addView(TextView(ctx).apply {
            text = "♡  ${item.likeCount}"; textSize = 12f; includeFontPadding = false; setTextColor(secondaryColor())
        }, LinearLayout.LayoutParams(-2, dp(30)))
        row.addView(actions, LinearLayout.LayoutParams(-1, dp(30)).apply { leftMargin = dp(34) })
        row.addView(View(ctx).apply { setBackgroundColor(dividerColor()) }, LinearLayout.LayoutParams(-1, 1).apply { leftMargin = dp(40) })
        return row
    }

    private fun renderReplies() {
        if (!::replyList.isInitialized) return
        replyList.removeAllViews()
        countLabel.text = "相关回复共${totalCount.takeIf { it > 0 } ?: rootReplyCount}条"
        status.visibility = View.GONE
        replies.forEach { replyList.addView(replyView(it)) }
        when {
            replies.isEmpty() && !loading && !errorMessage.isNullOrBlank() -> showStatus(errorMessage!!, true) { loadReplies(true) }
            replies.isEmpty() && !loading -> showStatus("还没有人回复，来抢沙发吧", false)
            loading -> showStatus("正在加载更多回复…", false)
            !errorMessage.isNullOrBlank() -> showStatus("加载失败，点击重试", true) { loadReplies(false) }
            hasMore -> showStatus("加载更多回复", true) { loadReplies(false) }
            else -> showStatus("没有更多回复了", false)
        }
    }

    private fun showStatus(message: String, clickable: Boolean, action: (() -> Unit)? = null) {
        status.text = message
        status.visibility = View.VISIBLE
        status.isClickable = clickable
        status.setTextColor(if (clickable) ACCENT else secondaryColor())
        status.setOnClickListener { action?.invoke() }
    }

    private fun loadReplies(refresh: Boolean) {
        if (!::swipe.isInitialized || loading || (!refresh && !hasMore)) return
        loading = true
        errorMessage = null
        if (refresh) { currentPage = 0; replies.clear(); hasMore = true; totalCount = rootReplyCount }
        val page = if (refresh) 1 else currentPage + 1
        val generation = ++loadGeneration
        swipe.isRefreshing = refresh
        if (replies.isEmpty()) showStatus("正在加载回复…", false) else renderReplies()
        val accountId = sessions.activeAccountId()
        io.execute {
            val result = runCatching { repository.loadReplies(aid, rootId, page, accountId, ownerMid) }
            main.post {
                if (!isAdded || generation != loadGeneration || view == null) return@post
                loading = false
                swipe.isRefreshing = false
                result.onSuccess {
                    if (refresh) replies.clear()
                    replies.addAll(it.items)
                    currentPage = it.page
                    if (it.totalCount > 0) totalCount = it.totalCount
                    hasMore = it.hasMore
                    errorMessage = null
                }.onFailure { errorMessage = it.message ?: "回复加载失败" }
                renderReplies()
            }
        }
    }

    private fun setReplyTarget(parentId: Long, username: String) {
        targetParentId = parentId.takeIf { it > 0 } ?: rootId
        replyInput.hint = "回复 @${username.ifBlank { rootUsername }}"
        replyInput.requestFocus()
        requireContext().getSystemService<InputMethodManager>()?.showSoftInput(replyInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun sendReply() {
        if (sending) return
        val message = replyInput.text?.toString()?.trim().orEmpty()
        if (message.isBlank()) { replyInput.error = "回复内容不能为空"; return }
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) { Toast.makeText(requireContext(), "请先登录 Bilibili 账号", Toast.LENGTH_SHORT).show(); return }
        sending = true
        sendButton.isEnabled = false
        io.execute {
            val result = runCatching { repository.addReply(aid, rootId, targetParentId, message, accountId, bvid) }
            main.post {
                if (!isAdded || view == null) return@post
                sending = false
                sendButton.isEnabled = true
                result.onSuccess {
                    replyInput.text?.clear()
                    targetParentId = rootId
                    replyInput.hint = "回复 @${rootUsername}"
                    Toast.makeText(requireContext(), "回复成功", Toast.LENGTH_SHORT).show()
                    loadReplies(true)
                }.onFailure { Toast.makeText(requireContext(), it.message ?: "回复发送失败", Toast.LENGTH_LONG).show() }
            }
        }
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

    override fun onDestroyView() { loadGeneration++; super.onDestroyView() }
    override fun onDestroy() { loadGeneration++; io.shutdownNow(); super.onDestroy() }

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

        fun newInstance(aid: Long, bvid: String, ownerMid: Long, rootId: Long, username: String,
                        avatar: String, message: String, publishTime: Long, replyCount: Long, isUp: Boolean) =
            VideoReplyBottomSheet().apply {
                arguments = Bundle().apply {
                    putLong(ARG_AID, aid); putString(ARG_BVID, bvid); putLong(ARG_OWNER_MID, ownerMid)
                    putLong(ARG_ROOT_ID, rootId); putString(ARG_USERNAME, username); putString(ARG_AVATAR, avatar)
                    putString(ARG_MESSAGE, message); putLong(ARG_PUBLISH_TIME, publishTime)
                    putLong(ARG_REPLY_COUNT, replyCount); putBoolean(ARG_IS_UP, isUp)
                }
            }
    }
}
