package com.zeng133.piliplus.nativeapp.account

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.zeng133.piliplus.nativeapp.NativeBackButton
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.json.JSONObject
import java.util.concurrent.Executors

/** Four-page, swipeable native port of the original PiliPlus login screen. */
class LoginActivity : Activity() {
    private lateinit var sessions: AccountSessionStore
    private lateinit var accountRepository: AccountRepository
    private lateinit var http: BiliHttpClient
    private val api = LoginApi()
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var pager: ViewPager2
    private lateinit var tabButtons: List<Button>
    private lateinit var qrImage: ImageView
    private lateinit var qrStatus: TextView
    private lateinit var qrTimer: TextView
    private lateinit var passwordStatus: TextView
    private lateinit var smsStatus: TextView
    private lateinit var cookieStatus: TextView
    private lateinit var usernameInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var phoneInput: EditText
    private lateinit var smsCodeInput: EditText
    private lateinit var smsSendButton: Button
    private lateinit var cookieInput: EditText
    private var showPassword = false
    private var active = true
    private var authCode: String? = null
    private var leftSeconds = 180
    private var polling = false
    private var countryId = 86
    private var captchaKey = ""
    private var smsSentAt = 0L
    private var cooldown = 0
    private var selectedPage = 0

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

    private val tick = object : Runnable {
        override fun run() {
            if (!active || authCode == null || selectedPage != 2) return
            leftSeconds--
            qrTimer.text = if (leftSeconds > 0) "剩余有效时间: $leftSeconds 秒" else "二维码已过期，请刷新"
            if (leftSeconds <= 0) { authCode = null; return }
            if (!polling) pollQr()
            main.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessions = AccountSessionStore(this)
        http = BiliHttpClient(sessions)
        accountRepository = AccountRepository(sessions, http)
        render()
        refreshQr()
    }

    private fun render() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(12), 0) }
        bar.addView(NativeBackButton(this) { finish() }, lp(dp(48), dp(52)))
        bar.addView(TextView(this).apply { text = "登录"; textSize = 20f; gravity = Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(0, dp(52), 1f))
        root.addView(bar, lp(-1, dp(56)))

        val tabStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val labels = listOf("密码", "短信", "扫码", "Cookie")
        tabButtons = labels.mapIndexed { index, label ->
            Button(this).apply {
                text = label; isAllCaps = false; textSize = 14f
                setOnClickListener { pager.setCurrentItem(index, true) }
                tabStrip.addView(this, LinearLayout.LayoutParams(0, dp(52), 1f))
            }
        }
        root.addView(tabStrip, lp(-1, dp(52)))

        pager = ViewPager2(this).apply {
            orientation = ViewPager2.ORIENTATION_HORIZONTAL
            offscreenPageLimit = 3
            adapter = LoginPagerAdapter(listOf(
                { buildPasswordPage() },
                { buildSmsPage() },
                { buildQrPage() },
                { buildCookiePage() }
            ))
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    selectedPage = position
                    updateTabs(position)
                    currentFocus?.clearFocus()
                    val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                    imm.hideSoftInputFromWindow(window.decorView.windowToken, 0)
                    if (position == 2) {
                        if (authCode == null) refreshQr() else main.postDelayed(tick, 500)
                    } else main.removeCallbacks(tick)
                }
            })
        }
        root.addView(pager, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        updateTabs(0)
    }

    private fun updateTabs(position: Int) {
        tabButtons.forEachIndexed { index, button ->
            button.setTextColor(if (index == position) 0xff1685d5.toInt() else 0xff777777.toInt())
            button.setBackgroundColor(if (index == position) 0x221685d5 else 0x00000000)
        }
    }

    private fun pageColumn(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(20), dp(16), dp(20), dp(28))
    }

    private fun pageScroll(content: LinearLayout): View = ScrollView(this).apply {
        isFillViewport = true
        addView(content, ViewGroup.LayoutParams(-1, -2))
    }

    private fun heading(text: String) = TextView(this).apply {
        this.text = text; textSize = 14f; gravity = Gravity.CENTER
    }

    private fun buildPasswordPage(): View {
        val root = pageColumn()
        root.addView(heading("使用账号密码登录"), lp(-1, dp(48)))
        usernameInput = EditText(this).apply {
            hint = "账号"; setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
            filters = arrayOf(InputFilter { source, _, _, _, _, _ -> if (source.any { it.isWhitespace() }) "" else null })
        }
        root.addView(usernameInput, lp(-1, dp(54)))
        passwordInput = EditText(this).apply {
            hint = "密码"; setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        root.addView(passwordInput, lp(-1, dp(54)))
        val options = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        options.addView(CheckBox(this).apply {
            text = "显示密码"
            setOnCheckedChangeListener { _, checked ->
                showPassword = checked
                passwordInput.inputType = InputType.TYPE_CLASS_TEXT or
                    (if (checked) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD)
                passwordInput.setSelection(passwordInput.text.length)
            }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        options.addView(Button(this).apply {
            text = "忘记密码"; isAllCaps = false
            setOnClickListener { showForgotPassword() }
        })
        root.addView(options, lp(-1, dp(48)))
        root.addView(Button(this).apply {
            text = "登录"; isAllCaps = false
            setOnClickListener { submitPassword(this) }
        }, lp(dp(144), dp(48)))
        root.addView(disclaimer("根据 bilibili 官方登录接口规范，密码将在本地加盐、加密后传输。\n盐与公钥均由官方提供；以 RSA/ECB/PKCS1Padding 方式加密。\n账号密码仅用于该登录接口，不予保存；本地仅存储登录凭证。\n请务必在 PiliPlus 开源仓库等可信渠道下载安装。"), lp(-1, dp(112)))
        passwordStatus = statusView()
        root.addView(passwordStatus, lp(-1, dp(52)))
        return pageScroll(root)
    }

    private fun submitPassword(button: Button) {
        val user = usernameInput.text.toString().trim()
        val pass = passwordInput.text.toString()
        if (user.isBlank() || pass.isBlank()) { toast("请输入账号和密码"); return }
        button.isEnabled = false
        passwordStatus.text = "正在获取公钥并进行 RSA 加密…"
        worker.execute {
            val result = runCatching { api.passwordLogin(user, pass) }
            main.post {
                if (!active) return@post
                button.isEnabled = true
                result.onSuccess { handlePassword(it, user, pass) }
                    .onFailure { passwordStatus.text = "登录请求失败：${it.message}" }
            }
        }
    }

    private fun handlePassword(result: LoginApi.ApiResult, username: String, password: String) {
        if (result.code == 0) {
            val data = result.data ?: run { passwordStatus.text = "登录接口未返回身份信息"; return }
            if (data.optInt("status") == 2) {
                passwordStatus.text = "账号触发安全风控，需要绑定手机号验证；安全中心分支尚未完成"
            } else if (saveAccount(data)) finishLogin("账号密码登录成功")
            else passwordStatus.text = "登录响应缺少 token_info 或 cookie_info"
            return
        }
        if (result.code == -105) {
            val uri = android.net.Uri.parse(result.data?.optString("url").orEmpty())
            val gt = uri.getQueryParameter("gee_gt").orEmpty()
            val challenge = uri.getQueryParameter("gee_challenge").orEmpty()
            val token = uri.getQueryParameter("recaptcha_token").orEmpty()
            if (gt.isBlank() || challenge.isBlank() || token.isBlank()) {
                passwordStatus.text = "服务器要求极验验证，但没有返回完整参数"; return
            }
            showGeeTest(gt, challenge) { validate ->
                validate.put("recaptcha_token", token)
                worker.execute {
                    val retry = runCatching { api.passwordLogin(username, password, validate) }
                    main.post {
                        retry.onSuccess { handlePassword(it, username, password) }
                            .onFailure { passwordStatus.text = "验证后登录失败：${it.message}" }
                    }
                }
            }
        } else passwordStatus.text = "登录失败（${result.code}）：${result.message}"
    }

    private fun buildSmsPage(): View {
        val root = pageColumn()
        root.addView(heading("使用手机短信验证码登录"), lp(-1, dp(48)))
        val country = Button(this).apply {
            text = countries.firstOrNull { it.second == countryId }?.first ?: "中国大陆 +86"
            isAllCaps = false
            setOnClickListener {
                AlertDialog.Builder(this@LoginActivity).setTitle("选择国际冠码")
                    .setItems(countries.map { it.first }.toTypedArray()) { _, which ->
                        countryId = countries[which].second
                        text = countries[which].first
                    }.show()
            }
        }
        root.addView(country, lp(-1, dp(48)))
        phoneInput = EditText(this).apply {
            hint = "手机号"; inputType = InputType.TYPE_CLASS_PHONE; setSingleLine(true)
            filters = arrayOf(InputFilter { source, _, _, _, _, _ -> if (source.any { !it.isDigit() }) "" else null })
        }
        root.addView(phoneInput, lp(-1, dp(54)))
        val codeRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        smsCodeInput = EditText(this).apply { hint = "验证码"; inputType = InputType.TYPE_CLASS_NUMBER; setSingleLine(true) }
        codeRow.addView(smsCodeInput, LinearLayout.LayoutParams(0, dp(54), 1f))
        smsSendButton = Button(this).apply {
            text = "获取验证码"; isAllCaps = false
            setOnClickListener {
                val tel = phoneInput.text.toString().trim()
                if (tel.isBlank()) toast("请输入手机号")
                else if (cooldown > 0) toast("请等待 $cooldown 秒")
                else requestSms(tel, this)
            }
        }
        codeRow.addView(smsSendButton, lp(dp(128), dp(48)))
        root.addView(codeRow, lp(-1, dp(60)))
        root.addView(Button(this).apply {
            text = "登录"; isAllCaps = false
            setOnClickListener { submitSms(this) }
        }, lp(dp(144), dp(48)))
        root.addView(disclaimer("手机号仅用于 bilibili 官方发送验证码与登录接口，不予保存；本地仅存储登录凭证。\n请务必在 PiliPlus 开源仓库等可信渠道下载安装。"), lp(-1, dp(76)))
        smsStatus = statusView()
        root.addView(smsStatus, lp(-1, dp(52)))
        return pageScroll(root)
    }

    private fun submitSms(button: Button) {
        val tel = phoneInput.text.toString().trim()
        val code = smsCodeInput.text.toString().trim()
        if (tel.isBlank() || code.isBlank() || captchaKey.isBlank()) { toast("请先获取验证码并填写手机号、验证码"); return }
        if (System.currentTimeMillis() - smsSentAt > 5 * 60 * 1000L) { toast("验证码已过期，请重新获取"); return }
        button.isEnabled = false
        worker.execute {
            val result = runCatching { api.smsLogin(countryId, tel, code, captchaKey) }
            main.post {
                if (!active) return@post
                button.isEnabled = true
                result.onSuccess {
                    if (it.code == 0 && it.data != null && saveAccount(it.data)) finishLogin("短信登录成功")
                    else smsStatus.text = "短信登录失败（${it.code}）：${it.message}"
                }.onFailure { smsStatus.text = "短信登录请求失败：${it.message}" }
            }
        }
    }

    private fun requestSms(tel: String, button: Button, captcha: JSONObject? = null) {
        button.isEnabled = false
        smsStatus.text = "正在申请短信验证码…"
        worker.execute {
            val result = runCatching { api.sendSms(countryId, tel, captcha) }
            main.post {
                if (!active) return@post
                button.isEnabled = true
                result.onSuccess { response ->
                    if (response.code == 0 && response.data?.optString("recaptcha_url").orEmpty().isBlank()) {
                        captchaKey = response.data?.optString("captcha_key").orEmpty()
                        smsSentAt = System.currentTimeMillis()
                        if (captchaKey.isBlank()) { smsStatus.text = "短信接口未返回 captcha_key"; return@onSuccess }
                        cooldown = 60
                        val timer = object : Runnable {
                            override fun run() {
                                if (!active) return
                                if (cooldown <= 0) { button.text = "获取验证码"; return }
                                button.text = "等待${cooldown}秒"
                                cooldown--
                                main.postDelayed(this, 1000)
                            }
                        }
                        main.post(timer)
                        smsStatus.text = "短信验证码已发送"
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
                                        else smsStatus.text = "获取极验参数失败：${json.optString("message")}"
                                    }.onFailure { smsStatus.text = "获取极验参数失败：${it.message}" }
                                }
                            }
                        } else launchCaptcha(tel, button, gt, challenge, token)
                    }
                }.onFailure { smsStatus.text = "发送短信失败：${it.message}" }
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
                        }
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
                </script><script src="https://static.geetest.com/static/js/fullpage.0.0.0.js" onload="G()"></script>
                <script src="https://api.geetest.com/gettype.php?gt=$gt&callback=geetest_cb"></script></body></html>
            """.trimIndent()
            loadDataWithBaseURL("https://www.geetest.com/", html, "text/html", "UTF-8", null)
        }
        AlertDialog.Builder(this).setTitle("安全验证").setView(web).setNegativeButton("取消", null).show()
    }

    private fun buildQrPage(): View {
        val root = pageColumn()
        root.addView(heading("使用 bilibili 官方 App 扫码登录"), lp(-1, dp(48)))
        qrTimer = TextView(this).apply { gravity = Gravity.CENTER; textSize = 13f }
        root.addView(qrTimer, lp(-1, dp(30)))
        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER }
        actions.addView(Button(this).apply { text = "刷新二维码"; isAllCaps = false; setOnClickListener { refreshQr() } })
        root.addView(actions, lp(-1, dp(48)))
        qrImage = ImageView(this).apply { setBackgroundColor(-1); scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(8), dp(8), dp(8), dp(8)) }
        root.addView(qrImage, lp(dp(220), dp(220)))
        qrStatus = statusView()
        root.addView(qrStatus, lp(-1, dp(44)))
        root.addView(disclaimer("请务必在 PiliPlus 开源仓库等可信渠道下载安装。"), lp(-1, dp(64)))
        return pageScroll(root)
    }

    private fun buildCookiePage(): View {
        val root = pageColumn()
        root.addView(heading("使用 Cookie 登录"), lp(-1, dp(48)))
        root.addView(TextView(this).apply {
            text = "使用 App 端 API 实现的功能将不可用"; gravity = Gravity.CENTER
            setTextColor(0xff1685d5.toInt())
        }, lp(-1, dp(40)))
        root.addView(TextView(this).apply {
            text = "支持原版 PiliPlus「关于 → 导入/导出登录信息」生成的完整 JSON（最外层 UID 对象和大括号都要保留）。也兼容 Cookie 请求头及 Set-Cookie。"
            textSize = 12f
            setTextColor(0xff888888.toInt())
            setPadding(0, dp(4), 0, dp(8))
        }, lp(-1, dp(56)))
        cookieInput = EditText(this).apply {
            hint = """{"12345678":{"cookies":{"SESSDATA":"...","DedeUserID":"12345678","bili_jct":"..."},"accessKey":null,"refresh":null,"buvid":"...","type":[0]}}"""
            minLines = 1
            maxLines = 10
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            // Cookie import accepts copied HTTP headers and multiple Set-Cookie
            // lines. Do not strip whitespace/newlines while pasting.
        }
        root.addView(cookieInput, lp(-1, dp(160)))
        val loginButton = Button(this).apply {
            text = "登录"; isAllCaps = false
            setOnClickListener {
                val raw = cookieInput.text.toString()
                if (raw.isBlank()) { toast("请输入 Cookie"); return@setOnClickListener }
                isEnabled = false
                val isPiliPlusExport = accountRepository.isPiliPlusAccountExport(raw)
                cookieStatus.text = if (isPiliPlusExport) {
                    "正在解析原版账号导出 JSON…"
                } else {
                    "正在验证 Cookie（/x/member/web/account）…"
                }
                worker.execute {
                    val result = runCatching {
                        if (isPiliPlusExport) {
                            accountRepository.importPiliPlusAccountExport(raw)
                        } else {
                            val profile = accountRepository.importCookie(raw)
                            AccountImportResult(
                                accountIds = listOf(profile.mid),
                                activeAccountId = profile.mid,
                                fromPiliPlusExport = false,
                            )
                        }
                    }
                    main.post {
                        if (!active) return@post
                        isEnabled = true
                        result.onSuccess { imported ->
                            if (imported.fromPiliPlusExport) {
                                toast(
                                    "原版 PiliPlus 账号已导入 ${imported.accountIds.size} 个；当前 UID ${imported.activeAccountId}"
                                )
                            } else {
                                toast("登录成功：UID " + imported.activeAccountId)
                            }
                            setResult(RESULT_OK)
                            finish()
                        }.onFailure {
                            cookieStatus.text = "导入失败：" + (it.message ?: "未知错误")
                        }
                    }
                }
            }
        }
        root.addView(loginButton, lp(dp(144), dp(48)))
        cookieStatus = statusView()
        root.addView(cookieStatus, lp(-1, dp(48)))
        return pageScroll(root)
    }

    private fun refreshQr() {
        if (!::qrStatus.isInitialized) return
        authCode = null
        main.removeCallbacks(tick)
        qrStatus.text = "正在获取二维码…"
        worker.execute {
            runCatching { QrLoginApi.requestCode() }.onSuccess { result ->
                main.post {
                    if (!active || selectedPage != 2) return@post
                    authCode = result.first
                    leftSeconds = 180
                    qrImage.setImageBitmap(makeQr(result.second))
                    qrStatus.text = "请使用 bilibili 官方 App 扫码"
                    qrTimer.text = "剩余有效时间：180 秒"
                    main.postDelayed(tick, 1000)
                }
            }.onFailure { error ->
                main.post { if (active && selectedPage == 2) qrStatus.text = "获取二维码失败：${error.message}" }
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
                if (!active || selectedPage != 2 || authCode != code) return@post
                result.onSuccess { response ->
                    when (response.optInt("code", -1)) {
                        0 -> {
                            val data = response.optJSONObject("data") ?: return@onSuccess
                            if (saveAccount(data)) finishLogin("扫码登录成功")
                            else qrStatus.text = "授权返回数据不完整，请刷新重试"
                        }
                        86038 -> { authCode = null; qrTimer.text = "二维码已过期"; qrStatus.text = "二维码已过期，请刷新" }
                        86090 -> qrStatus.text = "已扫码，请在手机上确认登录"
                        else -> qrStatus.text = response.optString("message", "等待扫码…")
                    }
                }.onFailure { qrStatus.text = "轮询失败：${it.message}" }
            }
        }
    }

    private fun makeQr(value: String): Bitmap {
        val matrix = MultiFormatWriter().encode(value, BarcodeFormat.QR_CODE, 480, 480,
            mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
        val pixels = IntArray(480 * 480)
        for (y in 0 until 480) for (x in 0 until 480) pixels[y * 480 + x] = if (matrix[x, y]) 0xff000000.toInt() else -1
        return Bitmap.createBitmap(pixels, 480, 480, Bitmap.Config.ARGB_8888)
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

    private fun showForgotPassword() {
        AlertDialog.Builder(this).setTitle("忘记密码？")
            .setMessage("试试扫码、手机号登录，或选择找回密码。")
            .setItems(arrayOf("找回密码（手机版）", "找回密码（电脑版）")) { _, which ->
                val url = if (which == 0) "https://passport.bilibili.com/h5-app/passport/login/findPassword"
                    else "https://passport.bilibili.com/pc/passport/findPassword"
                startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
            }.show()
    }

    private fun finishLogin(message: String) {
        toast(message); authCode = null; main.removeCallbacks(tick)
        setResult(RESULT_OK); finish()
    }
    private fun statusView() = TextView(this).apply { gravity = Gravity.CENTER; textSize = 13f; setTextColor(0xff1685d5.toInt()) }
    private fun disclaimer(value: String) = TextView(this).apply {
        text = value; textSize = 12f; gravity = Gravity.CENTER
        setTextColor(0xff888888.toInt())
    }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    private fun lp(w: Int, h: Int) = LinearLayout.LayoutParams(w, h)
    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    private class LoginPagerAdapter(private val pageFactories: List<() -> View>) : RecyclerView.Adapter<LoginPageHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LoginPageHolder {
            val page = FrameLayout(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            return LoginPageHolder(page)
        }
        override fun onBindViewHolder(holder: LoginPageHolder, position: Int) {
            val container = holder.itemView as FrameLayout
            container.removeAllViews()
            container.addView(pageFactories[position](), FrameLayout.LayoutParams(-1, -1))
        }
        override fun getItemCount() = pageFactories.size
    }
    private class LoginPageHolder(view: View) : RecyclerView.ViewHolder(view)

    override fun onDestroy() {
        active = false
        main.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        http.close()
        super.onDestroy()
    }
}
