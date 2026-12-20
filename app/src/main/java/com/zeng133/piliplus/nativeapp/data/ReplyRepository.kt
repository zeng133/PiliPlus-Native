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
    val dialogId: Long = 0L,
    val floor: Long = 0L,
)

data class CommentReplyPage(
    val items: List<CommentReplyItem>,
    val page: Int,
    val totalCount: Long,
    val hasMore: Boolean,
    val targetFound: Boolean = false,
)

data class CommentDialogPage(
    val items: List<CommentReplyItem>,
    val nextMinFloor: Long,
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
        targetReplyId: Long = 0L,
    ): CommentReplyPage {
        require(aid > 0L) { "视频 aid 无效" }
        require(rootId > 0L) { "根评论 ID 无效" }
        val requestedPage = page.coerceAtLeast(1)
        val requestedSize = pageSize.coerceIn(1, 20)

        fun fetchPage(pageNumber: Int): CommentReplyPage {
            val response = http.get(
                "/x/v2/reply/reply",
                accountId,
                mapOf(
                    "oid" to aid.toString(),
                    "type" to "1",
                    "root" to rootId.toString(),
                    "pn" to pageNumber.toString(),
                    "ps" to requestedSize.toString(),
                ),
            )
            val body = response.use { it.body?.string().orEmpty() }
            if (!response.isSuccessful) {
                throw IOException("评论回复 HTTP " + response.code)
            }
            val json = JSONObject(body)
            val code = json.optInt("code", -1)
            if (code != 0) {
                throw IOException(json.optString("message").ifBlank { "评论回复加载失败（" + code + "）" })
            }
            val data = json.optJSONObject("data")
                ?: throw IOException("评论回复数据为空")
            val pageInfo = data.optJSONObject("page") ?: JSONObject()
            val totalCount = pageInfo.optLong("count")
            val actualPage = pageInfo.optInt("num", pageNumber).coerceAtLeast(1)
            val actualSize = pageInfo.optInt("size", requestedSize).coerceAtLeast(1)
            val items = parseReplyItems(data.optJSONArray("replies"), rootId, ownerMid)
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
                targetFound = targetReplyId <= 0L || items.any { it.id == targetReplyId },
            )
        }

        var result = fetchPage(requestedPage)
        // The original PiliPlus gRPC detailList accepts an rpid and starts
        // around that reply. The legacy HTTP endpoint only exposes pn/ps, so
        // scan forward until the tapped preview reply is found, bounded by
        // the reported total and a safety cap.
        if (targetReplyId > 0L && !result.targetFound && requestedPage == 1) {
            val maxPages = if (result.totalCount > 0L) {
                ((result.totalCount + requestedSize - 1L) / requestedSize).toInt().coerceAtMost(MAX_TARGET_SCAN_PAGES)
            } else {
                MAX_TARGET_SCAN_PAGES
            }
            for (nextPage in 2..maxPages) {
                result = fetchPage(nextPage)
                if (result.targetFound || result.items.isEmpty() || !result.hasMore) break
            }
        }
        return result
    }

    /**
     * Fetches the conversation chain for one second-floor reply. This is a
     * different endpoint and result mode from the normal root-reply list.
     */
    fun loadDialogReplies(
        aid: Long,
        rootId: Long,
        dialogId: Long,
        minFloor: Long = 0L,
        accountId: String? = null,
        ownerMid: Long = 0L,
        pageSize: Int = PAGE_SIZE,
    ): CommentDialogPage {
        require(aid > 0L) { "视频 aid 无效" }
        require(rootId > 0L) { "根评论 ID 无效" }
        require(dialogId > 0L) { "对话 ID 无效" }
        val requestedSize = pageSize.coerceIn(1, 20)
        val params = linkedMapOf(
            "oid" to aid.toString(),
            "type" to "1",
            "root" to rootId.toString(),
            "dialog" to dialogId.toString(),
            "size" to requestedSize.toString(),
        )
        if (minFloor > 0L) params["min_floor"] = minFloor.toString()

        val response = http.get("/x/v2/reply/dialog/cursor", accountId, params)
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) {
            throw IOException("对话列表 HTTP " + response.code)
        }
        val json = JSONObject(body)
        val code = json.optInt("code", -1)
        if (code != 0) {
            throw IOException(json.optString("message").ifBlank { "对话列表加载失败（" + code + "）" })
        }
        val data = json.optJSONObject("data")
            ?: throw IOException("对话列表数据为空")
        val cursor = data.optJSONObject("cursor") ?: JSONObject()
        val pageMinFloor = cursor.optLong("min_floor")
        val items = parseReplyItems(data.optJSONArray("replies"), rootId, ownerMid)
        val nextMinFloor = (pageMinFloor - 1L).coerceAtLeast(0L)
        return CommentDialogPage(
            items = items,
            nextMinFloor = nextMinFloor,
            hasMore = items.isNotEmpty() && nextMinFloor > 0L,
        )
    }

    private fun parseReplyItems(
        array: org.json.JSONArray?,
        rootId: Long,
        ownerMid: Long,
    ): List<CommentReplyItem> {
        return buildList {
            if (array == null) return@buildList
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val member = item.optJSONObject("member") ?: JSONObject()
                val message = item.optJSONObject("content")?.optString("message").orEmpty()
                val mid = item.optLong("mid", member.optLong("mid"))
                val id = item.optLong("rpid")
                if (id <= 0L || message.isBlank()) continue
                add(
                    CommentReplyItem(
                        id = id,
                        parentId = item.optLong("parent", rootId),
                        rootId = item.optLong("root", rootId),
                        username = member.optString("uname").ifBlank { "用户" },
                        avatar = normalizeUrl(member.optString("avatar")),
                        message = message,
                        likeCount = item.optLong("like"),
                        publishTime = item.optLong("ctime"),
                        mid = mid,
                        isUp = ownerMid > 0L && mid == ownerMid,
                        dialogId = item.optLong("dialog"),
                        floor = item.optLong("floor"),
                    )
                )
            }
        }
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
        private const val MAX_TARGET_SCAN_PAGES = 20
    }
}
