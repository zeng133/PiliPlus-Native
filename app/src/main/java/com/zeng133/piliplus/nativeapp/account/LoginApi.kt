package com.zeng133.piliplus.nativeapp.account

import android.net.Uri
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import android.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Native port of PiliPlus' Android-HD password and SMS login HTTP flow. */
class LoginApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
    private val deviceId = UUID.randomUUID().toString().replace("-", "").uppercase()
    private val buvid = "XY" + UUID.randomUUID().toString().replace("-", "").uppercase() + "infoc"

    data class ApiResult(val code: Int, val message: String, val data: JSONObject?)

    fun webKey(): JSONObject = get("/x/passport-login/web/key")

    fun passwordLogin(username: String, password: String, captcha: JSONObject? = null): ApiResult {
        val keyData = webKey()
        if (keyData.optInt("code", -1) != 0) return ApiResult(keyData.optInt("code", -1), keyData.optString("message"), null)
        val key = keyData.optJSONObject("data") ?: error("登录公钥为空")
        val publicKey = key.optString("key")
        val salt = key.optString("hash")
        val data = linkedMapOf(
            "bili_local_id" to deviceId,
            "build" to "2001100",
            "buvid" to buvid,
            "c_locale" to "zh_CN",
            "channel" to "master",
            "device" to "phone",
            "device_id" to deviceId,
            "device_name" to "android",
            "device_platform" to "Android",
            "disable_rcmd" to "0",
            "dt" to percentEncode(rsaEncrypt(randomString(16), publicKey)),
            "from_pv" to "main.homepage.avatar-nologin.all.click",
            "from_url" to percentEncode("bilibili://pegasus/promo"),
            "local_id" to buvid,
            "mobi_app" to "android_hd",
            "password" to rsaEncrypt(salt + password, publicKey),
            "permission" to "ALL",
            "platform" to "android",
            "s_locale" to "zh_CN",
            "statistics" to """{"appId":5,"platform":3,"version":"2.0.1","abtest":""}""",
            "username" to username
        )
        addCaptcha(data, captcha)
        return post("/x/passport-login/oauth2/login", data)
    }

    fun sendSms(countryId: Int, telephone: String, captcha: JSONObject? = null): ApiResult {
        val now = System.currentTimeMillis()
        val data = linkedMapOf(
            "build" to "2001100",
            "buvid" to buvid,
            "c_locale" to "zh_CN",
            "channel" to "master",
            "cid" to countryId.toString(),
            "disable_rcmd" to "0",
            "local_id" to buvid,
            "login_session_id" to md5(buvid + now),
            "mobi_app" to "android_hd",
            "platform" to "android",
            "s_locale" to "zh_CN",
            "statistics" to """{"appId":5,"platform":3,"version":"2.0.1","abtest":""}""",
            "tel" to telephone,
            "ts" to (now / 1000L).toString()
        )
        addCaptcha(data, captcha)
        return post("/x/passport-login/sms/send", data)
    }

    fun smsLogin(countryId: Int, telephone: String, code: String, captchaKey: String): ApiResult {
        val web = webKey()
        if (web.optInt("code", -1) != 0) return ApiResult(web.optInt("code", -1), web.optString("message"), null)
        val key = web.optJSONObject("data")?.optString("key").orEmpty()
        if (key.isBlank()) error("登录公钥为空")
        val data = linkedMapOf(
            "bili_local_id" to deviceId,
            "build" to "2001100",
            "buvid" to buvid,
            "c_locale" to "zh_CN",
            "captcha_key" to captchaKey,
            "channel" to "master",
            "cid" to countryId.toString(),
            "code" to code,
            "device" to "phone",
            "device_id" to deviceId,
            "device_name" to "android",
            "device_platform" to "Android",
            "disable_rcmd" to "0",
            "dt" to percentEncode(rsaEncrypt(randomString(16), key)),
            "from_pv" to "main.my-information.my-login.0.click",
            "from_url" to percentEncode("bilibili://user_center/mine"),
            "local_id" to buvid,
            "mobi_app" to "android_hd",
            "platform" to "android",
            "s_locale" to "zh_CN",
            "statistics" to """{"appId":5,"platform":3,"version":"2.0.1","abtest":""}""",
            "tel" to telephone
        )
        return post("/x/passport-login/login/sms", data)
    }

    fun preCapture(): JSONObject {
        val result = post("/x/safecenter/captcha/pre", emptyMap())
        return JSONObject().put("code", result.code)
            .put("message", result.message).put("data", result.data)
    }

    fun safeCenterInfo(tmpCode: String): JSONObject =
        get("/x/safecenter/user/info?tmp_code=${percentEncode(tmpCode)}")

    private fun addCaptcha(data: MutableMap<String, String>, captcha: JSONObject?) {
        if (captcha == null) return
        listOf("gee_challenge", "gee_seccode", "gee_validate", "recaptcha_token").forEach { key ->
            captcha.optString(key).takeIf { it.isNotBlank() }?.let { data[key] = it }
        }
    }

    private fun get(path: String): JSONObject {
        val request = Request.Builder().url("https://passport.bilibili.com$path")
            .header("User-Agent", USER_AGENT).get().build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("HTTP ${response.code}: $body")
            return JSONObject(body)
        }
    }

    private fun post(path: String, input: Map<String, String>): ApiResult {
        val params = LinkedHashMap(input)
        params["appkey"] = APP_KEY
        params["ts"] = (System.currentTimeMillis() / 1000L).toString()
        val canonical = params.toSortedMap().entries.joinToString("&") {
            "${percentEncode(it.key)}=${percentEncode(it.value)}"
        } + APP_SECRET
        params["sign"] = md5(canonical)
        val form = FormBody.Builder().apply { params.forEach { (k, v) -> add(k, v) } }.build()
        val request = Request.Builder().url("https://passport.bilibili.com$path")
            .header("User-Agent", USER_AGENT)
            .header("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
            .post(form).build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("HTTP ${response.code}: $body")
            val json = JSONObject(body)
            return ApiResult(json.optInt("code", -1), json.optString("message"), json.optJSONObject("data"))
        }
    }

    private fun rsaEncrypt(value: String, pem: String): String {
        val clean = pem.replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "").replace("\\s".toRegex(), "")
        val keyBytes = Base64.decode(clean, Base64.DEFAULT)
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(keyBytes))
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        return Base64.encodeToString(cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun randomString(length: Int): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val random = SecureRandom()
        return (0 until length).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
    }

    private fun percentEncode(value: String): String = Uri.encode(value, "-_.!~*'()")
    private fun md5(value: String): String = MessageDigest.getInstance("MD5")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    companion object {
        private const val APP_KEY = "dfca71928277209b"
        private const val APP_SECRET = "b5475a8825547a4fc26c7d518eaaa02e"
        private const val USER_AGENT = "Mozilla/5.0 BiliDroid/2.0.1 (bbcallen@gmail.com) os/android model/android_hd mobi_app/android_hd build/2001100 channel/master innerVer/2001100 osVer/15 network/2"
    }
}
