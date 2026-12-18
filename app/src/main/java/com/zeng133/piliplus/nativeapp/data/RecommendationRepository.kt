package com.zeng133.piliplus.nativeapp.data

import com.zeng133.piliplus.nativeapp.model.VideoItem
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import com.zeng133.piliplus.nativeapp.network.WbiSigner
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Kotlin implementation of the existing web recommendation endpoint and parameters. */
class RecommendationRepository(private val http: BiliHttpClient) {
    private val mixinKeys = ConcurrentHashMap<String, String>()

    @Throws(IOException::class)
    fun load(freshIndex: Int, pageSize: Int = 20, accountId: String? = null): List<VideoItem> {
        val cacheKey = accountId ?: "anonymous"
        val mixin = mixinKeys[cacheKey]?.takeIf(String::isNotBlank)
            ?: fetchMixinKey(accountId).also { mixinKeys[cacheKey] = it }
        val params = WbiSigner.sign(
            linkedMapOf(
                "version" to "1",
                "feed_version" to "V8",
                "homepage_ver" to "1",
                "ps" to pageSize.toString(),
                "fresh_idx" to freshIndex.toString(),
                "brush" to freshIndex.toString(),
                "fresh_type" to "4",
            ),
            mixin,
            System.currentTimeMillis() / 1000L,
        )
        val response = http.get("/x/web-interface/wbi/index/top/feed/rcmd", accountId, params)
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("Recommendation HTTP error")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) throw IOException(root.optString("message", "Bilibili API error"))
        val items = root.optJSONObject("data")?.optJSONArray("item") ?: return emptyList()
        val result = ArrayList<VideoItem>(items.length())
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            if (item.optString("goto") != "av") continue
            val owner = item.optJSONObject("owner") ?: JSONObject()
            val stat = item.optJSONObject("stat") ?: JSONObject()
            val reason = item.optJSONObject("rcmd_reason")?.optString("content")
            result += VideoItem(
                aid = item.optLong("id"),
                bvid = item.optString("bvid"),
                cid = item.optLong("cid"),
                cover = normalizeCover(item.optString("pic")),
                title = item.optString("title"),
                durationSeconds = parseDuration(item.opt("duration")),
                ownerName = owner.optString("name"),
                ownerMid = owner.optLong("mid"),
                viewCount = stat.optLong("view"),
                likeCount = stat.optLong("like"),
                reason = reason?.takeIf(String::isNotBlank),
                danmakuCount = stat.optLong("danmaku", stat.optLong("danmu")),
                isFollowed = item.optBoolean("is_followed", false),
            )
        }
        return result
    }

    private fun fetchMixinKey(accountId: String?): String {
        val response = http.get("/x/web-interface/nav", accountId)
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) {
            throw IOException("WBI key HTTP ${response.code}")
        }
        val root = JSONObject(body)
        val apiCode = root.optInt("code", -1)
        val apiMessage = root.optString("message", "unknown API error")

        // Bilibili returns code=-101 for anonymous visitors, but the WBI
        // image keys are still present in data.wbi_img and remain usable.
        if (apiCode != 0 && apiCode != -101) {
            throw IOException("WBI key API error ($apiCode): $apiMessage")
        }
        val images = root.optJSONObject("data")?.optJSONObject("wbi_img")
            ?: throw IOException("WBI image data missing (API $apiCode: $apiMessage)")
        val imgUrl = images.optString("img_url")
        val subUrl = images.optString("sub_url")
        val img = fileName(imgUrl)
        val sub = fileName(subUrl)
        if (img.length != 32 || sub.length != 32) {
            throw IOException("Invalid WBI image keys (API $apiCode): img=${img.length}, sub=${sub.length}")
        }
        return WbiSigner.mixinKey(img + sub)
    }

    private fun fileName(url: String): String =
        url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')

    private fun normalizeCover(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://", true) -> "https://" + value.substring(7)
        else -> value
    }

    private fun parseDuration(value: Any?): Int = when (value) {
        is Number -> value.toInt()
        is String -> value.split(":").mapNotNull(String::toIntOrNull)
            .fold(0) { total, part -> total * 60 + part }
        else -> 0
    }
}
