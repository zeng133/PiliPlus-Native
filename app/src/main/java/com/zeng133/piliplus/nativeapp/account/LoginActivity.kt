package com.zeng133.piliplus.nativeapp.account

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Native login entry. QR login follows PiliPlus' official Android-HD TV QR flow;
 * Cookie import uses the same raw Cookie-header format as original PiliPlus.
 */
class LoginActivity : Activity() {
    private lateinit var sessions: AccountSessionStore
    private lateinit var accountRepository: AccountRepository
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var qrImage: ImageView
    private lateinit var status: TextView
    private lateinit var timer: TextView
    private lateinit var page: FrameLayout
    private lateinit var tabButtons: List<Button>
    private var activeTab = 2
    private var authCode: String? = null
    private var leftSeconds = 180
    private var polling = false
    private var pageActive = true

    private val tick = object : Runnable {
        override fun run() {
            if (!pageActive || authCode == null) return
            leftSeconds--
            timer.text = if (leftSeconds > 0) "剩余有效时间：$leftSeconds 秒" else "二维码已过期，请刷新"
            if (leftSeconds <= 0) {
                authCode = null
                return
            }
            if (!polling) pollQr()
            main.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessions = AccountSessionStore(this)
        accountRepository = AccountRepository(sessions, com.zeng133.piliplus.nativeapp.network.BiliHttpClient(sessions))
        render()
        refreshQr()
    }

    private fun render() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
        }
        toolbar.addView(Button(this).apply {
            text = "×"
            textSize = 24f
            setOnClickListener { finish() }
        }, lp(dp(48), dp(52)))
        toolbar.addView(TextView(this).apply {
            text = "登录"
            textSize = 20f
            gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(0, dp(52), 1f))
        root.addView(toolbar, lp(-1, dp(56)))

        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), 0, dp(8), 0)
        }
        tabButtons = listOf("密码", "短信", "扫码", "Cookie").mapIndexed { index, label ->
            Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 14f
                setOnClickListener { selectTab(index) }
                tabBar.addView(this, LinearLayout.LayoutParams(0, dp(48), 1f))
            }
        }
        root.addView(tabBar, lp(-1, dp(48)))
        page = FrameLayout(this)
        root.addView(page, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        selectTab(activeTab)
    }

    private fun selectTab(index: Int) {
        activeTab = index
        tabButtons.forEachIndexed { i, button ->
            button.setTextColor(if (i == index) 0xff1685d5.toInt() else 0xff666666.toInt())
            button.setBackgroundColor(if (i == index) 0x1f1685d5 else 0x00000000)
        }
        when (index) {
            0, 1 -> {
                // Keep the password/SMS workflows in their dedicated native form controller.
                startActivityForResult(
                    android.content.Intent(this, PasswordSmsLoginActivity::class.java).putExtra("login_mode", index),
                    2101
                )
                activeTab = 2
                tabButtons.forEachIndexed { i, button ->
                    button.setTextColor(if (i == 2) 0xff1685d5.toInt() else 0xff666666.toInt())
                    button.setBackgroundColor(if (i == 2) 0x1f1685d5 else 0x00000000)
                }
                showQrPage()
            }
            2 -> showQrPage()
            else -> showCookiePage()
        }
    }

    private fun showQrPage() {
        main.removeCallbacks(tick)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(16), dp(20), dp(24))
        }
        content.addView(TextView(this).apply {
            text = "使用 bilibili 官方 App 扫码登录"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(0xff555555.toInt())
        }, lp(-1, dp(44)))
        timer = TextView(this).apply { textSize = 13f; gravity = Gravity.CENTER; setTextColor(0xff666666.toInt()) }
        content.addView(timer, lp(-1, dp(32)))
        content.addView(Button(this).apply {
            text = "刷新二维码"
            setOnClickListener { refreshQr() }
        }, lp(dp(150), dp(44)))
        qrImage = ImageView(this).apply {
            setBackgroundColor(-1)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        content.addView(qrImage, lp(dp(220), dp(220)))
        status = TextView(this).apply {
            text = "正在获取二维码…"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xff1685d5.toInt())
        }
        content.addView(status, lp(-1, dp(44)))
        content.addView(TextView(this).apply {
            text = "请务必在 PiliPlus 开源仓库等可信渠道下载安装。"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xff888888.toInt())
        }, lp(-1, dp(56)))
        page.removeAllViews()
        page.addView(ScrollView(this).apply { addView(content) }, FrameLayout.LayoutParams(-1, -1))
        if (authCode == null) refreshQr() else main.postDelayed(tick, 1000)
    }

    private fun showCookiePage() {
        main.removeCallbacks(tick)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        content.addView(TextView(this).apply {
            text = "使用 Cookie 登录"
            textSize = 16f
            gravity = Gravity.CENTER
        }, lp(-1, dp(44)))
        content.addView(TextView(this).apply {
            text = "使用 App 端 API 实现的功能将不可用"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(0xff1685d5.toInt())
        }, lp(-1, dp(40)))
        val input = EditText(this).apply {
            hint = "Cookie"
            minLines = 1
            maxLines = 10
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setTextSize(14f)
        }
        content.addView(input, lp(-1, dp(180)))
        content.addView(Button(this).apply {
            text = "登录"
            setOnClickListener {
                val raw = input.text.toString()
                if (raw.isBlank()) return@setOnClickListener
                status.text = "正在验证 Cookie…"
                worker.execute {
                    val result = runCatching { accountRepository.importCookie(raw) }
                    main.post {
                        result.onSuccess {
                            Toast.makeText(this@LoginActivity, "登录成功：${it.name}（${it.mid}）", Toast.LENGTH_LONG).show()
                            setResult(RESULT_OK)
                            finish()
                        }.onFailure { status.text = "Cookie 登录失败：${it.message}" }
                    }
                }
            }
        }, lp(dp(132), dp(48)))
        status = TextView(this).apply { gravity = Gravity.CENTER; textSize = 13f }
        content.addView(status, lp(-1, dp(44)))
        page.removeAllViews()
        page.addView(ScrollView(this).apply { addView(content) }, FrameLayout.LayoutParams(-1, -1))
    }

    private fun refreshQr() {
        authCode = null
        main.removeCallbacks(tick)
        status.text = "正在获取二维码…"
        worker.execute {
            runCatching { QrLoginApi.requestCode() }.onSuccess { result ->
                main.post {
                    if (!pageActive || activeTab != 2) return@post
                    authCode = result.first
                    leftSeconds = 180
                    qrImage.setImageBitmap(makeQr(result.second))
                    status.text = "请使用 bilibili 官方 App 扫码"
                    timer.text = "剩余有效时间：180 秒"
                    main.postDelayed(tick, 1000)
                }
            }.onFailure { error ->
                main.post { if (pageActive && activeTab == 2) status.text = "获取二维码失败：${error.message}" }
            }
        }
    }

    private fun pollQr() {
        val code = authCode ?: return
        polling = true
        worker.execute {
            val result = runCatching { QrLoginApi.poll(code) }
            main.post {
                polling = false
                if (!pageActive || activeTab != 2 || authCode != code) return@post
                result.onSuccess { response ->
                    when (response.optInt("code", -1)) {
                        0 -> {
                            val data = response.optJSONObject("data") ?: return@onSuccess
                            val token = data.optJSONObject("token_info")
                            val cookieInfo = data.optJSONObject("cookie_info")
                            val cookieArray = cookieInfo?.optJSONArray("cookies")
                            if (token == null || cookieArray == null) {
                                status.text = "授权返回数据不完整，请刷新重试"
                                return@onSuccess
                            }
                            val cookies = LinkedHashMap<String, String>()
                            for (i in 0 until cookieArray.length()) {
                                val item = cookieArray.optJSONObject(i) ?: continue
                                cookies[item.optString("name")] = item.optString("value")
                            }
                            val mid = cookies["DedeUserID"]?.takeIf { it.isNotBlank() }
                            val access = token.optString("access_token").takeIf { it.isNotBlank() }
                            if (mid == null || access == null) {
                                status.text = "授权信息缺少 UID 或 access_key"
                                return@onSuccess
                            }
                            val session = AccountSessionStore.Session(
                                id = mid, cookies = cookies, accessKey = access,
                                csrf = cookies["bili_jct"], buvid = cookies["buvid3"], loggedIn = true
                            )
                            sessions.save(session)
                            sessions.setActiveAccount(mid)
                            authCode = null
                            main.removeCallbacks(tick)
                            status.text = "登录成功"
                            Toast.makeText(this, "登录成功：UID $mid", Toast.LENGTH_LONG).show()
                            setResult(RESULT_OK)
                            finish()
                        }
                        86038 -> {
                            authCode = null
                            main.removeCallbacks(tick)
                            status.text = "二维码已过期，请刷新"
                            timer.text = "二维码已过期"
                        }
                        86090 -> status.text = "已扫码，请在手机上确认登录"
                        else -> status.text = response.optString("message", "等待扫码…")
                    }
                }.onFailure { status.text = "轮询失败：${it.message}" }
            }
        }
    }

    private fun showCookieDialog() {
        val input = EditText(this).apply {
            hint = "SESSDATA=...; bili_jct=...; DedeUserID=..."
            minLines = 4
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
            setTextSize(14f)
        }
        AlertDialog.Builder(this)
            .setTitle("使用 Cookie 登录")
            .setMessage("粘贴原版 PiliPlus 格式的 Cookie 请求头")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("验证并登录") { _, _ ->
                val raw = input.text.toString()
                if (raw.isBlank()) return@setPositiveButton
                status.text = "正在验证 Cookie…"
                worker.execute {
                    val result = runCatching { accountRepository.importCookie(raw) }
                    main.post {
                        result.onSuccess {
                            Toast.makeText(this, "登录成功：${it.name}（${it.mid}）", Toast.LENGTH_LONG).show()
                            setResult(RESULT_OK)
                            finish()
                        }.onFailure {
                            status.text = "Cookie 登录失败：${it.message}"
                        }
                    }
                }
            }.show()
    }

    private fun makeQr(value: String): Bitmap {
        val matrix = MultiFormatWriter().encode(
            value, BarcodeFormat.QR_CODE, 480, 480,
            mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M)
        )
        val pixels = IntArray(480 * 480)
        for (y in 0 until 480) for (x in 0 until 480) {
            pixels[y * 480 + x] = if (matrix[x, y]) 0xff000000.toInt() else -1
        }
        return Bitmap.createBitmap(pixels, 480, 480, Bitmap.Config.ARGB_8888)
    }

    private fun lp(width: Int, height: Int) = LinearLayout.LayoutParams(width, height)
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onDestroy() {
        pageActive = false
        main.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        super.onDestroy()
    }
}
