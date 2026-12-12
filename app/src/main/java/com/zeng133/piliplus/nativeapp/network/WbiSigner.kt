package com.zeng133.piliplus.nativeapp.network

import java.net.URLEncoder
import java.security.MessageDigest

object WbiSigner {
    private val mixinOrder = intArrayOf(
        46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
        27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13
    )

    fun mixinKey(original: String): String {
        require(original.length >= 64) { "Invalid WBI source key" }
        return mixinOrder.map { original[it] }.joinToString("").take(32)
    }

    fun sign(input: Map<String, String>, mixinKey: String, timestamp: Long): Map<String, String> {
        require(mixinKey.length == 32) { "Invalid WBI mixin key" }
        val params = LinkedHashMap(input)
        params["wts"] = timestamp.toString()
        val query = params.keys.sorted().joinToString("&") { key ->
            val value = params.getValue(key).replace(Regex("[!'()*]"), "")
            "${encode(key)}=${encode(value)}"
        }
        params["w_rid"] = md5(query + mixinKey)
        return params
    }

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
    private fun md5(value: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
