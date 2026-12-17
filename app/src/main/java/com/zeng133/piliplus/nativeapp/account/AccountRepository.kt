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

data class AccountSummary(
    val profile: AccountProfile,
    val money: Double,
    val level: Int,
    val currentExp: Long,
    val nextExp: Long,
    val dynamicCount: Long,
    val following: Long,
    val follower: Long,
)

data class AccountImportResult(
    val accountIds: List<String>,
    val activeAccountId: String,
    val fromPiliPlusExport: Boolean,
)

class AccountRepository(
    private val sessions: AccountSessionStore,
    private val http: BiliHttpClient,
) {
    /**
     * Original PiliPlus About -> "导入/导出登录信息" serializes
     * Accounts.account.toMap(): { "<mid>": LoginAccount.toJson(), ... }.
     * This is intentionally imported as account records (offline), not parsed
     * as a Cookie header and not re-serialized into a new cookie string.
     */
    fun isPiliPlusAccountExport(raw: String): Boolean {
        val root = runCatching { JSONObject(raw.trim()) }.getOrNull() ?: return false
        if (root.optJSONObject("cookies") != null) return true
        val keys = root.keys()
        while (keys.hasNext()) {
            val value = root.optJSONObject(keys.next()) ?: continue
            if (value.optJSONObject("cookies") != null) return true
        }
        return false
    }

    /**
     * Imports the exact JSON shape emitted by Accounts.account.toMap().
     * Each outer key is a UID; each value contains cookies/accessKey/refresh/buvid/type.
     * All accounts are imported, and the record marked AccountType.main (0)
     * becomes the active account. If no main marker exists, the first record wins.
     */
    fun importPiliPlusAccountExport(raw: String): AccountImportResult {
        val root = JSONObject(raw.trim())
        val entries = ArrayList<Pair<String, AccountSessionStore.Session>>()

        if (root.optJSONObject("cookies") != null) {
            val cookies = readCookieObject(root.optJSONObject("cookies")!!)
            val mid = cookies["DedeUserID"]?.takeIf(String::isNotBlank)
                ?: throw IllegalArgumentException("原版账号 JSON 的 cookies 中缺少 DedeUserID")
            entries += mid to sessionFromExport(mid, root, cookies)
        } else {
            val keys = root.keys()
            while (keys.hasNext()) {
                val exportedId = keys.next()
                val accountJson = root.optJSONObject(exportedId)
                    ?: throw IllegalArgumentException("账号 $exportedId 的数据不是 JSON 对象")
                val cookieJson = accountJson.optJSONObject("cookies")
                    ?: throw IllegalArgumentException("账号 $exportedId 缺少 cookies 对象")
                val cookies = readCookieObject(cookieJson)
                val cookieMid = cookies["DedeUserID"]?.takeIf(String::isNotBlank)
                    ?: throw IllegalArgumentException("账号 $exportedId 的 cookies 中缺少 DedeUserID")
                if (exportedId != cookieMid) {
                    throw IllegalArgumentException("外层 UID $exportedId 与 DedeUserID $cookieMid 不一致")
                }
                entries += exportedId to sessionFromExport(exportedId, accountJson, cookies)
            }
        }

        if (entries.isEmpty()) throw IllegalArgumentException("没有找到原版 PiliPlus 账号记录")
        val missingSession = entries.firstOrNull { it.second.cookies["SESSDATA"].isNullOrBlank() }
        if (missingSession != null) {
            throw IllegalArgumentException("账号 ${missingSession.first} 缺少 SESSDATA，无法作为登录账号导入")
        }

        // Parse and validate the full file before mutating persistent account data.
        entries.forEach { (_, session) ->
            sessions.save(session)
            http.invalidateAccount(session.id)
        }

        val active = entries.firstOrNull { 0 in it.second.accountTypes }?.first ?: entries.first().first
        sessions.setActiveAccount(active)
        return AccountImportResult(
            accountIds = entries.map { it.first },
            activeAccountId = active,
            fromPiliPlusExport = true,
        )
    }

    private fun sessionFromExport(
        id: String,
        accountJson: JSONObject,
        cookies: Map<String, String>,
    ): AccountSessionStore.Session {
        val accessKey = optionalJsonString(accountJson, "accessKey")
        val refresh = optionalJsonString(accountJson, "refresh")
        val buvid = optionalJsonString(accountJson, "buvid") ?: cookies["buvid3"]
        val types = accountJson.optJSONArray("type")?.let { json ->
            (0 until json.length()).map { json.optInt(it) }.distinct()
        }.orEmpty()
        return AccountSessionStore.Session(
            id = id,
            cookies = cookies,
            accessKey = accessKey,
            csrf = cookies["bili_jct"],
            buvid = buvid,
            loggedIn = true,
            refresh = refresh,
            accountTypes = types,
        )
    }

    private fun optionalJsonString(json: JSONObject, key: String): String? {
        if (!json.has(key) || json.isNull(key)) return null
        return json.optString(key).takeIf { it.isNotBlank() && it != "null" }
    }

    private fun readCookieObject(json: JSONObject): Map<String, String> = buildMap {
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val rawValue = json.opt(key) ?: continue
            if (rawValue == JSONObject.NULL) continue
            val value = when (rawValue) {
                is String -> rawValue
                else -> rawValue.toString()
            }.trim()
            if (value.isNotEmpty()) put(key, value)
        }
    }

    /** Imports a Cookie request header and verifies it with /x/member/web/account. */
    @Throws(IOException::class)
    fun importCookie(rawCookie: String): AccountProfile {
        val cookies = parseCookie(rawCookie)
        if (cookies["SESSDATA"].isNullOrBlank()) {
            throw IllegalArgumentException("Cookie 中缺少 SESSDATA")
        }

        val temporaryId = "import_${java.util.UUID.randomUUID()}"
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
            // Match original PiliPlus Cookie login: check /x/member/web/account first.
            val accountResponse = http.get("/x/member/web/account", temporaryId)
            val accountBody = accountResponse.use { it.body?.string().orEmpty() }
            if (!accountResponse.isSuccessful) {
                throw IOException("Cookie 验证请求失败（HTTP ${accountResponse.code}）")
            }
            val accountRoot = JSONObject(accountBody)
            if (accountRoot.optInt("code", -1) != 0) {
                throw IOException(accountRoot.optString("message", "Cookie 已失效，请重新登录"))
            }

            // Then load the exact profile fields used by PiliPlus' Mine page.
            val response = http.get("/x/web-interface/nav", temporaryId)
            val body = response.use { it.body?.string().orEmpty() }
            if (!response.isSuccessful) throw IOException("账号资料请求失败（HTTP ${response.code}）")
            val root = JSONObject(body)
            if (root.optInt("code", -1) != 0) {
                throw IOException(root.optString("message", "账号资料获取失败"))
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

    /** Original MineController calls /nav and /nav/stat for the user card. */
    @Throws(IOException::class)
    fun currentSummary(accountId: String): AccountSummary {
        val navResponse = http.get("/x/web-interface/nav", accountId)
        val navBody = navResponse.use { it.body?.string().orEmpty() }
        if (!navResponse.isSuccessful) {
            throw IOException("账号信息请求失败（HTTP ${navResponse.code}）")
        }
        val navRoot = JSONObject(navBody)
        if (navRoot.optInt("code", -1) != 0) {
            throw IOException(navRoot.optString("message", "账号信息获取失败"))
        }
        val nav = navRoot.optJSONObject("data") ?: throw IOException("账号信息为空")
        if (!nav.optBoolean("isLogin", false)) throw IOException("Cookie 已失效，请重新登录")
        val mid = nav.optLong("mid").takeIf { it > 0L }?.toString()
            ?: throw IOException("账号 UID 无效")
        val levelInfo = nav.optJSONObject("level_info") ?: JSONObject()

        val statResponse = http.get("/x/web-interface/nav/stat", accountId)
        val statBody = statResponse.use { it.body?.string().orEmpty() }
        if (!statResponse.isSuccessful) {
            throw IOException("账号统计请求失败（HTTP ${statResponse.code}）")
        }
        val statRoot = JSONObject(statBody)
        if (statRoot.optInt("code", -1) != 0) {
            throw IOException(statRoot.optString("message", "账号统计获取失败"))
        }
        val stat = statRoot.optJSONObject("data") ?: JSONObject()
        return AccountSummary(
            profile = AccountProfile(
                mid = mid,
                name = nav.optString("uname", "Bilibili 用户"),
                avatar = nav.optString("face"),
            ),
            money = nav.optDouble("money", 0.0),
            level = levelInfo.optInt("current_level", 0),
            currentExp = levelInfo.optLong("current_exp", 0L),
            nextExp = levelInfo.optLong("next_exp", 0L),
            dynamicCount = stat.optLong("dynamic_count", 0L),
            following = stat.optLong("following", 0L),
            follower = stat.optLong("follower", 0L),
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
            return readCookieObject(values)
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
