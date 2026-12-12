package com.zeng133.piliplus.nativeapp.account

import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import org.json.JSONObject
import java.io.IOException

data class AccountProfile(
    val mid: String,
    val name: String,
    val avatar: String,
)

class AccountRepository(
    private val sessions: AccountSessionStore,
    private val http: BiliHttpClient,
) {
    /** Imports a PiliPlus-compatible Cookie header and verifies it with /x/web-interface/nav. */
    @Throws(IOException::class)
    fun importCookie(rawCookie: String): AccountProfile {
        val cookies = parseCookie(rawCookie)
        if (cookies["SESSDATA"].isNullOrBlank()) {
            throw IllegalArgumentException("Cookie 中缺少 SESSDATA")
        }

        val temporaryId = "import_${System.currentTimeMillis()}"
        val temporary = AccountSessionStore.Session(
            id = temporaryId,
            cookies = cookies,
            accessKey = null,
            csrf = cookies["bili_jct"],
            buvid = cookies["buvid3"],
            loggedIn = true,
        )
        sessions.save(temporary)

        try {
            val response = http.get("/x/web-interface/nav", temporaryId)
            val body = response.use { it.body?.string().orEmpty() }
            if (!response.isSuccessful) throw IOException("账号验证请求失败（HTTP ${response.code}）")
            val root = JSONObject(body)
            if (root.optInt("code", -1) != 0) {
                throw IOException(root.optString("message", "Cookie 验证失败"))
            }
            val data = root.optJSONObject("data") ?: throw IOException("账号信息为空")
            if (!data.optBoolean("isLogin", false)) throw IOException("Cookie 已失效或未登录")
            val mid = data.optLong("mid").takeIf { it > 0 }?.toString()
                ?: cookies["DedeUserID"]?.takeIf(String::isNotBlank)
                ?: throw IOException("无法识别账号 UID")
            val profile = AccountProfile(
                mid = mid,
                name = data.optString("uname", "Bilibili 用户"),
                avatar = data.optString("face"),
            )
            val verifiedSession = sessions.get(temporaryId)
            sessions.save(verifiedSession.copy(id = mid))
            sessions.remove(temporaryId)
            sessions.setActiveAccount(mid)
            return profile
        } catch (error: Exception) {
            sessions.remove(temporaryId)
            throw error
        }
    }

    @Throws(IOException::class)
    fun currentProfile(accountId: String): AccountProfile {
        val response = http.get("/x/web-interface/nav", accountId)
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("账号信息请求失败")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) throw IOException(root.optString("message", "账号信息获取失败"))
        val data = root.optJSONObject("data") ?: throw IOException("账号信息为空")
        if (!data.optBoolean("isLogin", false)) throw IOException("当前 Cookie 已失效")
        return AccountProfile(
            mid = data.optLong("mid").toString(),
            name = data.optString("uname", "Bilibili 用户"),
            avatar = data.optString("face"),
        )
    }

    fun switchAccount(id: String) {
        require(sessions.accountIds().contains(id)) { "账号不存在" }
        sessions.setActiveAccount(id)
    }

    fun removeAccount(id: String) {
        sessions.remove(id)
    }

    private fun parseCookie(raw: String): Map<String, String> {
        val text = raw.trim()
        if (text.startsWith("{")) {
            val json = JSONObject(text)
            return buildMap {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    put(key, json.optString(key))
                }
            }
        }
        // Original PiliPlus input is a plain Cookie header:
        // SESSDATA=...; bili_jct=...; DedeUserID=...
        // Filter malformed items like Cookie.fromSetCookieValue does, while
        // preserving '=' characters that legitimately occur inside values.
        return text.replace("\\r", ";").replace("\\n", ";")
            .split(';')
            .mapNotNull { part ->
                val token = part.trim()
                val separator = token.indexOf('=')
                if (separator <= 0) null else {
                    val name = token.substring(0, separator).trim()
                    val value = token.substring(separator + 1).trim()
                    val validName = name.matches(Regex("[!#$%&'*+.^_\\u0060|~0-9A-Za-z_-]+"))
                    if (!validName || value.isEmpty() || value.any { it == '\\r' || it == '\\n' }) null
                    else name to value
                }
            }
            .toMap(LinkedHashMap())
    }
}
