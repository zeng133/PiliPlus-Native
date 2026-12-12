package com.zeng133.piliplus.nativeapp.account

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.concurrent.Executors

/** Password and SMS login screens ported from original PiliPlus Android-HD flow. */
class PasswordSmsLoginActivity : Activity() {
    private val api = LoginApi()
    private lateinit var sessions: AccountSessionStore
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private val countries = listOf(
        "中国大陆 +86" to 86, "中国香港 +852" to 852, "中国澳门 +853" to 853,
        "中国台湾 +886" to 886, "日本 +81" to 81, "美国 +1" to 1,
        "加拿大 +1" to 1, "新加坡 +65" to 65, "韩国 +82" to 82,
        "英国 +44" to 44, "澳大利亚 +61" to 61, "马来西亚 +60" to 60,
        "法国 +33" to 33, "德国 +49" to 49, "意大利 +39" to 39,
        "俄罗斯 +7" to 7, "新西兰 +64" to 64
    )
    private var countryId = 86
    private var captchaKey = ""
    private var cooldown = 0
    private var active = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessions = AccountSessionStore(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        root.addView(TextView(this).apply { text = "账号登录"; textSize = 22f }, lp(-1, dp(52)))
        status = TextView(this).apply { text = "选择登录方式"; textSize = 14f }
        root.addView(status, lp(-1, dp(42)))
        root.addView(Button(this).apply {
            text = "账号密码登录"
            setOnClickListener { showPasswordDialog() }
        }, lp(-1, dp(50)))
        root.addView(Button(this).apply {
            text = "短信验证码登录"
            setOnClickListener { showSmsDialog() }
        }, lp(-1, dp(50)))
        setContentView(root)
    }

