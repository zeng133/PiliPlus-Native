package com.zeng133.piliplus.nativeapp

import android.app.Activity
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
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.NestedScrollView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.data.CommentReplyItem
import com.zeng133.piliplus.nativeapp.data.ReplyRepository
import com.zeng133.piliplus.nativeapp.nativeui.NativeImageLoader
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Native two-level reply page corresponding to PiliPlus VideoReplyReplyPanel. */
class ReplyDetailActivity : Activity() {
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        aid = intent.getLongExtra(EXTRA_AID, 0L)
        ownerMid = intent.getLongExtra(EXTRA_OWNER_MID, 0L)
        rootId = intent.getLongExtra(EXTRA_ROOT_ID, 0L)
        bvid = intent.getStringExtra(EXTRA_BVID).orEmpty()
        rootUsername = intent.getStringExtra(EXTRA_USERNAME).orEmpty().ifBlank { "用户" }
        rootAvatar = intent.getStringExtra(EXTRA_AVATAR).orEmpty()
        rootMessage = intent.getStringExtra(EXTRA_MESSAGE).orEmpty()
        rootPublishTime = intent.getLongExtra(EXTRA_PUBLISH_TIME, 0L)
        rootReplyCount = intent.getLongExtra(EXTRA_REPLY_COUNT, 0L)
        rootIsUp = intent.getBooleanExtra(EXTRA_IS_UP, false)
        targetParentId = rootId

        if (aid <= 0L || rootId <= 0L) {
            finish()
            return
        }

