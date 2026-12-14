package com.zeng133.piliplus.nativeapp

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Opt-in diagnostic log writer.
 * Android 10+ uses MediaStore Downloads; Android 7-9 uses the public folder
 * directly and requires WRITE_EXTERNAL_STORAGE.
 */
object AppDiagnostics {
    private const val TAG = "PiliPlusDiagnostics"
    private const val PREFS = "native_diagnostics"
    private const val KEY_ENABLED = "logging_enabled"
    private const val LOG_DIR = "piliplus_logs"
    private val URL_PATTERN = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val SECRET_PATTERN = Regex(
        """(SESSDATA|bili_jct|DedeUserID|access[_-]?key|x-bili-accesskey|authorization|cookie)=([^\s&;]+)""",
        RegexOption.IGNORE_CASE
    )

    @Volatile private var enabled = false
    @Volatile private var appContext: Context? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val writerExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "PiliPlus-log-writer").apply { isDaemon = true }
    }
    private val watchdogExecutor = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "PiliPlus-main-watchdog").apply { isDaemon = true }
    }

    private var watchdogTask: ScheduledFuture<*>? = null
    private var writer: BufferedWriter? = null
    private var currentUri: Uri? = null
    private var currentFile: File? = null
    private var lastWatchdogReportAt = 0L

    @Synchronized
    fun initialize(context: Context) {
        val app = context.applicationContext
        appContext = app
        enabled = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
        if (enabled) {
            log("SESSION", "diagnostic logging resumed; folder=${folderDescription()}")
            startWatchdog()
        }
    }

    fun isEnabled(): Boolean = enabled

    fun folderDescription(): String = "${Environment.DIRECTORY_DOWNLOADS}/$LOG_DIR"

    fun canWriteDownloads(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true
        return context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    @Synchronized
    fun setEnabled(context: Context, value: Boolean) {
        val app = context.applicationContext
        appContext = app
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, value).apply()

        if (value) {
            enabled = true
            log("SESSION", "diagnostic logging enabled; folder=${folderDescription()}")
            startWatchdog()
        } else {
            log("SESSION", "diagnostic logging disabled")
            enabled = false
            stopWatchdog()
            writerExecutor.execute { closeSink() }
        }
    }

    fun log(tag: String, message: String, error: Throwable? = null) {
        if (!enabled) return
        val safeMessage = redact(message)
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val thread = Thread.currentThread().name
        val base = "$now | +\${SystemClock.elapsedRealtime()}ms | $thread | $tag | $safeMessage"
        Log.i(TAG, "$tag: $safeMessage")
        val extra = error?.let { "\n" + redact(Log.getStackTraceString(it)).take(12000) }.orEmpty()
        val payload = base + extra + "\n"
        runCatching {
            writerExecutor.execute {
                runCatching { writeLine(payload) }.onFailure {
                    Log.e(TAG, "Unable to write diagnostic log", it)
                }
            }
        }.onFailure { Log.e(TAG, "Diagnostic writer rejected log", it) }
    }

    private fun redact(value: String): String {
        val withoutUrlQueries = URL_PATTERN.replace(value) { match ->
            runCatching {
                val uri = Uri.parse(match.value)
                "\${uri.scheme}://\${uri.host}\${uri.encodedPath.orEmpty()}"
            }.getOrDefault("<url-redacted>")
        }
        return SECRET_PATTERN.replace(withoutUrlQueries) { match ->
            "\${match.groupValues[1]}=<redacted>"
        }
    }

    fun logSafeUrl(tag: String, rawUrl: String) {
        val safe = runCatching {
            val uri = Uri.parse(rawUrl)
            buildString {
                append(uri.scheme ?: "https")
                append("://")
                append(uri.host ?: "unknown-host")
                append(uri.encodedPath.orEmpty())
            }
        }.getOrDefault("<invalid-url>")
        log(tag, "url=$safe")
    }

    private fun writeLine(line: String) {
        val context = appContext ?: return
        val target = writer ?: openSink(context).also { writer = it }
        target.write(line)
        // Flush each event: an ANR or force-stop must not leave the useful
        // tail of the diagnostic report trapped in a userspace buffer.
        target.flush()
    }

    private fun openSink(context: Context): BufferedWriter {
        val fileName = "piliplus-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}-${android.os.Process.myPid()}.log"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/$LOG_DIR"
                )
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore 无法创建下载日志文件")
            val output = resolver.openOutputStream(uri, "wa")
                ?: throw IllegalStateException("无法打开日志输出流：$uri")
            currentUri = uri
            BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8), 16 * 1024)
        } else {
            val directory = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                LOG_DIR
            )
            if (!directory.exists() && !directory.mkdirs()) {
                throw IllegalStateException("无法创建日志目录：${directory.absolutePath}")
            }
            val file = File(directory, fileName)
            currentFile = file
            BufferedWriter(file.outputStream().bufferedWriter(Charsets.UTF_8), 16 * 1024)
        }
    }

    private fun closeSink() {
        runCatching { writer?.flush() }
        runCatching { writer?.close() }
        writer = null
        currentUri = null
        currentFile = null
    }

    @Synchronized
    private fun startWatchdog() {
        if (watchdogTask != null) return
        watchdogTask = watchdogExecutor.scheduleWithFixedDelay({
            if (!enabled) return@scheduleWithFixedDelay
            val sentAt = SystemClock.elapsedRealtime()
            val acknowledged = CountDownLatch(1)
            mainHandler.post { acknowledged.countDown() }
            val responsive = runCatching { acknowledged.await(1500, TimeUnit.MILLISECONDS) }
                .getOrDefault(true)
            if (!responsive) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastWatchdogReportAt >= 5000) {
                    lastWatchdogReportAt = now
                    val mainThread = Looper.getMainLooper().thread
                    val mainStack = mainThread.stackTrace.joinToString("\n") { "    at $it" }
                    val relatedStacks = Thread.getAllStackTraces().entries
                        .asSequence()
                        .filter { (thread, _) ->
                            thread !== mainThread && thread.isAlive &&
                                listOf("flutter", "dart", "mpv", "codec", "okhttp", "pool")
                                    .any { key -> thread.name.contains(key, ignoreCase = true) }
                        }
                        .take(12)
                        .joinToString("\n") { (thread, trace) ->
                            "THREAD ${thread.name} state=${thread.state}\n" +
                                trace.take(30).joinToString("\n") { frame -> "    at $frame" }
                        }
                    log(
                        "ANR_WATCHDOG",
                        "main looper delayed for at least ${now - sentAt}ms; " +
                            "mainThreadState=${mainThread.state}\nMAIN THREAD STACK:\n$mainStack" +
                            if (relatedStacks.isBlank()) "" else "\nRELATED THREAD STACKS:\n$relatedStacks"
                    )
                }
            }
        }, 1, 2, TimeUnit.SECONDS)
    }

    @Synchronized
    private fun stopWatchdog() {
        watchdogTask?.cancel(false)
        watchdogTask = null
    }
}
