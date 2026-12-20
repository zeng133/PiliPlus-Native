package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.data.ReplyRepository
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import java.util.concurrent.Executors

/**
 * Standalone reply editor matching PiliPlus' ReplyPage route:
 * the thread panel stays behind this page and refreshes only after success.
 */
class ReplyComposerActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var sessions: AccountSessionStore
    private lateinit var repository: ReplyRepository
    private lateinit var editor: EditText
    private lateinit var sendButton: TextView
    private var sending = false
    private var aid = 0L
    private var rootId = 0L
    private var parentId = 0L
    private var bvid = ""
    private var username = ""

    private val isDark: Boolean
        get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    private val primary: Int get() = if (isDark) 0xffffffff.toInt() else 0xff212121.toInt()
    private val secondary: Int get() = if (isDark) 0xffbdbdbd.toInt() else 0xff666666.toInt()
    private val backgroundColor: Int get() = if (isDark) 0xff303030.toInt() else 0xfffafafa.toInt()
    private val cardColor: Int get() = if (isDark) 0xff383838.toInt() else 0xffffffff.toInt()
    private val accent: Int get() = 0xff00a1d6.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        aid = intent.getLongExtra(EXTRA_AID, 0L)
        rootId = intent.getLongExtra(EXTRA_ROOT_ID, 0L)
        parentId = intent.getLongExtra(EXTRA_PARENT_ID, rootId)
        bvid = intent.getStringExtra(EXTRA_BVID).orEmpty()
        username = intent.getStringExtra(EXTRA_USERNAME).orEmpty().ifBlank { "用户" }
        if (aid <= 0L || rootId <= 0L || parentId <= 0L) {
            Toast.makeText(this, "回复目标无效", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        sessions = AccountSessionStore(this)
        repository = ReplyRepository(BiliHttpClient(sessions), sessions)
        if (sessions.activeAccountId().isNullOrBlank()) {
            Toast.makeText(this, "请先登录 Bilibili 账号", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        buildPage()
        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE,
        )
        editor.requestFocus()
    }

    private fun buildPage() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(16), 0)
        }
        toolbar.addView(TextView(this).apply {
            text = "取消"
            textSize = 15f
            setTextColor(secondary)
            gravity = Gravity.CENTER
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(56), dp(56)))
        toolbar.addView(TextView(this).apply {
            text = "回复 @" + username
            textSize = 17f
            setTextColor(primary)
            gravity = Gravity.CENTER_VERTICAL
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, dp(56), 1f))
        sendButton = TextView(this).apply {
            text = "发送"
            textSize = 15f
            setTextColor(accent)
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(8), 0)
            setOnClickListener { submit() }
        }
        toolbar.addView(sendButton, LinearLayout.LayoutParams(-2, dp(56)))
        root.addView(toolbar)

        root.addView(View(this).apply {
            setBackgroundColor(if (isDark) 0xff454545.toInt() else 0xffe6e6e6.toInt())
        }, LinearLayout.LayoutParams(-1, dp(1)))

        editor = EditText(this).apply {
            textSize = 16f
            gravity = Gravity.TOP or Gravity.START
            minLines = 5
            maxLines = 12
            hint = "善语结善缘，恶言伤人心"
            setTextColor(primary)
            setHintTextColor(secondary)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(cardColor)
                setStroke(dp(1), if (isDark) 0xff555555.toInt() else 0xffdddddd.toInt())
            }
        }
        root.addView(editor, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            setMargins(dp(12), dp(12), dp(12), dp(12))
        })

        root.addView(TextView(this).apply {
            text = "回复内容将发送到当前评论楼层"
            textSize = 12f
            setTextColor(secondary)
            setPadding(dp(16), dp(4), dp(16), dp(14))
        }, LinearLayout.LayoutParams(-1, -2))

        setContentView(root)
    }

    private fun submit() {
        if (sending) return
        val message = editor.text?.toString()?.trim().orEmpty()
        if (message.isBlank()) {
            editor.error = "回复内容不能为空"
            return
        }
        if (message.length > 1000) {
            editor.error = "回复内容不能超过 1000 字"
            return
        }
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            Toast.makeText(this, "请先登录 Bilibili 账号", Toast.LENGTH_SHORT).show()
            return
        }
        sending = true
        sendButton.isEnabled = false
        sendButton.text = "发送中…"
        io.execute {
            val result = runCatching {
                repository.addReply(aid, rootId, parentId, message, accountId, bvid)
            }
            main.post {
                if (isFinishing || isDestroyed) return@post
                sending = false
                sendButton.isEnabled = true
                sendButton.text = "发送"
                result.onSuccess {
                    setResult(RESULT_OK)
                    Toast.makeText(this, "回复成功", Toast.LENGTH_SHORT).show()
                    finish()
                }.onFailure {
                    Toast.makeText(this, it.message ?: "回复发送失败", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_AID = "reply_aid"
        const val EXTRA_BVID = "reply_bvid"
        const val EXTRA_ROOT_ID = "reply_root_id"
        const val EXTRA_PARENT_ID = "reply_parent_id"
        const val EXTRA_USERNAME = "reply_username"
    }
}
