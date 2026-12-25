package com.zeng133.piliplus.nativeapp.network

import com.zeng133.piliplus.nativeapp.data.CommentDialogPage
import com.zeng133.piliplus.nativeapp.data.CommentReplyItem
import com.zeng133.piliplus.nativeapp.data.CommentReplyPage
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import android.util.Base64
import java.util.UUID
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Lightweight unary gRPC client for PiliPlus' DetailList and DialogList.
 * It encodes only their request fields and decodes the reply fields consumed
 * by the native comment UI, without adding a large protobuf runtime.
 */
class BiliReplyGrpcClient(
    private val http: BiliHttpClient,
    private val sessions: AccountSessionStore,
) {
    fun detailList(
        aid: Long, rootId: Long, targetReplyId: Long, offset: String?,
        mode: Int, ownerMid: Long, accountId: String?,
    ): CommentReplyPage {
        require(aid > 0L) { "视频 aid 无效" }
        require(rootId > 0L) { "根评论 ID 无效" }
        val request = ProtoWriter().apply {
            int64(1, aid)
            int64(2, 1L) // Video reply type
            int64(3, rootId)
            int64(4, targetReplyId)
            int64(6, 0L) // DetailListScene.REPLY
            int64(7, mode.toLong()) // Mode.MAIN_LIST_HOT / MAIN_LIST_TIME
            if (!offset.isNullOrEmpty()) message(8, ProtoWriter().apply { string(2, offset) }.toByteArray())
        }.toByteArray()

        val response = call(DETAIL_LIST_PATH, request, accountId)
        val rootBytes = response.bytes(3) ?: throw IOException("DetailList 响应缺少 root")
        val root = parseReply(rootBytes, rootId, ownerMid)
        val rootFields = ProtoFields.parse(rootBytes)
        val items = rootFields.bytesList(1).map { parseReply(it, rootId, ownerMid) }
        val pagination = response.bytes(8)?.let(ProtoFields::parse)
        val cursor = response.bytes(1)?.let(ProtoFields::parse)
        val nextOffset = pagination?.string(1).orEmpty()
        val ended = cursor?.long(4) == 1L || nextOffset.isBlank()
        return CommentReplyPage(
            items = items,
            page = 1,
            totalCount = root.replyCount,
            hasMore = !ended,
            targetFound = targetReplyId <= 0L || items.any { it.id == targetReplyId },
            nextOffset = nextOffset,
            rootItem = root,
        )
    }

    fun dialogList(
        aid: Long, rootId: Long, dialogId: Long, offset: String?,
        ownerMid: Long, accountId: String?,
    ): CommentDialogPage {
        require(aid > 0L) { "视频 aid 无效" }
        require(rootId > 0L) { "根评论 ID 无效" }
        require(dialogId > 0L) { "对话 ID 无效" }
        val request = ProtoWriter().apply {
            int64(1, aid)
            int64(2, 1L)
            int64(3, rootId)
            int64(4, dialogId)
            if (!offset.isNullOrEmpty()) message(6, ProtoWriter().apply { string(2, offset) }.toByteArray())
        }.toByteArray()

        val response = call(DIALOG_LIST_PATH, request, accountId)
        val items = response.bytesList(3).map { parseReply(it, rootId, ownerMid) }
        val pagination = response.bytes(5)?.let(ProtoFields::parse)
        val cursor = response.bytes(1)?.let(ProtoFields::parse)
        val nextOffset = pagination?.string(1).orEmpty()
        val ended = cursor?.long(4) == 1L || nextOffset.isBlank()
        return CommentDialogPage(items, nextOffset, items.isNotEmpty() && !ended)
    }

    private fun call(path: String, protobuf: ByteArray, accountId: String?): ProtoFields {
        val response = http.postBytes(
            path,
            accountId,
            frameRequest(protobuf),
            headers = grpcHeaders(sessions.get(accountId)),
        )
        return response.use { res ->
            if (!res.isSuccessful) throw IOException("gRPC HTTP ${res.code}: ${res.message}")
            val body = res.body?.bytes() ?: throw IOException("gRPC 响应体为空")
            // OkHttp exposes HTTP/2 trailers only after the response body is consumed.
            val trailers = runCatching { res.trailers() }.getOrNull()
            val grpcStatus = trailers?.get("grpc-status") ?: res.header("grpc-status")
            if (grpcStatus != null && grpcStatus != "0") {
                throw IOException(
                    trailers?.get("grpc-message")
                        ?: res.header("grpc-message")
                        ?: "gRPC status $grpcStatus",
                )
            }
            ProtoFields.parse(unframeResponse(body))
        }
    }

    private fun parseReply(bytes: ByteArray, fallbackRootId: Long, ownerMid: Long): CommentReplyItem {
        val f = ProtoFields.parse(bytes)
        val member = f.bytes(13)?.let(ProtoFields::parse)
        val content = f.bytes(12)?.let(ProtoFields::parse)
        val control = f.bytes(14)?.let(ProtoFields::parse)
        val mid = f.long(5).takeIf { it > 0L } ?: member?.long(1) ?: 0L
        val root = f.long(6).takeIf { it > 0L } ?: fallbackRootId
        return CommentReplyItem(
            id = f.long(2),
            parentId = f.long(7).takeIf { it > 0L } ?: root,
            rootId = root,
            username = member?.string(2).orEmpty().ifBlank { "用户" },
            avatar = normalizeUrl(member?.string(4).orEmpty()),
            message = content?.string(1).orEmpty(),
            likeCount = f.long(9),
            publishTime = f.long(10),
            mid = mid,
            isUp = ownerMid > 0L && mid == ownerMid,
            dialogId = f.long(8),
            floor = 0L,
            isNote = control?.long(18) == 1L || control?.long(27) == 1L,
            replyCount = f.long(11),
        )
    }

    private fun grpcHeaders(session: AccountSessionStore.Session): Map<String, String> {
        val buvid = session.buvid.orEmpty()
        val localeIds = ProtoWriter().apply {
            string(1, "zh")
            string(2, "Hans")
            string(3, "CN")
        }.toByteArray()
        val locale = ProtoWriter().apply {
            message(1, localeIds)
            message(2, localeIds)
            string(4, "Asia/Shanghai")
        }.toByteArray()
        val network = ProtoWriter().apply { int64(1, 1L) }.toByteArray() // WIFI
        val metadata = ProtoWriter().apply {
            if (!session.accessKey.isNullOrBlank()) string(1, session.accessKey)
            string(2, "android_hd")
            string(3, "android")
            int64(4, 2001100L)
            string(5, "master")
            if (buvid.isNotBlank()) string(6, buvid)
            string(7, "android")
        }.toByteArray()
        val device = ProtoWriter().apply {
            int64(1, 5L)
            int64(2, 2001100L)
            if (buvid.isNotBlank()) string(3, buvid)
            string(4, "android_hd")
            string(5, "android")
            string(6, "android")
            string(7, "master")
            string(8, "android")
            string(9, "android")
            string(10, "15")
            string(13, "2.0.1")
        }.toByteArray()
        val fawkes = ProtoWriter().apply {
            string(1, "android_hd")
            string(2, "prod")
            string(3, UUID.randomUUID().toString().replace("-", "").take(8))
        }.toByteArray()
        val headers = linkedMapOf(
            "User-Agent" to "Mozilla/5.0 BiliDroid/2.0.1 (bbcallen@gmail.com) os/android model/android_hd mobi_app/android_hd build/2001100 channel/master innerVer/2001100 osVer/15 network/2",
            "grpc-encoding" to "gzip",
            "gzip-accept-encoding" to "gzip,identity",
            "x-bili-gaia-vtoken" to "",
            "x-bili-aurora-zone" to "",
            "x-bili-trace-id" to "11111111111111111111111111111111:1111111111111111:0:0",
            "bili-http-engine" to "cronet",
            "x-bili-network-bin" to Base64.encodeToString(network, Base64.NO_WRAP),
            "x-bili-locale-bin" to Base64.encodeToString(locale, Base64.NO_WRAP),
            "x-bili-exps-bin" to "",
            "x-bili-fawkes-req-bin" to Base64.encodeToString(fawkes, Base64.NO_WRAP),
            "x-bili-device-bin" to Base64.encodeToString(device, Base64.NO_WRAP),
            "x-bili-metadata-bin" to Base64.encodeToString(metadata, Base64.NO_WRAP),
        )
        if (!session.accessKey.isNullOrBlank()) {
            headers["authorization"] = "identify_v1 ${session.accessKey}"
        }
        if (buvid.isNotBlank()) headers["buvid"] = buvid
        return headers
    }

    private fun normalizeUrl(value: String) = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://", true) -> "https://" + value.substring(7)
        else -> value
    }

    private fun frameRequest(data: ByteArray): ByteArray {
        val compressed = data.size > GZIP_THRESHOLD
        val payload = if (compressed) gzip(data) else data
        return ByteArray(5 + payload.size).also {
            it[0] = if (compressed) 1 else 0
            it[1] = (payload.size ushr 24).toByte()
            it[2] = (payload.size ushr 16).toByte()
            it[3] = (payload.size ushr 8).toByte()
            it[4] = payload.size.toByte()
            payload.copyInto(it, destinationOffset = 5)
        }
    }

    private fun unframeResponse(frame: ByteArray): ByteArray {
        if (frame.size < 5) throw IOException("gRPC 响应帧不完整")
        val flag = frame[0].toInt() and 0xff
        val length = ((frame[1].toInt() and 0xff) shl 24) or
            ((frame[2].toInt() and 0xff) shl 16) or
            ((frame[3].toInt() and 0xff) shl 8) or
            (frame[4].toInt() and 0xff)
        if (length < 0 || frame.size < length + 5) throw IOException("gRPC 响应长度错误")
        val payload = frame.copyOfRange(5, 5 + length)
        return when (flag) {
            0 -> payload
            1 -> GZIPInputStream(ByteArrayInputStream(payload)).use { it.readBytes() }
            else -> throw IOException("不支持的 gRPC 压缩标志：$flag")
        }
    }

    private fun gzip(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(data) }
        return out.toByteArray()
    }

    private class ProtoWriter {
        private val out = ByteArrayOutputStream()
        fun int64(field: Int, value: Long) {
            if (value == 0L) return
            tag(field, 0)
            varint(value)
        }
        fun string(field: Int, value: String) {
            if (value.isNotEmpty()) bytes(field, value.toByteArray(Charsets.UTF_8))
        }
        fun message(field: Int, value: ByteArray) = bytes(field, value)
        private fun bytes(field: Int, value: ByteArray) {
            tag(field, 2)
            varint(value.size.toLong())
            out.write(value)
        }
        private fun tag(field: Int, wire: Int) = varint(((field shl 3) or wire).toLong())
        private fun varint(value: Long) {
            var v = value
            while ((v and -128L) != 0L) {
                out.write((v.toInt() and 0x7f) or 0x80)
                v = v ushr 7
            }
            out.write(v.toInt())
        }
        fun toByteArray() = out.toByteArray()
    }

    private class ProtoFields private constructor(private val values: Map<Int, List<Any>>) {
        fun long(field: Int) = (values[field]?.firstOrNull() as? Long) ?: 0L
        fun string(field: Int) =
            (values[field]?.firstOrNull() as? ByteArray)?.toString(Charsets.UTF_8).orEmpty()
        fun bytes(field: Int) = values[field]?.firstOrNull() as? ByteArray
        fun bytesList(field: Int) = values[field].orEmpty().mapNotNull { it as? ByteArray }

        companion object {
            fun parse(data: ByteArray): ProtoFields {
                val values = LinkedHashMap<Int, MutableList<Any>>()
                var pos = 0
                fun varint(): Long {
                    var result = 0L
                    var shift = 0
                    while (pos < data.size && shift < 64) {
                        val byte = data[pos++].toInt() and 0xff
                        result = result or ((byte and 0x7f).toLong() shl shift)
                        if ((byte and 0x80) == 0) return result
                        shift += 7
                    }
                    throw IOException("protobuf varint 不完整")
                }
                while (pos < data.size) {
                    val key = varint().toInt()
                    val field = key ushr 3
                    val wire = key and 7
                    if (field == 0) throw IOException("protobuf field number 无效")
                    val value: Any = when (wire) {
                        0 -> varint()
                        1 -> {
                            if (pos + 8 > data.size) throw IOException("protobuf fixed64 不完整")
                            pos += 8
                            continue
                        }
                        2 -> {
                            val n = varint().toInt()
                            if (n < 0 || pos + n > data.size) throw IOException("protobuf 字段长度无效")
                            data.copyOfRange(pos, pos + n).also { pos += n }
                        }
                        5 -> {
                            if (pos + 4 > data.size) throw IOException("protobuf fixed32 不完整")
                            pos += 4
                            continue
                        }
                        else -> throw IOException("不支持的 protobuf wire type：$wire")
                    }
                    values.getOrPut(field) { ArrayList() }.add(value)
                }
                return ProtoFields(values)
            }
        }
    }

    companion object {
        private const val GZIP_THRESHOLD = 64
        private const val DETAIL_LIST_PATH = "/bilibili.main.community.reply.v1.Reply/DetailList"
        private const val DIALOG_LIST_PATH = "/bilibili.main.community.reply.v1.Reply/DialogList"
    }
}
