package com.zeng133.piliplus.nativeapp.data

import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.model.VideoRelationState
import com.zeng133.piliplus.nativeapp.model.FavoriteFolder
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import org.json.JSONObject
import java.io.IOException

/**
 * UGC detail interactions ported from PiliPlus VideoHttp/UgcIntroController:
 * relation state, like/dislike/coin/triple, favorite-folder selection,
 * watch-later and uploader follow.
 */
class VideoActionRepository(
    private val http: BiliHttpClient,
    private val sessions: AccountSessionStore,
) {
    fun loadRelationState(
        aid: Long,
        bvid: String,
        accountId: String?,
    ): VideoRelationState {
        val response = http.get(
            "/x/web-interface/archive/relation",
            accountId,
            mapOf("aid" to aid.toString(), "bvid" to bvid),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("视频互动状态 HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "视频互动状态获取失败"))
        }
        val data = root.optJSONObject("data") ?: JSONObject()
        return VideoRelationState(
            liked = data.optInt("like") == 1,
            disliked = data.optInt("dislike") == 1,
            coinCount = data.optInt("coin"),
            favorited = data.optInt("favorite") == 1,
            watchLater = data.optInt("watchlater") == 1,
        )
    }

    fun toggleLike(
        aid: Long,
        liked: Boolean,
        accountId: String?,
    ) {
        val session = requireLogin(accountId)
        // PiliPlus uses the Android endpoint; app accounts pass access_key as a query parameter.
        val response = http.postForm(
            "https://app.bilibili.com/x/v2/view/like",
            accountId,
            form = mapOf(
                "aid" to aid.toString(),
                "like" to if (liked) "0" else "1",
            ),
            query = session.accessKey?.let { mapOf("access_key" to it) } ?: emptyMap(),
        )
        ensureSuccess(response, "点赞操作失败")
    }

    fun toggleDislike(
        aid: Long,
        disliked: Boolean,
        accountId: String?,
    ) {
        val session = requireLogin(accountId)
        val accessKey = session.accessKey
            ?: throw IOException("点踩需要有效的 APP 登录凭据，请重新登录")
        val response = http.postForm(
            "https://app.bilibili.com/x/v2/view/dislike",
            accountId,
            form = mapOf(
                "aid" to aid.toString(),
                "dislike" to if (disliked) "0" else "1",
            ),
            query = mapOf("access_key" to accessKey),
        )
        ensureSuccess(response, "点踩操作失败")
    }

    fun addCoin(
        aid: Long,
        multiply: Int,
        selectLike: Boolean,
        accountId: String?,
    ) {
        requireLogin(accountId)
        val response = http.postForm(
            "https://app.bilibili.com/x/v2/view/coin/add",
            accountId,
            form = mapOf(
                "aid" to aid.toString(),
                "multiply" to multiply.coerceIn(1, 2).toString(),
                "select_like" to if (selectLike) "1" else "0",
            ),
            query = sessions.get(accountId).accessKey?.let { mapOf("access_key" to it) } ?: emptyMap(),
        )
        ensureSuccess(response, "投币失败")
    }

    fun triple(aid: Long, bvid: String, accountId: String?) {
        val session = requireLogin(accountId)
        val csrf = session.csrf ?: throw IOException("账号 Cookie 缺少 bili_jct，请重新登录")
        val response = http.postForm(
            "/x/web-interface/archive/like/triple",
            accountId,
            form = mapOf(
                "aid" to aid.toString(),
                "bvid" to bvid,
                "eab_x" to "2",
                "ramval" to "0",
                "source" to "web_normal",
                "ga" to "1",
                "csrf" to csrf,
                "spmid" to "333.788.0.0",
                "statistics" to """{"appId":100,"platform":5}""",
            ),
            headers = mapOf(
                "Origin" to "https://www.bilibili.com",
                "Referer" to "https://www.bilibili.com/video/$bvid",
            ),
        )
        ensureSuccess(response, "一键三连失败")
    }

    fun loadFavoriteFoldersForVideo(
        aid: Long,
        accountId: String?,
    ): List<FavoriteFolder> {
        val session = requireLogin(accountId)
        val viewerMid = session.cookies["DedeUserID"]
            ?: throw IOException("登录 Cookie 缺少 DedeUserID，请重新登录")
        val response = http.get(
            "/x/v3/fav/folder/created/list-all",
            accountId,
            mapOf(
                "up_mid" to viewerMid,
                "rid" to aid.toString(),
                "type" to "2",
            ),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("收藏夹状态 HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "收藏夹状态获取失败"))
        }
        val data = root.optJSONObject("data") ?: JSONObject()
        val array = data.optJSONArray("list") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optLong("id")
                if (id <= 0L) continue
                add(
                    FavoriteFolder(
                        id = id,
                        fid = item.optLong("fid"),
                        mid = item.optLong("mid", viewerMid.toLongOrNull() ?: 0L),
                        title = item.optString("title", "未命名收藏夹"),
                        cover = normalizeUrl(item.optString("cover")),
                        intro = item.optString("intro"),
                        mediaCount = item.optInt("media_count"),
                        attr = item.optInt("attr"),
                        favoriteState = item.optInt("fav_state"),
                    )
                )
            }
        }
    }

    fun updateFavoriteFolders(
        aid: Long,
        addIds: List<Long>,
        removeIds: List<Long>,
        accountId: String?,
    ) {
        val session = requireLogin(accountId)
        val csrf = session.csrf?.takeIf(String::isNotBlank)
            ?: session.cookies["bili_jct"]?.takeIf(String::isNotBlank)
            ?: throw IOException("账号 Cookie 缺少 bili_jct，请重新登录")
        val response = http.postForm(
            "/x/v3/fav/resource/batch-deal",
            accountId,
            form = mapOf(
                "resources" to "$aid:2",
                "add_media_ids" to addIds.joinToString(","),
                "del_media_ids" to removeIds.joinToString(","),
                "csrf" to csrf,
            ),
        )
        ensureSuccess(response, "收藏操作失败")
    }

    fun toggleWatchLater(
        aid: Long,
        bvid: String,
        isCurrentlyAdded: Boolean,
        accountId: String?,
    ) {
        val csrf = requireLogin(accountId).csrf
            ?: throw IOException("账号 Cookie 缺少 bili_jct，请重新登录")
        val path = if (isCurrentlyAdded) {
            "/x/v2/history/toview/v2/dels"
        } else {
            "/x/v2/history/toview/add"
        }
        val form = if (isCurrentlyAdded) {
            mapOf("resources" to aid.toString(), "csrf" to csrf)
        } else {
            mapOf("aid" to aid.toString(), "bvid" to bvid, "csrf" to csrf)
        }
        val response = http.postForm(path, accountId, form)
        ensureSuccess(response, if (isCurrentlyAdded) "移出稍后再看失败" else "已加入稍后再看失败")
    }

    /**
     * Reports UGC playback progress using the same web heartbeat endpoint as PiliPlus.
     * playedTimeSeconds is measured in seconds; -1 marks a completed video.
     */
    fun reportPlaybackProgress(
        bvid: String,
        cid: Long,
        playedTimeSeconds: Long,
        accountId: String?,
    ) {
        if (playedTimeSeconds == 0L || bvid.isBlank() || cid <= 0L) return
        val session = requireLogin(accountId)
        val csrf = session.csrf?.takeIf(String::isNotBlank)
            ?: session.cookies["bili_jct"]?.takeIf(String::isNotBlank)
            ?: throw IOException("账号 Cookie 缺少 bili_jct，请重新登录")
        val response = http.postForm(
            "/x/click-interface/web/heartbeat",
            accountId,
            form = mapOf(
                "bvid" to bvid,
                "cid" to cid.toString(),
                "type" to "3",
                "played_time" to playedTimeSeconds.toString(),
                "csrf" to csrf,
            ),
        )
        ensureSuccess(response, "观看进度上报失败")
    }

    fun sendDanmaku(
        cid: Long,
        bvid: String,
        message: String,
        progressMs: Long,
        accountId: String?,
    ) {
        val csrf = requireLogin(accountId).csrf
            ?: throw IOException("账号 Cookie 缺少 bili_jct，请重新登录")
        val response = http.postForm(
            "/x/v2/dm/post",
            accountId,
            form = mapOf(
                "type" to "1",
                "oid" to cid.toString(),
                "msg" to message,
                "mode" to "1",
                "bvid" to bvid,
                "progress" to progressMs.coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toString(),
                "color" to "16777215",
                "fontsize" to "25",
                "pool" to "0",
                "rnd" to (System.currentTimeMillis() * 1000L).toString(),
                "csrf" to csrf,
            ),
        )
        ensureSuccess(response, "弹幕发送失败")
    }

    fun addComment(aid: Long, message: String, accountId: String?) {
        val session = requireLogin(accountId)
        val csrf = session.csrf
            ?: throw IOException("账号 Cookie 缺少 bili_jct，请重新登录")
        val response = http.postForm(
            "/x/v2/reply/add",
            accountId,
            form = mapOf(
                "type" to "1",
                "oid" to aid.toString(),
                "message" to message,
                "plat" to "1",
                "csrf" to csrf,
            ),
            headers = mapOf(
                "Origin" to "https://www.bilibili.com",
                "Referer" to "https://www.bilibili.com/video/av$aid",
            ),
        )
        ensureSuccess(response, "发表评论失败")
    }

    fun toggleFollow(mid: Long, isFollowing: Boolean, accountId: String?) {
        val csrf = requireLogin(accountId).csrf
            ?: throw IOException("账号 Cookie 缺少 bili_jct，请重新登录")
        val response = http.postForm(
            "/x/relation/modify",
            accountId,
            form = mapOf(
                "fid" to mid.toString(),
                "act" to if (isFollowing) "2" else "1",
                "re_src" to "11",
                "gaia_source" to "web_main",
                "spmid" to "333.1387",
                "csrf" to csrf,
            ),
            headers = mapOf(
                "Origin" to "https://space.bilibili.com",
                "Referer" to "https://space.bilibili.com/$mid",
            ),
        )
        ensureSuccess(response, if (isFollowing) "取消关注失败" else "关注失败")
    }

    private fun requireLogin(accountId: String?): AccountSessionStore.Session {
        val session = sessions.get(accountId)
        if (!session.loggedIn || session.cookies["SESSDATA"].isNullOrBlank()) {
            throw IOException("请先登录 Bilibili 账号")
        }
        return session
    }

    private fun ensureSuccess(response: okhttp3.Response, fallback: String) {
        val code = response.code
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("$fallback（HTTP $code）")
        val root = runCatching { JSONObject(body) }.getOrElse {
            throw IOException("$fallback（服务器返回格式错误）")
        }
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message").ifBlank { fallback })
        }
    }

    private fun normalizeUrl(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://", ignoreCase = true) -> "https://" + value.substring(7)
        else -> value
    }
}
