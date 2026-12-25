package com.zeng133.piliplus.nativeapp.data

import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import com.zeng133.piliplus.nativeapp.network.BiliReplyGrpcClient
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
    val isNote: Boolean = false,
    val replyCount: Long = 0L,
    val isPlaceholder: Boolean = false,
)

data class CommentReplyPage(
    val items: List<CommentReplyItem>,
    val page: Int,
    val totalCount: Long,
    val hasMore: Boolean,
    val targetFound: Boolean = false,
    val nextOffset: String = "",
    val rootItem: CommentReplyItem? = null,
)

data class CommentDialogPage(
    val items: List<CommentReplyItem>,
    val nextOffset: String,
    val hasMore: Boolean,
)

/**
 * Comment-thread repository using the original DetailList / DialogList
 * protobuf gRPC methods and opaque offset pagination.
 */
class ReplyRepository(
    private val http: BiliHttpClient,
    private val sessions: AccountSessionStore,
) {
    private val grpc = BiliReplyGrpcClient(http, sessions)
    fun loadReplies(
        aid: Long,
        rootId: Long,
        offset: String? = null,
        accountId: String? = null,
        ownerMid: Long = 0L,
        targetReplyId: Long = 0L,
        mode: Int = DEFAULT_SORT_MODE,
    ): CommentReplyPage = grpc.detailList(aid, rootId, targetReplyId, offset, mode, ownerMid, accountId)

    fun loadDialogReplies(
        aid: Long,
        rootId: Long,
        dialogId: Long,
        offset: String? = null,
        accountId: String? = null,
        ownerMid: Long = 0L,
    ): CommentDialogPage = grpc.dialogList(aid, rootId, dialogId, offset, ownerMid, accountId)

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
        const val DEFAULT_SORT_MODE = 3
    }
}
