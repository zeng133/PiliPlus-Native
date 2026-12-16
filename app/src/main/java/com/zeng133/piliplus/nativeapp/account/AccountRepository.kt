package com.zeng133.piliplus.nativeapp.account

import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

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
            val values = json.optJSONObject("cookies") ?: json
            return buildMap {
                val keys = values.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = values.optString(key).trim()
                    if (value.isNotEmpty()) put(key.trim(), value)
                }
            }
        }

        // Accept the plain Cookie header used by PiliPlus, as well as copied
        // request/response headers from browser developer tools:
        //   Cookie: SESSDATA=...; bili_jct=...; DedeUserID=...
        //   Set-Cookie: SESSDATA=...; Path=/; HttpOnly
        //   Set-Cookie: bili_jct=...; Path=/; Domain=.bilibili.com
        // Keep everything after the first '=' so encoded values remain intact.
        val ignoredAttributes = setOf(
            "path", "domain", "expires", "max-age", "samesite",
            "secure", "httponly", "priority", "partitioned",
        )
        val cookies = LinkedHashMap<String, String>()
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').lines()
        for (rawLine in lines) {
            var line = rawLine.trim()
            if (line.isEmpty()) continue

            val isSetCookieHeader = line.startsWith("Set-Cookie:", ignoreCase = true)
            if (line.startsWith("Cookie:", ignoreCase = true)) {
                line = line.substringAfter(':').trim()
            } else if (isSetCookieHeader) {
                line = line.substringAfter(':').trim()
            }

            val parts = line.split(';')
            val candidates = if (isSetCookieHeader) parts.take(1) else parts
            for (part in candidates) {
                val token = part.trim()
                val separator = token.indexOf('=')
                if (separator <= 0) continue
                val name = token.substring(0, separator).trim()
                var value = token.substring(separator + 1).trim()
                if (name.isEmpty() || name.equals("Cookie", ignoreCase = true) ||
                    name.equals("Set-Cookie", ignoreCase = true) ||
                    name.lowercase(Locale.ROOT) in ignoredAttributes
                ) continue
                val validName = name.matches(Regex("""[!#$%&'*+.^_`|~0-9A-Za-z_-]+"""))
                if (!validName) continue
                if (value.length >= 2 && value.first() == '"' && value.last() == '"') {
                    value = value.substring(1, value.length - 1)
                }
                if (value.isNotEmpty() && !value.any { it == '\r' || it == '\n' }) {
                    cookies[name] = value
                }
            }
        }
        return cookies
    }
}
