package com.zeng133.piliplus.nativeapp.account

import okhttp3.OkHttpClient
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Login endpoints and Android-HD app signing copied from the original PiliPlus flow. */
object QrLoginApi {
    private const val APP_KEY = "dfca71928277209b"
    private const val APP_SECRET = "b5475a8825547a4fc26c7d518eaaa02e"
    private const val BASE = "https://passport.bilibili.com"
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun requestCode(): Pair<String, String> {
        val data = request("/x/passport-tv-login/qrcode/auth_code", mapOf(
            "local_id" to "0", "platform" to "android", "mobi_app" to "android_hd"
        ))
        if (data.optInt("code", -1) != 0) error(data.optString("message", "二维码申请失败"))
        val payload = data.optJSONObject("data") ?: error("二维码数据为空")
        return payload.getString("auth_code") to payload.getString("url")
    }

    fun poll(authCode: String): JSONObject = request("/x/passport-tv-login/qrcode/poll", mapOf(
        "auth_code" to authCode, "local_id" to "0"
    ))

    private fun request(path: String, input: Map<String, String>): JSONObject {
        val params = LinkedHashMap(input)
        params["appkey"] = APP_KEY
        params["ts"] = (System.currentTimeMillis() / 1000L).toString()
        val canonical = params.toSortedMap().entries.joinToString("&") {
            "${encode(it.key)}=${encode(it.value)}"
        } + APP_SECRET
        params["sign"] = md5(canonical)
        val query = params.entries.joinToString("&") { "${encode(it.key)}=${encode(it.value)}" }
        val request = Request.Builder()
            .url("$BASE$path?$query")
            .header("User-Agent", "Mozilla/5.0 BiliDroid/2.0.1 (bbcallen@gmail.com) os/android model/android_hd mobi_app/android_hd build/2001100 channel/master innerVer/2001100 osVer/15 network/2")
            .header("Accept", "application/json")
            .post(FormBody.Builder().build()).build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("HTTP ${response.code}")
            return JSONObject(body)
        }
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    private fun md5(value: String): String = MessageDigest.getInstance("MD5")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
