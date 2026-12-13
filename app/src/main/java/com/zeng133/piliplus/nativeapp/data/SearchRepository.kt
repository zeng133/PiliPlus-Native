package com.zeng133.piliplus.nativeapp.data

import android.text.Html
import com.zeng133.piliplus.nativeapp.model.VideoItem
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import com.zeng133.piliplus.nativeapp.network.WbiSigner
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Native implementation of the original PiliPlus SearchHttp video search and suggestions. */
class SearchRepository(private val http: BiliHttpClient) {
    data class Suggestion(val term: String, val display: String)

    private val mixinKeys = ConcurrentHashMap<String, String>()

    data class SearchHit(
        val type: String,
        val title: String,
        val cover: String = "",
        val subtitle: String = "",
        val aid: Long = 0L,
        val bvid: String = "",
        val cid: Long = 0L,
        val mid: Long = 0L,
        val roomId: Long = 0L,
        val durationSeconds: Int = 0,
        val viewCount: Long = 0L,
    )
    data class SearchPage(val total: Int, val items: List<SearchHit>)
    data class Keyword(val keyword: String, val display: String, val reason: String = "")

    fun loadTrending(limit: Int = 10, accountId: String? = null): List<Keyword> {
        val response = http.get("/x/v2/search/trending/ranking", accountId, mapOf("limit" to limit.toString()))
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("热搜 HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) throw IOException(root.optString("message", "热搜加载失败"))
        val list = root.optJSONObject("data")?.optJSONArray("list") ?: return emptyList()
        return buildList {
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val word = item.optString("keyword")
                if (word.isNotBlank()) add(Keyword(word, item.optString("show_name", word), item.optString("recommend_reason")))
            }
        }
    }

