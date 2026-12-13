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
