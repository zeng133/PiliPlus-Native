package com.zeng133.piliplus.nativeapp.data

import com.zeng133.piliplus.nativeapp.RecommendationSource
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.model.VideoItem
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import com.zeng133.piliplus.nativeapp.network.WbiSigner
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** The three recommendation sources implemented by the original PiliPlus. */
class RecommendationRepository(
    private val http: BiliHttpClient,
    private val sessions: AccountSessionStore,
) {
    private val mixinKeys = ConcurrentHashMap<String, String>()

    @Throws(IOException::class)
    fun load(
        freshIndex: Int,
        pageSize: Int = 20,
        accountId: String? = null,
        source: RecommendationSource = RecommendationSource.WEB,
    ): List<VideoItem> = when (source) {
        RecommendationSource.APP -> loadApp(freshIndex, accountId)
        RecommendationSource.WEB -> loadWeb(freshIndex, pageSize, accountId, desktop = false)
        RecommendationSource.DESKTOP -> loadWeb(freshIndex, 30, accountId, desktop = true)
    }

    private fun loadWeb(
        freshIndex: Int,
        pageSize: Int,
        accountId: String?,
        desktop: Boolean,
    ): List<VideoItem> {
        val cacheKey = accountId ?: "anonymous"
        val mixin = mixinKeys[cacheKey]?.takeIf(String::isNotBlank)
            ?: fetchMixinKey(accountId).also { mixinKeys[cacheKey] = it }
        val params = if (desktop) {
            linkedMapOf(
                "plat" to "1",
                "feed_version" to "V1",
                "ps" to pageSize.toString(),
                "fresh_idx" to freshIndex.toString(),
                "fresh_type" to if (freshIndex == 0) "0" else "4",
                "x_num" to "3",
                "y_num" to "4",
                "pc_wx_install" to "0",
                "pc_wx_gm_install" to "0",
            )
        } else {
            linkedMapOf(
                "version" to "1",
                "feed_version" to "V8",
                "homepage_ver" to "1",
                "ps" to pageSize.toString(),
                "fresh_idx" to freshIndex.toString(),
                "brush" to freshIndex.toString(),
                "fresh_type" to "4",
            )
        }
        val signed = WbiSigner.sign(
            params,
            mixin,
            System.currentTimeMillis() / 1000L,
        )
        val response = http.get("/x/web-interface/wbi/index/top/feed/rcmd", accountId, signed)
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("推荐 HTTP 错误（${response.code}）")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "Bilibili 推荐接口错误"))
        }
        val items = root.optJSONObject("data")?.optJSONArray("item") ?: return emptyList()
        val result = ArrayList<VideoItem>(items.length())
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            if (item.optString("goto") != "av") continue
            val owner = item.optJSONObject("owner") ?: JSONObject()
            val stat = item.optJSONObject("stat") ?: JSONObject()
            val reason = item.optJSONObject("rcmd_reason")?.optString("content")
            val aid = item.optLong("id")
            val bvid = item.optString("bvid")
            if (aid <= 0L || bvid.isBlank()) continue
            result += VideoItem(
                aid = aid,
                bvid = bvid,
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

    /** Android App feed: /x/v2/feed/index, parsed from player_args + args as PiliPlus does. */
    private fun loadApp(freshIndex: Int, accountId: String?): List<VideoItem> {
        val session = sessions.get(accountId)
        val params = linkedMapOf(
            "build" to "8430300",
            "c_locale" to "zh_CN",
            "channel" to "master",
            "column" to "2",
            "device" to "phone",
            "device_name" to "android",
            "device_type" to "0",
            "disable_rcmd" to "0",
            "flush" to "8",
            "fnval" to "976",
            "fnver" to "0",
            "force_host" to "2",
            "fourk" to "1",
            "guidance" to "1",
            "https_url_req" to "1",
            "idx" to freshIndex.toString(),
            "mobi_app" to "android_i",
            "network" to "wifi",
            "platform" to "android",
            "player_net" to "1",
            "pull" to if (freshIndex == 0) "true" else "false",
            "qn" to "32",
            "recsys_mode" to "0",
            "s_locale" to "zh_CN",
            "splash_id" to "",
            "statistics" to """{"appId":1,"platform":3,"version":"8.43.0","abtest":""}""",
            "voice_balance" to "0",
        )
        val headers = linkedMapOf(
            "fp_local" to FAKE_FP,
            "fp_remote" to FAKE_FP,
            "session_id" to "11111111",
            "env" to "prod",
            "app-key" to "android_hd",
            "User-Agent" to APP_USER_AGENT,
            "x-bili-trace-id" to TRACE_ID,
            "x-bili-aurora-eid" to "",
            "x-bili-aurora-zone" to "",
            "bili-http-engine" to "cronet",
        )
        (session.buvid ?: session.cookies["buvid3"])
            ?.takeIf(String::isNotBlank)
            ?.let { headers["buvid"] = it }

        val response = http.get(
            "https://app.bilibili.com/x/v2/feed/index",
            accountId,
            params,
            headers,
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("App 推荐 HTTP 错误（${response.code}）")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "App 推荐接口错误"))
        }
        val items = root.optJSONObject("data")?.optJSONArray("items") ?: return emptyList()
        val result = ArrayList<VideoItem>(items.length())
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            if (item.optString("card_goto") != "av") continue
            if (item.has("ad_info") || item.optInt("can_play", 1) != 1) continue
            val playerArgs = item.optJSONObject("player_args") ?: JSONObject()
            val args = item.optJSONObject("args") ?: JSONObject()
            val aid = playerArgs.optLong("aid").takeIf { it > 0L }
                ?: item.optString("param").toLongOrNull()
                ?: continue
            val bvid = item.optString("bvid").takeIf(String::isNotBlank) ?: avToBv(aid)
            val cid = playerArgs.optLong("cid")
            val reasonRaw = item.optString("rcmd_reason").takeUnless {
                it.isBlank() || it == "null" || it == "竖屏"
            }
            val followed = reasonRaw == "已关注" || reasonRaw == "新关注"
            result += VideoItem(
                aid = aid,
                bvid = bvid,
                cid = cid,
                cover = normalizeCover(item.optString("cover")),
                title = item.optString("title"),
                durationSeconds = playerArgs.optInt("duration").coerceAtLeast(0),
                ownerName = args.optString("up_name"),
                ownerMid = args.optLong("up_id"),
                viewCount = parseCount(item.optString("cover_left_text_1")),
                likeCount = parseCount(reasonRaw.orEmpty().takeIf { it.contains("赞") }.orEmpty()),
                reason = reasonRaw?.takeUnless { followed },
                danmakuCount = parseCount(item.optString("cover_left_text_2")),
                isFollowed = followed,
            )
        }
        return result
    }

    private fun fetchMixinKey(accountId: String?): String {
        val cacheKey = accountId ?: "anonymous"
        val mixin = mixinKeys[cacheKey]
        if (!mixin.isNullOrBlank()) return mixin
        val response = http.get("/x/web-interface/nav", accountId)
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("WBI key HTTP ${response.code}")
        val root = JSONObject(body)
        val apiCode = root.optInt("code", -1)
        val apiMessage = root.optString("message", "unknown API error")
        if (apiCode != 0 && apiCode != -101) {
            throw IOException("WBI key API error ($apiCode): $apiMessage")
        }
        val images = root.optJSONObject("data")?.optJSONObject("wbi_img")
            ?: throw IOException("WBI image data missing (API $apiCode: $apiMessage)")
        val img = fileName(images.optString("img_url"))
        val sub = fileName(images.optString("sub_url"))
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

    private fun avToBv(aid: Long): String {
        val data = "FcwAPNKTMug3GV5Lj7EJnHpWsx4tb8haYeviqBz6rkCy12mUSDQX9RdoZf"
        val bytes = "BV1000000000".toCharArray()
        var value = ((1L shl 51) or aid) xor 23442827791579L
        var index = bytes.lastIndex
        while (value > 0L && index >= 3) {
            bytes[index--] = data[(value % 58L).toInt()]
            value /= 58L
        }
        val first = bytes[3]
        bytes[3] = bytes[9]
        bytes[9] = first
        val second = bytes[4]
        bytes[4] = bytes[7]
        bytes[7] = second
        return String(bytes)
    }

    private fun parseCount(raw: String): Long {
        val match = COUNT_REGEX.find(raw) ?: return 0L
        val number = match.groupValues[1].toDoubleOrNull() ?: return 0L
        val multiplier = when (match.groupValues[2]) {
            "亿" -> 100_000_000.0
            "万" -> 10_000.0
            "千" -> 1_000.0
            else -> 1.0
        }
        return (number * multiplier).toLong().coerceAtLeast(0L)
    }

    companion object {
        private const val FAKE_FP = "1111111111111111111111111111111111111111111111111111111111111111"
        private const val TRACE_ID = "11111111111111111111111111111111:1111111111111111:0:0"
        private const val APP_USER_AGENT =
            "Mozilla/5.0 BiliDroid/2.0.1 (bbcallen@gmail.com) os/android model/android_hd mobi_app/android_hd build/2001100 channel/master innerVer/2001100 osVer/15 network/2"
        private val COUNT_REGEX = Regex("""([0-9]+(?:\\.[0-9]+)?)\\s*(亿|万|千)?""")
    }
}
