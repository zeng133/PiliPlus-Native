package com.zeng133.piliplus.nativeapp.data

import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import org.json.JSONObject
import java.io.IOException

data class CommentReplyItem(
    val id: Long,
    val parentId: Long,
    val rootId: Long,
    val username: String,
    val avatar: String,
    val message: String,
    val likeCount: Long,
    val publishTime: Long,
    val mid: Long,
    val isUp: Boolean,
)

data class CommentReplyPage(
    val items: List<CommentReplyItem>,
    val page: Int,
    val totalCount: Long,
    val hasMore: Boolean,
)

/**
 * Second-floor comment thread implementation corresponding to PiliPlus'
 * ReplyGrpc.detailList / VideoReplyReplyPanel flow.
 *
 * Bilibili's public x/v2/reply/reply endpoint uses page-number pagination,
 * unlike the cursor pagination used by the main comment list.
 */
class ReplyRepository(
    private val http: BiliHttpClient,
    private val sessions: AccountSessionStore,
) {
    fun loadReplies(
        aid: Long,
        rootId: Long,
        page: Int,
        accountId: String? = null,
        ownerMid: Long = 0L,
        pageSize: Int = PAGE_SIZE,
    ): CommentReplyPage {
        require(aid > 0L) { "视频 aid 无效" }
        require(rootId > 0L) { "根评论 ID 无效" }
        val requestedPage = page.coerceAtLeast(1)
        val requestedSize = pageSize.coerceIn(1, 20)
        val response = http.get(
            "/x/v2/reply/reply",
            accountId,
            mapOf(
                "oid" to aid.toString(),
                "type" to "1",
                "root" to rootId.toString(),
                "pn" to requestedPage.toString(),
                "ps" to requestedSize.toString(),
            ),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) {
            throw IOException("评论回复 HTTP ${response.code}")
        }
        val json = JSONObject(body)
        val code = json.optInt("code", -1)
        if (code != 0) {
            throw IOException(json.optString("message").ifBlank { "评论回复加载失败（$code）" })
        }
        val data = json.optJSONObject("data")
            ?: throw IOException("评论回复数据为空")
        val array = data.optJSONArray("replies")
        val items = buildList {
            if (array != null) {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val member = item.optJSONObject("member") ?: JSONObject()
                    val message = item.optJSONObject("content")
                        ?.optString("message").orEmpty()
                    val mid = item.optLong("mid", member.optLong("mid"))
                    val avatar = normalizeUrl(member.optString("avatar"))
                    val id = item.optLong("rpid")
                    if (id <= 0L || message.isBlank()) continue
                    add(
                        CommentReplyItem(
                            id = id,
                            parentId = item.optLong("parent", rootId),
                            rootId = item.optLong("root", rootId),
                            username = member.optString("uname").ifBlank { "用户" },
                            avatar = avatar,
                            message = message,
                            likeCount = item.optLong("like"),
                            publishTime = item.optLong("ctime"),
                            mid = mid,
                            isUp = ownerMid > 0L && mid == ownerMid,
                        )
                    )
                }
            }
        }
        val pageInfo = data.optJSONObject("page") ?: JSONObject()
        val totalCount = pageInfo.optLong("count")
        val actualPage = pageInfo.optInt("num", requestedPage).coerceAtLeast(1)
        val actualSize = pageInfo.optInt("size", requestedSize).coerceAtLeast(1)
        val hasMore = when {
            items.isEmpty() -> false
            totalCount > 0L -> actualPage.toLong() * actualSize < totalCount
            else -> items.size >= requestedSize
        }
        return CommentReplyPage(
            items = items,
            page = actualPage,
            totalCount = totalCount,
            hasMore = hasMore,
        )
    }

    fun addReply(
        aid: Long,
        rootId: Long,
        parentId: Long,
        message: String,
        accountId: String?,
        bvid: String = "",
    ) {
        val session = sessions.get(accountId)
        if (!session.loggedIn || session.cookies["SESSDATA"].isNullOrBlank()) {
            throw IOException("请先登录 Bilibili 账号")
        }
        val csrf = session.csrf ?: throw IOException("账号 Cookie 缺少 bili_jct，请重新登录")
        val text = message.trim()
        if (text.isBlank()) throw IOException("回复内容不能为空")
        if (text.length > 1000) throw IOException("回复内容不能超过 1000 字")

        val response = http.postForm(
            "/x/v2/reply/add",
            accountId,
            form = mapOf(
                "type" to "1",
                "oid" to aid.toString(),
                "root" to rootId.toString(),
                "parent" to parentId.toString(),
                "message" to text,
                "plat" to "1",
                "csrf" to csrf,
            ),
            headers = mapOf(
                "Origin" to "https://www.bilibili.com",
                "Referer" to if (bvid.isBlank()) {
                    "https://www.bilibili.com/"
                } else {
                    "https://www.bilibili.com/video/$bvid"
                },
            ),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) {
            throw IOException("回复发送失败（HTTP ${response.code}）")
        }
        val json = JSONObject(body)
        val code = json.optInt("code", -1)
        if (code != 0) {
            throw IOException(json.optString("message").ifBlank { "回复发送失败（$code）" })
        }
    }

    private fun normalizeUrl(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://", true) -> "https://" + value.substring(7)
        else -> value
    }

    companion object {
        const val PAGE_SIZE = 20
    }
}