    fun loadDiscover(accountId: String? = null): List<Keyword> {
        val response = http.get(
            "https://app.bilibili.com/x/v2/search/recommend",
            accountId,
            mapOf(
                "build" to "8430300",
                "channel" to "master",
                "version" to "8.43.0",
                "c_locale" to "zh_CN",
                "mobi_app" to "android",
                "platform" to "android",
                "s_locale" to "zh_CN",
                "from" to "2",
            ),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("搜索发现 HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) throw IOException(root.optString("message", "搜索发现加载失败"))
        val list = root.optJSONObject("data")?.optJSONArray("list") ?: return emptyList()
        return buildList {
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val word = item.optString("keyword")
                if (word.isNotBlank()) add(Keyword(word, item.optString("show_name", word), item.optString("recommend_reason")))
            }
        }
    }

    fun loadDefaultKeyword(accountId: String? = null): String {
        val response = http.get(
            "/x/web-interface/wbi/search/default",
            accountId,
            sign(emptyMap(), accountId),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("默认搜索词 HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) return ""
        return root.optJSONObject("data")?.optJSONObject("show_name")?.optString("text").orEmpty()
    }

    fun searchCategory(
        keyword: String,
        type: String,
        page: Int,
        order: String = "",
        duration: Int? = null,
        tids: Int? = null,
        accountId: String? = null,
    ): SearchPage {
        val baseParams = linkedMapOf(
            "search_type" to type,
            "keyword" to keyword,
            "page" to page.toString(),
            "page_size" to "20",
            "platform" to "pc",
            "web_location" to "1430654",
        ).apply {
            if (order.isNotBlank()) put("order", order)
            if (duration != null) put("duration", duration.toString())
            if (tids != null) put("tids", tids.toString())
        }
        val endpoint = if (type == "all") "/x/web-interface/wbi/search/all/v2" else "/x/web-interface/wbi/search/type"
        val refererType = if (type == "all") "all" else type
        val referer = "https://search.bilibili.com/$refererType?keyword=" +
            java.net.URLEncoder.encode(keyword, "UTF-8")
        val response = http.get(
            endpoint,
            accountId,
            sign(baseParams, accountId),
            headers = mapOf(
                "Origin" to "https://search.bilibili.com",
                "Referer" to referer,
                "User-Agent" to DESKTOP_USER_AGENT,
            ),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("搜索请求 HTTP ${response.code}")
        val root = JSONObject(body)
        val code = root.optInt("code", -1)
        if (code != 0) throw IOException(root.optString("message", "搜索失败（$code）"))
        val data = root.optJSONObject("data") ?: throw IOException("搜索结果为空")
        if (!data.isNull("v_voucher")) throw IOException("触发哔哩哔哩搜索风控，请稍后重试")
        val hits = ArrayList<SearchHit>()
        if (type == "all") {
            val groups = data.optJSONArray("result")
            if (groups != null) {
                for (i in 0 until groups.length()) {
                    val group = groups.optJSONObject(i) ?: continue
                    val groupType = group.optString("result_type")
                    val entries = group.optJSONArray("data") ?: continue
                    for (j in 0 until entries.length()) {
                        val entry = entries.optJSONObject(j) ?: continue
                        parseHit(groupType, entry)?.let { hits.add(it) }
                    }
                }
            }
        } else {
            val entries = data.optJSONArray("result")
            if (entries != null) {
                for (i in 0 until entries.length()) {
                    val entry = entries.optJSONObject(i) ?: continue
                    parseHit(type, entry)?.let { hits.add(it) }
                }
            }
        }
        return SearchPage(data.optInt("numResults", hits.size), hits)
    }

    private fun parseHit(type: String, item: JSONObject): SearchHit? =
        when (type) {
            "video" -> {
                val aid = item.optLong("aid")
                val bvid = item.optString("bvid")
                if (aid <= 0L || bvid.isBlank()) null else SearchHit(
                    type = type,
                    title = cleanTitle(item.optString("title")),
                    cover = normalizeCover(item.optString("pic")),
                    subtitle = listOf(item.optString("author"), formatCount(parseCount(item.opt("play"))) + "播放", item.optString("duration"))
                        .filter(String::isNotBlank).joinToString(" · "),
                    aid = aid,
                    bvid = bvid,
                    cid = item.optLong("cid"),
                    mid = item.optLong("mid"),
                    durationSeconds = parseDuration(item.optString("duration")),
                    viewCount = parseCount(item.opt("play")),
                )
            }
            "bili_user" -> SearchHit(
                type = type,
                title = item.optString("uname"),
                cover = normalizeCover(item.optString("upic")),
                subtitle = "粉丝 ${formatCount(parseCount(item.opt("fans")))} · 投稿 ${item.optString("videos")}",
                mid = item.optLong("mid"),
            )
            "media_bangumi", "media_ft" -> SearchHit(
                type = type,
                title = cleanTitle(item.optString("title")),
                cover = normalizeCover(item.optString("cover")),
                subtitle = listOf(item.optString("index_show"), item.optString("styles"), item.optString("areas"), item.optString("desc"))
                    .filter(String::isNotBlank).joinToString(" · "),
                mid = item.optLong("season_id", item.optLong("media_id")),
            )
            "live_room" -> SearchHit(
                type = type,
                title = cleanTitle(item.optString("title")),
                cover = normalizeCover(item.optString("cover")),
                subtitle = listOf(item.optString("uname"), "在线 ${formatCount(item.optLong("online"))}")
                    .filter(String::isNotBlank).joinToString(" · "),
                mid = item.optLong("uid"),
                roomId = item.optLong("roomid"),
            )
            "article" -> SearchHit(
                type = type,
                title = cleanTitle(item.optString("title")),
                cover = normalizeCover(item.optJSONArray("image_urls")?.optString(0).orEmpty()),
                subtitle = listOf(item.optString("desc"), item.optString("category_name"))
                    .filter(String::isNotBlank).joinToString(" · "),
                mid = item.optLong("mid"),
            )
            else -> null
        }

    private fun formatCount(value: Long): String = when {
        value >= 100_000_000 -> "${value / 100_000_000}亿"
        value >= 10_000 -> "${value / 10_000}万"
        else -> value.toString()
    }

    fun searchVideos(
        keyword: String,
        page: Int,
        order: String = "",
        accountId: String? = null,
    ): List<VideoItem> {
        val referer = "https://search.bilibili.com/video?keyword=" +
            java.net.URLEncoder.encode(keyword, "UTF-8")
        val params = sign(
            linkedMapOf(
                "search_type" to "video",
                "keyword" to keyword,
                "page" to page.toString(),
                "page_size" to "20",
                "platform" to "pc",
                "web_location" to "1430654",
            ).apply {
                if (order.isNotBlank()) put("order", order)
            },
            accountId,
        )
        val response = http.get(
            "/x/web-interface/wbi/search/type",
            accountId,
            params,
            headers = mapOf(
                "Origin" to "https://search.bilibili.com",
                "Referer" to referer,
                "User-Agent" to DESKTOP_USER_AGENT,
            ),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("搜索请求 HTTP ${response.code}")
        val root = JSONObject(body)
        val code = root.optInt("code", -1)
        if (code != 0) throw IOException(root.optString("message", "搜索失败（$code）"))
        val data = root.optJSONObject("data") ?: throw IOException("搜索结果为空")
        if (!data.isNull("v_voucher")) throw IOException("触发哔哩哔哩搜索风控，请稍后重试")
        val result = data.optJSONArray("result") ?: return emptyList()
        return buildList {
            for (i in 0 until result.length()) {
                val item = result.optJSONObject(i) ?: continue
                val aid = item.optLong("aid")
                val bvid = item.optString("bvid")
                if (aid <= 0L || bvid.isBlank()) continue
                add(
                    VideoItem(
                        aid = aid,
                        bvid = bvid,
                        // Search results do not always include cid. The detail page
                        // resolves the first page when cid is zero.
                        cid = item.optLong("cid"),
                        cover = normalizeCover(item.optString("pic")),
                        title = cleanTitle(item.optString("title")),
                        durationSeconds = parseDuration(item.optString("duration")),
                        ownerName = item.optString("author"),
                        ownerMid = item.optLong("mid"),
                        viewCount = parseCount(item.opt("play")),
                        likeCount = parseCount(item.opt("like")),
                        reason = null,
                    )
                )
            }
        }
    }

    fun searchSuggest(term: String, accountId: String? = null): List<Suggestion> {
        if (term.isBlank()) return emptyList()
        val params = sign(
            linkedMapOf(
                "term" to term,
                "highlight" to "0",
                "spmid" to "333.1365",
                "web_location" to "333.1365",
            ),
            accountId,
        )
        val response = http.get(
            "/x/web-interface/suggest",
            accountId,
            params,
            headers = mapOf("Referer" to "https://www.bilibili.com/"),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("搜索建议 HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) return emptyList()
        val tags = root.optJSONObject("data")?.optJSONObject("result")?.optJSONArray("tag")
            ?: return emptyList()
        return buildList {
            for (i in 0 until tags.length()) {
                val item = tags.optJSONObject(i) ?: continue
                val keyword = item.optString("term")
                if (keyword.isNotBlank()) {
                    add(Suggestion(keyword, cleanTitle(item.optString("name", keyword))))
                }
            }
        }
    }

    private fun sign(params: Map<String, String>, accountId: String?): Map<String, String> {
        val key = accountId ?: "anonymous"
        val mixin = mixinKeys[key] ?: fetchMixinKey(accountId).also { mixinKeys[key] = it }
        return WbiSigner.sign(params, mixin, System.currentTimeMillis() / 1000L)
    }

    private fun fetchMixinKey(accountId: String?): String {
        val response = http.get("/x/web-interface/nav", accountId)
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("WBI key HTTP ${response.code}")
        val root = JSONObject(body)
        val code = root.optInt("code", -1)
        if (code != 0 && code != -101) {
            throw IOException("WBI key API error ($code): ${root.optString("message")}")
        }
        val images = root.optJSONObject("data")?.optJSONObject("wbi_img")
            ?: throw IOException("WBI image key missing")
        val img = fileName(images.optString("img_url"))
        val sub = fileName(images.optString("sub_url"))
        if (img.length != 32 || sub.length != 32) throw IOException("Invalid WBI image keys")
        return WbiSigner.mixinKey(img + sub)
    }

    private fun fileName(url: String): String =
        url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')

    private fun cleanTitle(value: String): String {
        @Suppress("DEPRECATION")
        return Html.fromHtml(value.replace("<em class=\"keyword\">", "<b>").replace("</em>", "</b>"))
            .toString().trim()
    }

    private fun normalizeCover(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://", true) -> "https://" + value.substring(7)
        else -> value
    }

    private fun parseDuration(value: String): Int {
        val parts = value.trim().split(":").mapNotNull(String::toIntOrNull)
        return parts.fold(0) { total, part -> total * 60 + part }
    }

    private fun parseCount(value: Any?): Long {
        if (value is Number) return value.toLong()
        val text = value?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return 0L
        val multiplier = when {
            text.endsWith("亿") -> 100_000_000.0
            text.endsWith("万") -> 10_000.0
            else -> 1.0
        }
        val number = text.removeSuffix("亿").removeSuffix("万")
            .replace(",", "").toDoubleOrNull() ?: return 0L
        return (number * multiplier).toLong()
    }

    companion object {
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}
