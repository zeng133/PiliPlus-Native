package com.zeng133.piliplus.nativeapp.data

import android.content.Context
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class WatchHistoryItem(
    val title: String,
    val cover: String,
    val bvid: String,
    val aid: Long,
    val cid: Long,
    val epid: Long,
    val page: Int,
    val business: String,
    val authorName: String,
    val authorMid: Long,
    val viewAt: Long,
    val progressSeconds: Int,
    val durationSeconds: Int,
    val badge: String,
    val showTitle: String,
    val kid: Long,
) {
    val progressMs: Long
        get() = if (progressSeconds < 0) 0L else progressSeconds.toLong() * 1000L

    val deleteKey: String?
        get() = if (business.isNotBlank() && kid > 0L) "${business}_${kid}" else null

    val isUgcArchive: Boolean
        get() = business.isBlank() || business == "archive" || business == "ugc"
}

data class WatchHistoryPage(
    val items: List<WatchHistoryItem>,
)

class HistorySettingsStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "native_history_settings",
        Context.MODE_PRIVATE,
    )

    var paused: Boolean
        get() = preferences.getBoolean(KEY_PAUSED, false)
        set(value) {
            preferences.edit().putBoolean(KEY_PAUSED, value).apply()
        }

    companion object {
        private const val KEY_PAUSED = "history_paused"
    }
}

/** Mirrors PiliPlus UserHttp history cursor/status/delete/pause/clear endpoints. */
class HistoryRepository(
    private val http: BiliHttpClient,
    private val sessions: AccountSessionStore,
) {
    fun load(
        accountId: String,
        max: Long? = null,
        viewAt: Long? = null,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): WatchHistoryPage {
        val response = http.get(
            "/x/web-interface/history/cursor",
            accountId,
            mapOf(
                "type" to "all",
                "ps" to pageSize.toString(),
                "max" to (max ?: 0L).toString(),
                "view_at" to (viewAt ?: 0L).toString(),
            ),
        )
        val root = readRoot(response, "观看记录获取失败")
        val data = root.optJSONObject("data") ?: JSONObject()
        val array = data.optJSONArray("list") ?: JSONArray()
        val result = ArrayList<WatchHistoryItem>(array.length())
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            result += parseItem(item)
        }
        return WatchHistoryPage(result)
    }

    fun pauseStatus(accountId: String): Boolean {
        val response = http.get(
            "/x/v2/history/shadow",
            accountId,
            mapOf("jsonp" to "jsonp"),
        )
        val root = readRoot(response, "观看记录状态获取失败")
        val data = root.opt("data")
        return when (data) {
            is Boolean -> data
            is Number -> data.toInt() != 0
            is String -> data == "1" || data.equals("true", true)
            else -> false
        }
    }

    fun setPaused(accountId: String, paused: Boolean) {
        val csrf = requireCsrf(accountId)
        val response = http.postForm(
            "/x/v2/history/shadow/set",
            accountId,
            form = mapOf(
                "switch" to paused.toString(),
                "jsonp" to "jsonp",
                "csrf" to csrf,
            ),
        )
        readRoot(response, if (paused) "暂停观看记录失败" else "恢复观看记录失败")
    }

    fun delete(accountId: String, items: List<WatchHistoryItem>) {
        val keys = items.mapNotNull(WatchHistoryItem::deleteKey).distinct()
        if (keys.isEmpty()) throw IOException("所选记录缺少可删除标识")
        val response = http.postForm(
            "/x/v2/history/delete",
            accountId,
            form = mapOf(
                "kid" to keys.joinToString(","),
                "jsonp" to "jsonp",
                "csrf" to requireCsrf(accountId),
            ),
        )
        readRoot(response, "删除观看记录失败")
    }

    fun clear(accountId: String) {
        val response = http.postForm(
            "/x/v2/history/clear",
            accountId,
            form = mapOf(
                "jsonp" to "jsonp",
                "csrf" to requireCsrf(accountId),
            ),
        )
        readRoot(response, "清空观看记录失败")
    }

    private fun requireCsrf(accountId: String): String {
        val session = sessions.get(accountId)
        if (!session.loggedIn || session.cookies["SESSDATA"].isNullOrBlank()) {
            throw IOException("请先登录 Bilibili 账号")
        }
        return session.csrf?.takeIf(String::isNotBlank)
            ?: session.cookies["bili_jct"]?.takeIf(String::isNotBlank)
            ?: throw IOException("当前账号 Cookie 缺少 bili_jct，请重新登录")
    }

    private fun readRoot(response: okhttp3.Response, fallback: String): JSONObject {
        val httpCode = response.code
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("$fallback（HTTP $httpCode）")
        val root = runCatching { JSONObject(body) }
            .getOrElse { throw IOException("$fallback（服务器返回格式错误）") }
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message").ifBlank { fallback })
        }
        return root
    }

    private fun parseItem(json: JSONObject): WatchHistoryItem {
        val history = json.optJSONObject("history") ?: JSONObject()
        val covers = json.optJSONArray("covers")
        val cover = json.optString("cover").takeUnless { it.isBlank() || it == "null" }
            ?: covers?.optString(0).orEmpty()
        return WatchHistoryItem(
            title = json.stringValue("title").ifBlank { "未命名视频" },
            cover = normalizeUrl(cover),
            bvid = history.stringValue("bvid"),
            aid = history.optLong("oid").coerceAtLeast(0L),
            cid = history.optLong("cid").coerceAtLeast(0L),
            epid = history.optLong("epid").coerceAtLeast(0L),
            page = history.optInt("page").coerceAtLeast(0),
            business = history.stringValue("business"),
            authorName = json.stringValue("author_name"),
            authorMid = json.optLong("author_mid").coerceAtLeast(0L),
            viewAt = json.optLong("view_at").coerceAtLeast(0L),
            progressSeconds = json.optInt("progress"),
            durationSeconds = json.optInt("duration").coerceAtLeast(0),
            badge = json.stringValue("badge"),
            showTitle = json.stringValue("show_title"),
            kid = json.optLong("kid").coerceAtLeast(0L),
        )
    }

    private fun JSONObject.stringValue(key: String): String {
        val value = opt(key) ?: return ""
        if (value == JSONObject.NULL) return ""
        return value.toString().takeUnless { it == "null" }.orEmpty()
    }

    private fun normalizeUrl(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://", true) -> "https://" + value.substring(7)
        else -> value
    }

    companion object {
        const val DEFAULT_PAGE_SIZE = 20
    }
}
