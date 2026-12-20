package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.data.ReplyRepository
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import java.util.concurrent.Executors

/**
 * Native equivalent of PiliPlus ReplyPage / PublishRoute.
 *
 * The comment-thread panel remains behind this translucent Activity. A
 * bottom-aligned editor panel slides in, while this window dims the page
 * beneath it, matching the original publishing route rather than embedding
 * an input field in the thread sheet.
 */
class ReplyComposerActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var sessions: AccountSessionStore
    private lateinit var repository: ReplyRepository
    private lateinit var editor: EditText
    private lateinit var sendButton: TextView
    private lateinit var emojiPanel: LinearLayout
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
    private val surface: Int get() = if (isDark) 0xff303030.toInt() else 0xfffafafa.toInt()
    private val accent: Int get() = 0xff00a1d6.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(0.5f)
        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE,
        )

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
        editor.requestFocus()
    }

    private fun buildPage() {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            setOnClickListener { finish() }
        }
        val panelWidth = minOf(
            resources.displayMetrics.widthPixels,
            dp(640),
        )
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(0, dp(12), 0, 0)
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(
                    dp(12).toFloat(), dp(12).toFloat(),
                    dp(12).toFloat(), dp(12).toFloat(),
                    0f, 0f, 0f, 0f,
                )
                setColor(surface)
            }
        }

        editor = EditText(this).apply {
            textSize = 16f
            gravity = Gravity.TOP or Gravity.START
            minLines = 4
            maxLines = 8
            hint = "回复 @" + username
            setTextColor(primary)
            setHintTextColor(secondary)
            setPadding(dp(15), dp(4), dp(15), dp(10))
            setBackgroundColor(Color.TRANSPARENT)
            setSingleLine(false)
        }
        panel.addView(editor, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(15), 0, dp(15), dp(10))
        })

        panel.addView(View(this).apply {
            setBackgroundColor(if (isDark) 0x33444444 else 0x22dddddd)
        }, LinearLayout.LayoutParams(-1, dp(1)))

        emojiPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
        }
        listOf("😀", "😂", "🥰", "😭", "👍", "🎉", "✨", "❤️").forEach { emoji ->
            emojiPanel.addView(TextView(this).apply {
                text = emoji
                textSize = 22f
                gravity = Gravity.CENTER
                setOnClickListener { insertText(emoji) }
            }, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        panel.addView(emojiPanel, LinearLayout.LayoutParams(-1, -2))

        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
        }
        tools.addView(toolButton("☺", "表情") {
            emojiPanel.visibility = if (emojiPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        })
        tools.addView(toolButton("@", "提及用户") {
            insertText("@")
            Toast.makeText(this, "已插入 @；用户选择器尚未迁移", Toast.LENGTH_SHORT).show()
        })
        tools.addView(toolButton("ƒx", "公式") {
            insertFormula()
        })
        tools.addView(toolButton("+", "更多") {
            showMoreMenu(it)
        })
        tools.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        sendButton = TextView(this).apply {
            text = "发送"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(9), dp(20), dp(9))
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(accent)
            }
            setOnClickListener { submit() }
        }
        tools.addView(sendButton, LinearLayout.LayoutParams(-2, dp(38)))
        panel.addView(tools, LinearLayout.LayoutParams(-1, dp(52)))

        val params = FrameLayout.LayoutParams(panelWidth, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        overlay.addView(panel, params)
        setContentView(overlay)
    }

    private fun toolButton(symbol: String, description: String, action: (View) -> Unit): TextView {
        return TextView(this).apply {
            text = symbol
            textSize = if (symbol == "ƒx") 17f else 21f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            contentDescription = description
            setPadding(dp(7), 0, dp(7), 0)
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x2200a1d6),
                null,
                null,
            )
            setOnClickListener(action)
        }
    }

    private fun showMoreMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add("插入空格").setOnMenuItemClickListener {
                insertText(" ")
                true
            }
            menu.add("清空草稿").setOnMenuItemClickListener {
                editor.text?.clear()
                true
            }
            show()
        }
    }

    private fun insertText(value: String) {
        val text = editor.text ?: return
        val start = editor.selectionStart.coerceAtLeast(0)
        val end = editor.selectionEnd.coerceAtLeast(start)
        text.replace(start, end, value)
    }

    private fun insertFormula() {
        val text = editor.text ?: return
        val start = editor.selectionStart.coerceAtLeast(0)
        val end = editor.selectionEnd.coerceAtLeast(start)
        val token = "\$\$"
        text.replace(start, end, token)
        editor.setSelection((start + 1).coerceAtMost(editor.length()))
    }

    private fun submit() {
        if (sending) return
        val rawMessage = editor.text?.toString()?.trim().orEmpty()
        if (rawMessage.isBlank()) {
            editor.error = "回复内容不能为空"
            return
        }
        if (rawMessage.length > 1000) {
            editor.error = "回复内容不能超过 1000 字"
            return
        }
        val accountId = sessions.activeAccountId()
        if (accountId.isNullOrBlank()) {
            Toast.makeText(this, "请先登录 Bilibili 账号", Toast.LENGTH_SHORT).show()
            return
        }
        // Original ReplyPage prefixes the addressed user for second-floor
        // replies; a reply directly to the root floor remains unprefixed.
        val message = if (parentId != rootId) {
            "回复 @$username : $rawMessage"
        } else {
            rawMessage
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