    private fun showPasswordDialog() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), 0)
        }
        val username = EditText(this).apply { hint = "手机号 / 邮箱 / 用户名" }
        val password = EditText(this).apply { hint = "密码"; inputType = 129 }
        form.addView(username, lp(-1, dp(52)))
        form.addView(password, lp(-1, dp(52)))
        val dialog = AlertDialog.Builder(this).setTitle("账号密码登录").setView(form)
            .setNegativeButton("取消", null).setPositiveButton("登录", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val user = username.text.toString().trim()
                val pass = password.text.toString()
                if (user.isBlank() || pass.isBlank()) {
                    toast("请输入账号和密码")
                    return@setOnClickListener
                }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                status.text = "正在获取公钥并进行 RSA 加密…"
                worker.execute {
                    val result = runCatching { api.passwordLogin(user, pass) }
                    main.post {
                        if (!active) return@post
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        result.onSuccess { handlePassword(it, user, pass) }
                            .onFailure { status.text = "登录请求失败：${it.message}" }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun handlePassword(result: LoginApi.ApiResult, username: String, password: String) {
        if (result.code == 0) {
            val data = result.data ?: run { status.text = "登录接口未返回身份信息"; return }
            if (data.optInt("status") == 2) {
                status.text = "账号触发安全风控，需要绑定手机号验证；该安全中心分支尚未完成"
                toast(status.text.toString())
            } else if (saveAccount(data)) {
                toast("登录成功")
                finishOk()
            } else status.text = "登录成功响应缺少 token_info 或 cookie_info"
            return
        }
        if (result.code == -105) {
            val url = result.data?.optString("url").orEmpty()
            val uri = android.net.Uri.parse(url)
            val gt = uri.getQueryParameter("gee_gt").orEmpty()
            val challenge = uri.getQueryParameter("gee_challenge").orEmpty()
            val token = uri.getQueryParameter("recaptcha_token").orEmpty()
            if (gt.isBlank() || challenge.isBlank() || token.isBlank()) {
                status.text = "服务器要求极验验证，但没有返回完整参数"
                return
            }
            showGeeTest(gt, challenge) { validate ->
                validate.put("recaptcha_token", token)
                worker.execute {
                    val retried = runCatching { api.passwordLogin(username, password, validate) }
                    main.post {
                        retried.onSuccess { handlePassword(it, username, password) }
                            .onFailure { status.text = "验证后登录失败：${it.message}" }
                    }
                }
            }
        } else status.text = "登录失败（${result.code}）：${result.message}"
    }

    private fun showSmsDialog() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), 0)
        }
        val country = Button(this).apply { text = countries.first().first }
        country.setOnClickListener {
            AlertDialog.Builder(this).setTitle("选择国家或地区")
                .setItems(countries.map { it.first }.toTypedArray()) { _, which ->
                    countryId = countries[which].second
                    country.text = countries[which].first
                }.show()
        }
        val phone = EditText(this).apply { hint = "手机号"; inputType = 3 }
        val code = EditText(this).apply { hint = "短信验证码"; inputType = 2 }
        val send = Button(this).apply {
            text = "获取验证码"
            setOnClickListener {
                val tel = phone.text.toString().trim()
                if (tel.isBlank()) toast("请输入手机号")
                else if (cooldown > 0) toast("请等待 $cooldown 秒")
                else requestSms(tel, this)
            }
        }
        form.addView(country, lp(-1, dp(46)))
        form.addView(phone, lp(-1, dp(52)))
        form.addView(code, lp(-1, dp(52)))
        form.addView(send, lp(-1, dp(48)))
        val dialog = AlertDialog.Builder(this).setTitle("短信验证码登录").setView(form)
            .setNegativeButton("取消", null).setPositiveButton("登录", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val tel = phone.text.toString().trim()
                val sms = code.text.toString().trim()
                if (tel.isBlank() || sms.isBlank() || captchaKey.isBlank()) {
                    toast("请先获取验证码并填写手机号、验证码")
                    return@setOnClickListener
                }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                worker.execute {
                    val result = runCatching { api.smsLogin(countryId, tel, sms, captchaKey) }
                    main.post {
                        if (!active) return@post
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        result.onSuccess {
                            if (it.code == 0 && it.data != null && saveAccount(it.data)) {
                                toast("短信登录成功")
                                finishOk()
                                dialog.dismiss()
                            } else status.text = "短信登录失败（${it.code}）：${it.message}"
                        }.onFailure { status.text = "短信登录请求失败：${it.message}" }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun requestSms(tel: String, button: Button, captcha: JSONObject? = null) {
        button.isEnabled = false
        status.text = "正在申请短信验证码…"
        worker.execute {
            val result = runCatching { api.sendSms(countryId, tel, captcha) }
            main.post {
                if (!active) return@post
                button.isEnabled = true
                result.onSuccess { response ->
                    if (response.code == 0 && response.data?.optString("recaptcha_url").orEmpty().isBlank()) {
                        captchaKey = response.data?.optString("captcha_key").orEmpty()
                        if (captchaKey.isBlank()) {
                            status.text = "短信接口未返回 captcha_key"
                            return@onSuccess
                        }
                        cooldown = 60
                        val timer = object : Runnable {
                            override fun run() {
                                if (!active) return
                                if (cooldown <= 0) { button.text = "获取验证码"; return }
                                button.text = "重新获取（$cooldown）"
                                cooldown--
                                main.postDelayed(this, 1000)
                            }
                        }
                        main.post(timer)
                        status.text = "短信验证码已发送"
                    } else {
                        val uri = android.net.Uri.parse(response.data?.optString("recaptcha_url").orEmpty())
                        var gt = uri.getQueryParameter("gee_gt").orEmpty()
                        var challenge = uri.getQueryParameter("gee_challenge").orEmpty()
                        var token = uri.getQueryParameter("recaptcha_token").orEmpty()
                        if (gt.isBlank() || challenge.isBlank() || token.isBlank()) {
                            worker.execute {
                                val pre = runCatching { api.preCapture() }
                                main.post {
                                    pre.onSuccess { json ->
                                        val d = json.optJSONObject("data")
                                        gt = d?.optString("gee_gt").orEmpty()
                                        challenge = d?.optString("gee_challenge").orEmpty()
                                        token = d?.optString("recaptcha_token").orEmpty()
                                        if (json.optInt("code") == 0 && gt.isNotBlank() && challenge.isNotBlank() && token.isNotBlank())
                                            launchCaptcha(tel, button, gt, challenge, token)
                                        else status.text = "获取极验参数失败：${json.optString("message")}"
                                    }.onFailure { status.text = "获取极验参数失败：${it.message}" }
                                }
                            }
                        } else launchCaptcha(tel, button, gt, challenge, token)
                    }
                }.onFailure { status.text = "发送短信失败：${it.message}" }
            }
        }
    }

    private fun launchCaptcha(tel: String, button: Button, gt: String, challenge: String, token: String) {
        showGeeTest(gt, challenge) { result ->
            result.put("recaptcha_token", token)
            requestSms(tel, button, result)
        }
    }

    private fun showGeeTest(gt: String, challenge: String, onSuccess: (JSONObject) -> Unit) {
        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36"
            addJavascriptInterface(object {
                @JavascriptInterface fun post(message: String) {
                    main.post {
                        if (!active || !message.startsWith("success:")) return@post
                        runCatching { JSONObject(message.substringAfter(':')) }.onSuccess { data ->
                            data.put("gee_validate", data.optString("geetest_validate"))
                            data.put("gee_seccode", data.optString("geetest_seccode"))
                            data.put("gee_challenge", data.optString("geetest_challenge"))
                            onSuccess(data)
                        }.onFailure { status.text = "极验结果解析失败" }
                    }
                }
            }, "AndroidCaptcha")
            val html = """
                <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head><body>
                <script>
                var C,S,T,t;function R(n,o){AndroidCaptcha.post(n+':'+JSON.stringify(o))}
                T=()=>{if(C&&S&&!t){t=Geetest(C).onSuccess(()=>R('success',t.getValidate())).onError(o=>R('error',o)).onClose(o=>R('close',o));t.onReady(()=>t.verify())}};
                window.geetest_cb=(d)=>{if(!d||d.status!=='success'){R('error',d);return;}C=Object.assign({gt:'$gt',challenge:'$challenge',offline:false,new_captcha:true,product:'bind',width:'100%',https:true,protocol:'https://'},d.data);T()};
                G=()=>{S=1;T()};
                </script>
                <script src="https://static.geetest.com/static/js/fullpage.0.0.0.js" onload="G()"></script>
                <script src="https://api.geetest.com/gettype.php?gt=$gt&callback=geetest_cb"></script>
                </body></html>
            """.trimIndent()
            loadDataWithBaseURL("https://www.geetest.com/", html, "text/html", "UTF-8", null)
        }
        AlertDialog.Builder(this).setTitle("安全验证").setView(web).setNegativeButton("取消", null).show()
    }

    private fun saveAccount(data: JSONObject): Boolean {
        val token = data.optJSONObject("token_info") ?: return false
        val list = data.optJSONObject("cookie_info")?.optJSONArray("cookies") ?: return false
        val cookies = LinkedHashMap<String, String>()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            cookies[item.optString("name")] = item.optString("value")
        }
        val mid = cookies["DedeUserID"]?.takeIf { it.isNotBlank() } ?: return false
        val access = token.optString("access_token").takeIf { it.isNotBlank() } ?: return false
        sessions.save(AccountSessionStore.Session(mid, cookies, access, cookies["bili_jct"], cookies["buvid3"], true))
        sessions.setActiveAccount(mid)
        return true
    }

    private fun finishOk() {
        setResult(RESULT_OK)
        finish()
    }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    private fun lp(w: Int, h: Int) = LinearLayout.LayoutParams(w, h)
    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onDestroy() {
        active = false
        main.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        super.onDestroy()
    }
}
