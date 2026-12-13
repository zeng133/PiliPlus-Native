package com.zeng133.piliplus.nativeapp.model

import java.io.IOException

data class DanmakuItem(
    val id: Long,
    val progressMs: Int,
    val mode: Int,
    val fontSize: Int,
    val color: Int,
    val text: String,
)

/** Minimal protobuf decoder for bilibili community.service.dm.v1.DmSegMobileReply. */
object DanmakuProtoParser {
    fun parse(bytes: ByteArray): List<DanmakuItem> {
        if (bytes.isEmpty()) return emptyList()
        val reader = ProtoReader(bytes)
        val result = ArrayList<DanmakuItem>()
        while (!reader.exhausted()) {
            val tag = reader.readVarint().toInt()
            if (tag == 0) break
            val field = tag ushr 3
            val wire = tag and 7
            if (field == 1 && wire == 2) {
                val nested = ProtoReader(reader.readBytes())
                parseElement(nested)?.let(result::add)
            } else {
                reader.skip(wire)
            }
        }
        return result
    }

    private fun parseElement(reader: ProtoReader): DanmakuItem? {
        var id = 0L
        var progress = 0
        var mode = 1
        var fontSize = 25
        var color = 0x00ffffff
        var text = ""
        while (!reader.exhausted()) {
            val tag = reader.readVarint().toInt()
            if (tag == 0) break
            val field = tag ushr 3
            val wire = tag and 7
            when (field) {
                1 -> if (wire == 0) id = reader.readVarint() else reader.skip(wire)
                2 -> if (wire == 0) progress = reader.readVarint().toInt() else reader.skip(wire)
                3 -> if (wire == 0) mode = reader.readVarint().toInt() else reader.skip(wire)
                4 -> if (wire == 0) fontSize = reader.readVarint().toInt() else reader.skip(wire)
                5 -> if (wire == 0) color = reader.readVarint().toInt() else reader.skip(wire)
                7 -> if (wire == 2) text = reader.readBytes().toString(Charsets.UTF_8) else reader.skip(wire)
                else -> reader.skip(wire)
            }
        }
        if (text.isBlank() || progress < 0) return null
        return DanmakuItem(
            id = id,
            progressMs = progress,
            mode = mode,
            fontSize = fontSize.coerceIn(12, 64),
            color = color and 0x00ffffff,
            text = text,
        )
    }

    private class ProtoReader(private val data: ByteArray) {
        private var position = 0
        fun exhausted() = position >= data.size

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (shift < 64) {
                if (position >= data.size) throw IOException("Truncated protobuf varint")
                val value = data[position++].toInt() and 0xff
                result = result or ((value and 0x7f).toLong() shl shift)
                if ((value and 0x80) == 0) return result
                shift += 7
            }
            throw IOException("Malformed protobuf varint")
        }

        fun readBytes(): ByteArray {
            val length = readVarint().toInt()
            if (length < 0 || length > data.size - position) {
                throw IOException("Invalid protobuf length: $length")
            }
            val result = data.copyOfRange(position, position + length)
            position += length
            return result
        }

        fun skip(wire: Int) {
            when (wire) {
                0 -> readVarint()
                1 -> advance(8)
                2 -> {
                    val length = readVarint().toInt()
                    if (length < 0) throw IOException("Negative protobuf field length")
                    advance(length)
                }
                5 -> advance(4)
                else -> throw IOException("Unsupported protobuf wire type: $wire")
            }
        }

        private fun advance(count: Int) {
            if (count < 0 || count > data.size - position) {
                throw IOException("Truncated protobuf field")
            }
            position += count
        }
    }
}
