package com.zeng133.piliplus.nativeapp.data

import com.zeng133.piliplus.nativeapp.model.FavoriteFolder
import com.zeng133.piliplus.nativeapp.model.FavoriteFolderPage
import com.zeng133.piliplus.nativeapp.model.FavoriteVideo
import com.zeng133.piliplus.nativeapp.model.FavoriteVideoPage
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import org.json.JSONObject
import java.io.IOException

/**
 * Native implementation of PiliPlus FavHttp.userfavFolder and
 * FavHttp.userFavFolderDetail. All requests are executed by the caller's
 * background executor and use the selected account's isolated Cookie jar.
 */
class FavoriteRepository(private val http: BiliHttpClient) {

    fun loadFolders(
        accountId: String,
        page: Int = 1,
        pageSize: Int = 20,
    ): FavoriteFolderPage {
        require(accountId.isNotBlank()) { "收藏夹需要登录账号" }
        val response = http.get(
            "/x/v3/fav/folder/created/list",
            accountId,
            mapOf(
                "pn" to page.toString(),
                "ps" to pageSize.toString(),
                "up_mid" to accountId,
            ),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("收藏夹请求 HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "收藏夹获取失败"))
        }
        val data = root.optJSONObject("data") ?: throw IOException("收藏夹数据为空")
        val array = data.optJSONArray("list")
        val folders = buildList {
            if (array != null) {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optLong("id")
                    if (id <= 0L) continue
                    add(
                        FavoriteFolder(
                            id = id,
                            fid = item.optLong("fid"),
                            mid = item.optLong("mid"),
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
        val total = data.optInt("count", folders.size)
        val hasMore = if (data.has("has_more")) {
            data.optBoolean("has_more")
        } else {
            page * pageSize < total || folders.size >= pageSize
        }
        return FavoriteFolderPage(folders, hasMore, total)
    }

    fun loadFolderVideos(
        accountId: String,
        mediaId: Long,
        page: Int = 1,
        pageSize: Int = 20,
    ): FavoriteVideoPage {
        require(accountId.isNotBlank()) { "收藏夹内容需要登录账号" }
        require(mediaId > 0L) { "收藏夹 ID 无效" }
        val response = http.get(
            "/x/v3/fav/resource/list",
            accountId,
            mapOf(
                "media_id" to mediaId.toString(),
                "pn" to page.toString(),
                "ps" to pageSize.toString(),
                "keyword" to "",
                "order" to "mtime",
                "type" to "0",
                "tid" to "0",
                "platform" to "web",
            ),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("收藏内容请求 HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "收藏内容获取失败"))
        }
        val data = root.optJSONObject("data") ?: throw IOException("收藏内容为空")
        val array = data.optJSONArray("medias")
        val videos = buildList {
            if (array != null) {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val ugc = item.optJSONObject("ugc")
                    val upper = item.optJSONObject("upper")
                    val count = item.optJSONObject("cnt_info")
                    val bvid = item.optString("bvid").takeIf(String::isNotBlank)
                        ?: item.optString("bv_id")
                    add(
                        FavoriteVideo(
                            id = item.optLong("id"),
                            type = item.optInt("type"),
                            title = item.optString("title"),
                            cover = normalizeUrl(item.optString("cover")),
                            intro = item.optString("intro"),
                            durationSeconds = item.optInt("duration"),
                            bvid = bvid,
                            cid = ugc?.optLong("first_cid") ?: item.optLong("cid"),
                            ownerName = upper?.optString("name").orEmpty(),
                            playCount = count?.optLong("play") ?: 0L,
                        )
                    )
                }
            }
        }
        val total = data.optInt("info_count", data.optJSONObject("info")?.optInt("media_count") ?: videos.size)
        val hasMore = if (data.has("has_more")) {
            data.optBoolean("has_more")
        } else {
            page * pageSize < total || videos.size >= pageSize
        }
        return FavoriteVideoPage(videos, hasMore, total)
    }

    private fun normalizeUrl(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://", ignoreCase = true) -> "https://" + value.substring(7)
        else -> value
    }
}
