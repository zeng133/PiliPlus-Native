package com.zeng133.piliplus.nativeapp.data

import com.zeng133.piliplus.nativeapp.model.VideoItem
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import org.json.JSONObject
import java.io.IOException

/** Popular feed endpoint and card mapping used by the original PiliPlus Hot page. */
class HotRepository(private val http: BiliHttpClient) {
    @Throws(IOException::class)
    fun load(page: Int, pageSize: Int = 20, accountId: String? = null): List<VideoItem> {
        val response = http.get(
            "/x/web-interface/popular",
            accountId = accountId,
            query = mapOf(
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to pageSize.toString(),
            ),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) {
            throw IOException("热门视频请求失败（HTTP " + response.code + "）")
        }
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "热门视频请求失败"))
        }
        val rows = root.optJSONObject("data")?.optJSONArray("list") ?: return emptyList()
        val result = ArrayList<VideoItem>(rows.length())
        for (i in 0 until rows.length()) {
            val item = rows.optJSONObject(i) ?: continue
            val owner = item.optJSONObject("owner") ?: JSONObject()
            val stat = item.optJSONObject("stat") ?: JSONObject()
            result += VideoItem(
                aid = item.optLong("aid"),
                bvid = item.optString("bvid"),
                cid = item.optLong("cid"),
                cover = normalize(item.optString("pic")),
                title = item.optString("title"),
                durationSeconds = parseDuration(item.opt("duration")),
                ownerName = owner.optString("name"),
                ownerMid = owner.optLong("mid"),
                viewCount = stat.optLong("view"),
                likeCount = stat.optLong("like"),
                reason = item.optString("tname").takeIf(String::isNotBlank),
                danmakuCount = stat.optLong("danmaku", stat.optLong("danmu")),
                isFollowed = item.optBoolean("is_followed", false),
            )
        }
        return result
    }

    private fun normalize(value: String): String = when {
        value.startsWith("//") -> "https:" + value
        value.startsWith("http://", ignoreCase = true) -> "https://" + value.substring(7)
        else -> value
    }

    private fun parseDuration(value: Any?): Int = when (value) {
        is Number -> value.toInt()
        is String -> value.split(":").mapNotNull(String::toIntOrNull)
            .fold(0) { total, part -> total * 60 + part }
        else -> 0
    }
}
