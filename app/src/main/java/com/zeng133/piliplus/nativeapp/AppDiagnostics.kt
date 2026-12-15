package com.zeng133.piliplus.nativeapp

import android.app.ActivityManager
import android.app.ApplicationExitInfo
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
    private const val KEY_LAST_EXIT_TIMESTAMP = "last_exit_timestamp"
    private const val LOG_DIR = "piliplus_logs"
    private val URL_PATTERN = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val SECRET_PATTERN = Regex(
        """(SESSDATA|bili_jct|DedeUserID|access[_-]?key|x-bili-accesskey|authorization|cookie)=([^\s&;]+)""",
        RegexOption.IGNORE_CASE
    )

    @Volatile private var enabled = false
    @Volatile private var appContext: Context? = null

    // An asynchronous watchdog message bypasses Choreographer synchronization barriers.
    private val watchdogHandler = Handler(
        Looper.getMainLooper(),
        Handler.Callback { message ->
            (message.obj as? CountDownLatch)?.countDown()
            true
        }
    )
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
            logPreviousProcessExits(app)
            startWatchdog()
        }
    }

    @Suppress("NewApi")
    private fun logPreviousProcessExits(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !enabled) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastReported = prefs.getLong(KEY_LAST_EXIT_TIMESTAMP, 0L)
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val exits = runCatching {
            activityManager.getHistoricalProcessExitReasons(context.packageName, 0, 8)
        }.getOrElse {
            log("PROCESS_EXIT", "unable to query historical exit reasons", it)
            return
        }
        exits.asSequence()
            .filter { it.timestamp > lastReported }
            .sortedBy { it.timestamp }
            .forEach { info ->
                val reasonName = when (info.reason) {
                    ApplicationExitInfo.REASON_ANR -> "ANR"
                    ApplicationExitInfo.REASON_CRASH -> "JAVA_CRASH"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE_CRASH"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
                    ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
                    ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
                    ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
                    ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
                    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
                    ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
                    else -> "OTHER_${info.reason}"
                }
                log(
                    "PROCESS_EXIT",
                    "previous process exit reason=$reasonName status=${info.status} " +
                        "timestamp=${info.timestamp} process=${info.processName} " +
                        "description=${info.description.orEmpty()}"
                )
                val trace = runCatching {
                    info.traceInputStream?.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(4096)
                        var remaining = 256 * 1024
                        while (remaining > 0) {
                            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            remaining -= read
                        }
                        output.toString(Charsets.UTF_8.name())
                    }.orEmpty()
                }.getOrElse { "Unable to read system trace: ${it.message}" }
                if (trace.isNotBlank()) {
                    log("PROCESS_EXIT_TRACE", "previous process system trace:\\n${trace.take(256 * 1024)}")
                }
                prefs.edit().putLong(KEY_LAST_EXIT_TIMESTAMP, info.timestamp).apply()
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
        val base = "$now | +${SystemClock.elapsedRealtime()}ms | $thread | $tag | $safeMessage"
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
                "${uri.scheme}://${uri.host}${uri.encodedPath.orEmpty()}"
            }.getOrDefault("<url-redacted>")
        }
        return SECRET_PATTERN.replace(withoutUrlQueries) { match ->
            "${match.groupValues[1]}=<redacted>"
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
            val ping = watchdogHandler.obtainMessage(0, acknowledged).apply {
                isAsynchronous = true
            }
            val posted = watchdogHandler.sendMessage(ping)
            val responsive = posted && runCatching {
                acknowledged.await(1500, TimeUnit.MILLISECONDS)
            }.getOrDefault(true)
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
                                    .any { key -> thread.name.contains(key, ignoreCase = true) } ||
                                thread.name.contains("command", ignoreCase = true) ||
                                thread.name.contains("taskqueue", ignoreCase = true) ||
                                thread.name.contains("platform", ignoreCase = true)
                        }
                        .take(12)
                        .joinToString("\n") { (thread, trace) ->
                            "THREAD ${thread.name} state=${thread.state}\n" +
                                trace.take(30).joinToString("\n") { frame -> "    at $frame" }
                        }
                    log(
                        "ANR_WATCHDOG",
                        "main looper did not acknowledge asynchronous watchdog ping within 1500ms; " +
                            "elapsedMs=${now - sentAt} messagePosted=$posted " +
                            "mainThreadState=${mainThread.state} mainThreadAlive=${mainThread.isAlive}\n" +
                            "MAIN THREAD STACK:\n$mainStack" +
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
