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
        "中国大陆 +86" to 86,
        "中国香港特别行政区 +852" to 852,
        "中国澳门特别行政区 +853" to 853,
        "中国台湾 +886" to 886,
        "美国 +1" to 1,
        "比利时 +32" to 32,
        "澳大利亚 +61" to 61,
        "法国 +33" to 33,
        "加拿大 +1" to 1,
        "日本 +81" to 81,
        "新加坡 +65" to 65,
        "韩国 +82" to 82,
        "马来西亚 +60" to 60,
        "英国 +44" to 44,
        "意大利 +39" to 39,
        "德国 +49" to 49,
        "俄罗斯 +7" to 7,
        "新西兰 +64" to 64,
        "瓦利斯群岛和富图纳群岛 +1681" to 1681,
        "葡萄牙 +351" to 351,
        "帕劳 +680" to 680,
        "诺福克岛 +672" to 672,
        "挪威 +47" to 47,
        "纽埃岛 +683" to 683,
        "尼日利亚 +234" to 234,
        "尼日尔 +227" to 227,
        "尼加拉瓜 +505" to 505,
        "尼泊尔 +977" to 977,
        "瑙鲁 +674" to 674,
        "格鲁吉亚 +995" to 995,
        "瑞典 +46" to 46,
        "沙特阿拉伯 +966" to 966,
        "桑给巴尔岛 +259" to 259,
        "塞舌尔共和国 +248" to 248,
        "塞浦路斯 +357" to 357,
        "塞内加尔 +221" to 221,
        "塞拉利昂 +232" to 232,
        "萨摩亚，东部 +684" to 684,
        "萨摩亚，西部 +685" to 685,
        "萨尔瓦多 +503" to 503,
        "瑞士 +41" to 41,
        "圣多美和普林西比 +239" to 239,
        "塞尔维亚 +381" to 381,
        "南非 +27" to 27,
        "毛里塔尼亚 +222" to 222,
        "毛里求斯 +230" to 230,
        "马歇尔岛 +692" to 692,
        "马提尼克岛 +596" to 596,
        "马其顿 +389" to 389,
        "马里亚纳岛 +1670" to 1670,
        "马里 +223" to 223,
        "马拉维 +265" to 265,
        "马耳他 +356" to 356,
        "马尔代夫 +960" to 960,
        "蒙古 +976" to 976,
        "蒙特塞拉特岛 +1664" to 1664,
        "纳米比亚 +264" to 264,
        "墨西哥 +52" to 52,
        "莫桑比克 +258" to 258,
        "摩纳哥 +377" to 377,
        "摩洛哥 +212" to 212,
        "摩尔多瓦 +373" to 373,
        "缅甸 +95" to 95,
        "密克罗尼西亚 +691" to 691,
        "秘鲁 +51" to 51,
        "孟加拉国 +880" to 880,
        "马达加斯加 +261" to 261,
        "圣卢西亚 +1784" to 1784,
        "智利 +56" to 56,
        "牙买加 +1876" to 1876,
        "叙利亚 +963" to 963,
        "匈牙利 +36" to 36,
        "科特迪瓦 +225" to 225,
        "希腊 +30" to 30,
        "西班牙 +34" to 34,
        "乌兹别克斯坦 +998" to 998,
        "乌拉圭 +598" to 598,
        "乌克兰 +380" to 380,
        "乌干达 +256" to 256,
        "亚美尼亚 +374" to 374,
        "也门 +967" to 967,
        "直布罗陀 +350" to 350,
        "乍得 +235" to 235,
        "赞比亚 +260" to 260,
        "越南 +84" to 84,
        "约旦 +962" to 962,
        "印尼 +62" to 62,
        "印度 +91" to 91,
        "以色列 +972" to 972,
        "伊朗 +98" to 98,
        "伊拉克 +964" to 964,
        "文莱 +673" to 673,
        "委内瑞拉 +58" to 58,
        "维珍群岛(英属) +1284" to 1284,
        "泰国 +66" to 66,
        "索马里 +252" to 252,
        "所罗门群岛 +677" to 677,
        "苏里南 +597" to 597,
        "苏丹 +249" to 249,
        "斯威士兰 +268" to 268,
        "斯洛文尼亚 +386" to 386,
        "斯洛伐克 +421" to 421,
        "斯里兰卡 +94" to 94,
        "圣皮埃尔和密克隆群岛 +508" to 508,
        "坦桑尼亚 +255" to 255,
        "汤加 +676" to 676,
        "维珍群岛(美属) +1340" to 1340,
        "瓦努阿图 +678" to 678,
        "托克劳岛 +690" to 690,
        "土库曼斯坦 +993" to 993,
        "土耳其 +90" to 90,
        "图瓦卢 +688" to 688,
        "突尼斯 +216" to 216,
        "阿森松岛 +247" to 247,
        "特立尼达和多巴哥 +1868" to 1868,
        "特克斯和凯科斯 +1649" to 1649,
        "圣马力诺 +378" to 378,
        "法属圭亚那 +594" to 594,
        "不丹 +975" to 975,
        "博茨瓦纳 +267" to 267,
        "伯利兹 +501" to 501,
        "玻利维亚 +591" to 591,
        "波兰 +48" to 48,
        "波黑 +387" to 387,
        "波多黎各 +1787" to 1787,
        "冰岛 +354" to 354,
        "贝宁 +229" to 229,
        "保加利亚 +359" to 359,
        "布基纳法索 +226" to 226,
        "布隆迪 +257" to 257,
        "法属波利尼西亚 +689" to 689,
        "法罗岛 +298" to 298,
        "厄立特里亚 +291" to 291,
        "厄瓜多尔 +593" to 593,
        "多米尼加代表 +1809" to 1809,
        "多米尼加 +1767" to 1767,
        "多哥 +228" to 228,
        "迪戈加西亚岛 +246" to 246,
        "丹麦 +45" to 45,
        "赤道几内亚 +240" to 240,
        "百慕大群岛 +1441" to 1441,
        "白俄罗斯 +375" to 375,
        "巴西 +55" to 55,
        "爱尔兰 +353" to 353,
        "埃塞俄比亚 +251" to 251,
        "埃及 +20" to 20,
        "阿塞拜疆 +994" to 994,
        "阿曼 +968" to 968,
        "阿联酋 +971" to 971,
        "阿根廷 +54" to 54,
        "阿富汗 +93" to 93,
        "阿尔及利亚 +213" to 213,
        "阿尔巴尼亚 +355" to 355,
        "爱沙尼亚 +372" to 372,
        "安道尔 +376" to 376,
        "巴拿马 +507" to 507,
        "巴林 +973" to 973,
        "巴拉圭 +595" to 595,
        "巴基斯坦 +92" to 92,
        "巴哈马群岛 +1242" to 1242,
        "巴布亚新几内亚 +675" to 675,
        "巴巴多斯 +1246" to 1246,
        "奥地利 +43" to 43,
        "安提瓜岛和巴布达 +1268" to 1268,
        "安哥拉 +244" to 244,
        "非洲中部 +236" to 236,
        "罗马尼亚 +40" to 40,
        "科威特 +965" to 965,
        "科摩罗 +269" to 269,
        "开曼群岛 +1345" to 1345,
        "卡塔尔 +974" to 974,
        "喀麦隆 +237" to 237,
        "聚会岛 +262" to 262,
        "津巴布韦 +263" to 263,
        "捷克 +420" to 420,
        "柬埔寨 +855" to 855,
        "加蓬 +241" to 241,
        "克罗地亚 +385" to 385,
        "肯尼亚 +254" to 254,
        "卢旺达 +250" to 250,
        "卢森堡 +352" to 352,
        "利比亚 +218" to 218,
        "利比里亚 +231" to 231,
        "立陶宛 +370" to 370,
        "黎巴嫩 +961" to 961,
        "老挝 +856" to 856,
        "莱索托 +266" to 266,
        "拉脱维亚 +371" to 371,
        "库克岛 +682" to 682,
        "加纳 +233" to 233,
        "几内亚比绍 +245" to 245,
        "几内亚 +224" to 224,
        "格林纳达 +1473" to 1473,
        "哥斯达黎加 +506" to 506,
        "哥伦比亚 +57" to 57,
        "刚果(金) +243" to 243,
        "刚果 +242" to 242,
        "冈比亚 +220" to 220,
        "福克兰岛 +500" to 500,
        "佛得角 +238" to 238,
        "芬兰 +358" to 358,
        "斐济 +679" to 679,
        "格陵兰岛 +299" to 299,
        "古巴 +53" to 53,
        "吉尔吉斯斯坦 +996" to 996,
        "吉布提 +253" to 253,
        "基里巴斯 +686" to 686,
        "维克岛 +1808" to 1808,
        "洪都拉斯 +504" to 504,
        "荷兰 +31" to 31,
        "朝鲜 +850" to 850,
        "海地 +509" to 509,
        "关岛 +1671" to 1671,
        "瓜德罗普岛 +590" to 590,
        "菲律宾 +63" to 63
    )
    private var countryId = 86
    private var captchaKey = ""
    private var cooldown = 0
    private var smsSentAt = 0L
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
        when (intent.getIntExtra("login_mode", -1)) {
            0 -> showPasswordDialog()
            1 -> showSmsDialog()
        }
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
                if (System.currentTimeMillis() - smsSentAt > 5 * 60 * 1000L) {
                    toast("验证码已过期，请重新获取")
                    return@setOnClickListener
                }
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
                        smsSentAt = System.currentTimeMillis()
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
