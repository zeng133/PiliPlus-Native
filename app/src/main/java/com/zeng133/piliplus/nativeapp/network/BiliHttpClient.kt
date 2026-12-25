package com.zeng133.piliplus.nativeapp.network

import com.zeng133.piliplus.nativeapp.AppDiagnostics
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import android.os.SystemClock
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** One cookie jar and HTTP client per account slot. */
class BiliHttpClient(private val sessions: AccountSessionStore) : Closeable {
    private data class ClientSlot(val client: OkHttpClient)
    private val slots = ConcurrentHashMap<String, ClientSlot>()

    @Throws(IOException::class)
    fun get(
        pathOrUrl: String,
        accountId: String? = null,
        query: Map<String, String> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
    ): Response {
        val session = sessions.get(accountId)
        val base = if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            pathOrUrl.toHttpUrl()
        } else {
            ("https://api.bilibili.com/" + pathOrUrl.trimStart('/')).toHttpUrl()
        }
        val url = base.newBuilder().apply {
            query.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .header("Referer", "https://www.bilibili.com/")
            .apply {
                if (!session.accessKey.isNullOrBlank()) header("x-bili-accesskey", session.accessKey)
                headers.forEach { (key, value) -> header(key, value) }
            }
            .get()
            .build()
        val httpStartedAt = SystemClock.elapsedRealtime()
        val logPath = "${request.url.host}${request.url.encodedPath}"
        AppDiagnostics.log(
            "HTTP",
            "GET begin path=$logPath queryKeys=${query.keys.sorted().joinToString(",")} timeoutMs=30000"
        )
        return try {
            val response = slot(session.id).client.newCall(request).execute()
            AppDiagnostics.log(
                "HTTP",
                "GET response path=$logPath code=${response.code} elapsedMs=${SystemClock.elapsedRealtime() - httpStartedAt}"
            )
            response
        } catch (error: Throwable) {
            AppDiagnostics.log(
                "HTTP",
                "GET failed path=$logPath elapsedMs=${SystemClock.elapsedRealtime() - httpStartedAt}",
                error
            )
            throw error
        }
    }

    @Throws(IOException::class)
    fun postForm(
        pathOrUrl: String,
        accountId: String? = null,
        form: Map<String, String>,
        query: Map<String, String> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
    ): Response {
        val session = sessions.get(accountId)
        val base = if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            pathOrUrl.toHttpUrl()
        } else {
            ("https://api.bilibili.com/" + pathOrUrl.trimStart('/')).toHttpUrl()
        }
        val url = base.newBuilder().apply {
            query.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        val body = FormBody.Builder().apply {
            form.forEach { (key, value) -> add(key, value) }
        }.build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .header("Referer", "https://www.bilibili.com/")
            .apply {
                if (!session.accessKey.isNullOrBlank()) header("x-bili-accesskey", session.accessKey)
                headers.forEach { (key, value) -> header(key, value) }
            }
            .post(body)
            .build()
        val startedAt = SystemClock.elapsedRealtime()
        val logPath = "${request.url.host}${request.url.encodedPath}"
        AppDiagnostics.log(
            "HTTP",
            "POST begin path=$logPath formKeys=${form.keys.sorted().joinToString(",")} queryKeys=${query.keys.sorted().joinToString(",")}"
        )
        return try {
            val response = slot(session.id).client.newCall(request).execute()
            AppDiagnostics.log(
                "HTTP",
                "POST response path=$logPath code=${response.code} elapsedMs=${SystemClock.elapsedRealtime() - startedAt}"
            )
            response
        } catch (error: Throwable) {
            AppDiagnostics.log(
                "HTTP",
                "POST failed path=$logPath elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
                error
            )
            throw error
        }
    }

    @Throws(IOException::class)
    fun postBytes(
        pathOrUrl: String,
        accountId: String? = null,
        body: ByteArray,
        headers: Map<String, String> = emptyMap(),
    ): Response {
        val session = sessions.get(accountId)
        val url = if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            pathOrUrl.toHttpUrl()
        } else {
            ("https://app.bilibili.com/" + pathOrUrl.trimStart('/')).toHttpUrl()
        }
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/grpc")
            .header("Accept-Encoding", "identity")
            .header("Content-Type", "application/grpc")
            .header("TE", "trailers")
            .header("grpc-accept-encoding", "gzip")
            .header("Referer", "https://www.bilibili.com/")
            .apply {
                if (!session.accessKey.isNullOrBlank()) header("x-bili-accesskey", session.accessKey)
                headers.forEach { (key, value) -> header(key, value) }
            }
            .post(body.toRequestBody("application/grpc".toMediaType()))
            .build()
        val startedAt = SystemClock.elapsedRealtime()
        val logPath = "${request.url.host}${request.url.encodedPath}"
        AppDiagnostics.log("GRPC", "POST begin path=$logPath bytes=${body.size}")
        return try {
            val response = slot(session.id).client.newCall(request).execute()
            AppDiagnostics.log(
                "GRPC",
                "POST response path=$logPath code=${response.code} elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
            )
            response
        } catch (error: Throwable) {
            AppDiagnostics.log(
                "GRPC",
                "POST failed path=$logPath elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
                error,
            )
            throw error
        }
    }

    private fun slot(accountId: String): ClientSlot = slots.getOrPut(accountId) {
        val session = sessions.get(accountId)
        val jar = object : CookieJar {
            private val lock = Any()
            private val values = LinkedHashMap<String, Cookie>()

            init {
                session.cookies.forEach { (name, value) ->
                    Cookie.Builder().name(name).value(value).domain("bilibili.com").path("/")
                        .build().also { values[name] = it }
                }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(lock) {
                values.values.filter { it.matches(url) }
            }

            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                if (cookies.isEmpty()) return
                val snapshot = synchronized(lock) {
                    cookies.forEach { cookie ->
                        if (cookie.expiresAt <= System.currentTimeMillis()) values.remove(cookie.name)
                        else values[cookie.name] = cookie
                    }
                    values.mapValues { it.value.value }
                }
                sessions.saveCookieValues(accountId, snapshot)
            }
        }
        ClientSlot(
            OkHttpClient.Builder()
                .cookieJar(jar)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        )
    }

    /** Drop a cached CookieJar so newly imported credentials are loaded from storage. */
    fun invalidateAccount(accountId: String) {
        val old = slots.remove(accountId) ?: return
        old.client.dispatcher.cancelAll()
        old.client.connectionPool.evictAll()
        old.client.dispatcher.executorService.shutdown()
    }

    override fun close() {
        slots.keys.toList().forEach(::invalidateAccount)
    }

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 8.0.0) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}