        sessions = AccountSessionStore(this)
        repository = ReplyRepository(BiliHttpClient(sessions), sessions)
        buildPage()
        loadReplies(refresh = true)
    }

    private fun buildPage() {
        val backgroundColor = resolveColor(android.R.attr.colorBackground, 0xfff7f7f7.toInt())
        val textColor = resolveColor(android.R.attr.textColorPrimary, 0xff212121.toInt())
        val secondary = resolveColor(android.R.attr.textColorSecondary, 0xff777777.toInt())

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
        }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(16), 0)
        }
        toolbar.addView(
            NativeBackButton(this) { finish() },
            LinearLayout.LayoutParams(dp(44), dp(52)),
        )
        toolbar.addView(
            TextView(this).apply {
                text = "评论详情"
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(textColor)
                gravity = Gravity.CENTER_VERTICAL
            },
            LinearLayout.LayoutParams(0, dp(52), 1f),
        )
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(52)))

        val body = FrameLayout(this)
        swipe = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(COLOR_ACCENT)
            setOnRefreshListener { loadReplies(refresh = true) }
        }
        scroll = NestedScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(20))
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        content.addView(buildRootComment(textColor, secondary))
        content.addView(View(this).apply {
            setBackgroundColor(if (isNightMode()) 0xff484848.toInt() else 0xffeeeeee.toInt())
        }, LinearLayout.LayoutParams(-1, dp(6)).apply {
            topMargin = dp(10)
            bottomMargin = dp(10)
        })
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(2))
        }
        countLabel = TextView(this).apply {
            text = "相关回复共${rootReplyCount}条"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
        }
        heading.addView(countLabel, LinearLayout.LayoutParams(0, -2, 1f))
        heading.addView(TextView(this).apply {
            text = "按时间排序"
            textSize = 12f
            setTextColor(secondary)
        })
        content.addView(heading)

        status = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            setPadding(dp(8), dp(24), dp(8), dp(24))
            visibility = View.GONE
        }
        content.addView(status, LinearLayout.LayoutParams(-1, -2))

        replyList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        content.addView(replyList)
        scroll.addView(content, ViewGroup.LayoutParams(-1, -2))
        scroll.setOnScrollChangeListener { view: NestedScrollView, _, scrollY, _, _ ->
            val child = view.getChildAt(0) ?: return@setOnScrollChangeListener
            if (scrollY + view.height >= child.height - dp(180)) {
                loadReplies(refresh = false)
            }
        }
        swipe.addView(
            scroll,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        body.addView(swipe, FrameLayout.LayoutParams(-1, -1))
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))

        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(backgroundColor)
        }
        replyInput = EditText(this).apply {
            textSize = 14f
            maxLines = 1
            filters = arrayOf(InputFilter.LengthFilter(1000))
            hint = "回复 @${rootUsername}"
            setTextColor(textColor)
            setHintTextColor(secondary)
            setPadding(dp(12), 0, dp(12), 0)
            background = roundedBackground(
                resolveColor(com.google.android.material.R.attr.colorSurface, backgroundColor),
                COLOR_ACCENT,
                dp(8).toFloat(),
            )
        }
        composer.addView(replyInput, LinearLayout.LayoutParams(0, dp(42), 1f))
        sendButton = TextView(this).apply {
            text = "发送"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = roundedBackground(COLOR_ACCENT, COLOR_ACCENT, dp(18).toFloat())
            setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { sendReply() }
        }
        composer.addView(
            sendButton,
            LinearLayout.LayoutParams(-2, dp(38)).apply { leftMargin = dp(8) },
        )
        root.addView(composer, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    private fun buildRootComment(textColor: Int, secondary: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(14), 0, dp(5))
            isClickable = true
            isFocusable = true
            setOnClickListener { setReplyTarget(rootId, rootUsername) }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val avatar = avatarView(dp(34))
        header.addView(avatar, LinearLayout.LayoutParams(dp(34), dp(34)))
        if (rootAvatar.isNotBlank()) NativeImageLoader.get(this).load(rootAvatar, avatar, dp(34))
        val identity = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(6), 0)
        }
        identity.addView(TextView(this).apply {
            text = rootUsername + if (rootIsUp) "  UP" else ""
            textSize = 13f
            includeFontPadding = false
            setTextColor(secondary)
        })
        identity.addView(TextView(this).apply {
            text = formatTime(rootPublishTime)
            textSize = 11f
            includeFontPadding = false
            setTextColor(secondary)
        })
        header.addView(identity, LinearLayout.LayoutParams(0, dp(34), 1f))
        row.addView(header)

        row.addView(TextView(this).apply {
            text = rootMessage
            textSize = 14f
            setTextColor(textColor)
            setLineSpacing(dp(7).toFloat(), 1f)
            setOnClickListener { setReplyTarget(rootId, rootUsername) }
        }, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(45)
            topMargin = dp(10)
        })
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@ReplyDetailActivity).apply {
                text = "↩  回复"
                textSize = 12f
                includeFontPadding = false
                setTextColor(secondary)
                setOnClickListener { setReplyTarget(rootId, rootUsername) }
            }, LinearLayout.LayoutParams(-2, dp(32)))
            addView(View(this@ReplyDetailActivity), LinearLayout.LayoutParams(0, 1, 1f))
        }, LinearLayout.LayoutParams(-1, dp(32)).apply {
            leftMargin = dp(38)
            topMargin = dp(4)
        })
        return row
    }

    private fun renderReplies() {
        replyList.removeAllViews()
        countLabel.text = "相关回复共${totalCount.takeIf { it > 0L } ?: rootReplyCount}条"

        if (replies.isEmpty() && !loading && !errorMessage.isNullOrBlank()) {
            showStatus(errorMessage.orEmpty(), clickable = true) { loadReplies(refresh = true) }
            return
        }
        if (replies.isEmpty() && !loading) {
            showStatus("还没有人回复，来抢沙发吧", clickable = false)
            return
        }
        status.visibility = View.GONE
        replies.forEach { reply ->
            replyList.addView(replyView(reply))
        }
        when {
            loading -> showStatus("正在加载更多回复…", clickable = false)
            !errorMessage.isNullOrBlank() -> showStatus("加载失败，点击重试", clickable = true) {
                loadReplies(refresh = false)
            }
            hasMore -> showStatus("加载更多回复", clickable = true) { loadReplies(refresh = false) }
            replies.isNotEmpty() -> showStatus("没有更多回复了", clickable = false)
        }
    }

    private var errorMessage: String? = null

    private fun showStatus(message: String, clickable: Boolean, action: (() -> Unit)? = null) {
        status.text = message
        status.visibility = View.VISIBLE
        status.isClickable = clickable
        status.setTextColor(if (clickable) COLOR_ACCENT else resolveColor(android.R.attr.textColorSecondary, 0xff777777.toInt()))
        status.setOnClickListener { action?.invoke() }
    }

    private fun replyView(reply: CommentReplyItem): View {
        val textColor = resolveColor(android.R.attr.textColorPrimary, 0xff212121.toInt())
        val secondary = resolveColor(android.R.attr.textColorSecondary, 0xff777777.toInt())
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(14), 0, dp(5))
            isClickable = true
            isFocusable = true
            setOnClickListener { setReplyTarget(reply.id, reply.username) }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val avatar = avatarView(dp(34))
        header.addView(avatar, LinearLayout.LayoutParams(dp(34), dp(34)))
        if (reply.avatar.isNotBlank()) NativeImageLoader.get(this).load(reply.avatar, avatar, dp(34))
        val identity = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(6), 0)
        }
        identity.addView(TextView(this).apply {
            text = reply.username + if (reply.isUp) "  UP" else ""
            textSize = 13f
            includeFontPadding = false
            setTextColor(secondary)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        identity.addView(TextView(this).apply {
            text = formatTime(reply.publishTime)
            textSize = 11f
            includeFontPadding = false
            setTextColor(secondary)
        })
        header.addView(identity, LinearLayout.LayoutParams(0, dp(34), 1f))
        row.addView(header)

        row.addView(TextView(this).apply {
            text = reply.message
            textSize = 14f
            setTextColor(textColor)
            setLineSpacing(dp(7).toFloat(), 1f)
            setOnClickListener { setReplyTarget(reply.id, reply.username) }
        }, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(45)
            topMargin = dp(10)
        })

        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@ReplyDetailActivity).apply {
                text = "↩  回复"
                textSize = 12f
                includeFontPadding = false
                setTextColor(secondary)
                setOnClickListener { setReplyTarget(reply.id, reply.username) }
            }, LinearLayout.LayoutParams(-2, dp(32)))
            addView(View(this@ReplyDetailActivity), LinearLayout.LayoutParams(0, 1, 1f))
            if (reply.likeCount > 0L) {
                addView(TextView(this@ReplyDetailActivity).apply {
                    text = "♡ ${reply.likeCount}"
                    textSize = 12f
                    includeFontPadding = false
                    setTextColor(secondary)
                    gravity = Gravity.CENTER_VERTICAL
                }, LinearLayout.LayoutParams(-2, dp(32)))
            }
        }, LinearLayout.LayoutParams(-1, dp(32)).apply {
            leftMargin = dp(38)
            topMargin = dp(4)
        })

        row.addView(View(this).apply {
            setBackgroundColor(if (isNightMode()) 0x33414141 else 0x22e8e8e8)
        }, LinearLayout.LayoutParams(-1, 1).apply {
            leftMargin = dp(45)
        })
        return row
    }

    private fun avatarView(size: Int): ImageView = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xff999999.toInt())
        }
        clipToOutline = true
    }

    private fun loadReplies(refresh: Boolean) {
        if (loading) {
            if (refresh) swipe.isRefreshing = false
            return
        }
        if (!refresh && !hasMore) return
        loading = true
        errorMessage = null
        if (refresh) {
            currentPage = 0
            replies.clear()
            hasMore = true
            totalCount = rootReplyCount
        }
        val requestedPage = if (refresh) 1 else currentPage + 1
        val generation = ++loadGeneration
        swipe.isRefreshing = refresh
        if (replies.isEmpty()) showStatus("正在加载回复…", clickable = false) else renderReplies()
        val accountId = sessions.activeAccountId()
        io.execute {
            val result = runCatching {
                repository.loadReplies(
                    aid = aid,
                    rootId = rootId,
                    page = requestedPage,
                    accountId = accountId,
                    ownerMid = ownerMid,
                )
            }
            main.post {
                if (isFinishing || isDestroyed || generation != loadGeneration) return@post
                loading = false
                swipe.isRefreshing = false
                result.onSuccess { page ->
                    if (refresh) replies.clear()
                    replies.addAll(page.items)
                    currentPage = page.page
                    if (page.totalCount > 0L) totalCount = page.totalCount
                    hasMore = page.hasMore
                    errorMessage = null
                }.onFailure {
                    errorMessage = it.message ?: "回复加载失败"
                    Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
                }
                renderReplies()
            }
        }
    }

    private fun setReplyTarget(parentId: Long, username: String) {
        targetParentId = parentId.takeIf { it > 0L } ?: rootId
        replyInput.hint = "回复 @${username.ifBlank { rootUsername }}"
        replyInput.requestFocus()
        val inputMethod = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        inputMethod?.showSoftInput(replyInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun sendReply() {
        if (sending) return
        val message = replyInput.text?.toString()?.trim().orEmpty()
        if (message.isBlank()) {
            replyInput.error = "回复内容不能为空"
            return
        }
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            Toast.makeText(this, "请先登录 Bilibili 账号", Toast.LENGTH_SHORT).show()
            return
        }
        sending = true
        sendButton.isEnabled = false
        sendButton.alpha = 0.55f
        io.execute {
            val result = runCatching {
                repository.addReply(
                    aid = aid,
                    rootId = rootId,
                    parentId = targetParentId,
                    message = message,
                    accountId = accountId,
                    bvid = bvid,
                )
            }
            main.post {
                if (isFinishing || isDestroyed) return@post
                sending = false
                sendButton.isEnabled = true
                sendButton.alpha = 1f
                result.onSuccess {
                    replyInput.text?.clear()
                    targetParentId = rootId
                    replyInput.hint = "回复 @${rootUsername}"
                    Toast.makeText(this, "回复成功", Toast.LENGTH_SHORT).show()
                    loadReplies(refresh = true)
                }.onFailure {
                    Toast.makeText(this, it.message ?: "回复发送失败", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun roundedBackground(fill: Int, stroke: Int, radius: Float) =
        GradientDrawable().apply {
            cornerRadius = radius
            setColor(fill)
            if (stroke != 0) setStroke(dp(1), stroke)
        }

    private fun resolveColor(attribute: Int, fallback: Int): Int {
        val value = android.util.TypedValue()
        if (!theme.resolveAttribute(attribute, value, true)) return fallback
        return if (value.resourceId != 0) getColor(value.resourceId) else value.data
    }

    private fun formatTime(timestamp: Long): String {
        if (timestamp <= 0L) return ""
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            .format(Date(timestamp * 1000L))
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and 0x30) == 0x20

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onDestroy() {
        loadGeneration++
        io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_AID = "comment_aid"
        const val EXTRA_BVID = "comment_bvid"
        const val EXTRA_OWNER_MID = "comment_owner_mid"
        const val EXTRA_ROOT_ID = "comment_root_id"
        const val EXTRA_USERNAME = "comment_username"
        const val EXTRA_AVATAR = "comment_avatar"
        const val EXTRA_MESSAGE = "comment_message"
        const val EXTRA_PUBLISH_TIME = "comment_publish_time"
        const val EXTRA_REPLY_COUNT = "comment_reply_count"
        const val EXTRA_IS_UP = "comment_is_up"
        private const val COLOR_ACCENT = 0xff00a1d6.toInt()
    }
}
