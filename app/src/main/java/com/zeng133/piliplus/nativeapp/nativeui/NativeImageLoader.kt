package com.zeng133.piliplus.nativeapp.nativeui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import android.util.LruCache

/**
 * Native equivalent of PiliPlus NetworkImgLayer's CachedNetworkImage behavior:
 * memory + disk cache, gapless image replacement, downsampled decoding and
 * asynchronous loading that continues while the list is scrolling.
 */
internal class NativeImageLoader private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val diskDir = File(appContext.cacheDir, "piliplus_image_cache").apply { mkdirs() }
    private val memory = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024L / 8L).toInt().coerceAtMost(32 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val pending = ConcurrentHashMap<String, CopyOnWriteArrayList<WeakReference<ImageView>>>()
    private val executor = ThreadPoolExecutor(
        3, 3, 30L, TimeUnit.SECONDS,
        LinkedBlockingQueue(80),
        ThreadPoolExecutor.AbortPolicy(),
    )

    fun load(url: String, target: ImageView, targetWidth: Int) {
        if (url.isBlank()) {
            target.tag = null
            target.setImageDrawable(null)
            return
        }
        val imageUrl = thumbnailUrl(url, DEFAULT_QUALITY)
        val previousUrl = target.tag as? String
        if (previousUrl != imageUrl) {
            // RecyclerView reuses ImageViews for different video cards.
            // Clear the old bitmap immediately; keep the rounded neutral
            // background as placeholder until the new image is decoded.
            target.setImageDrawable(null)
        }
        target.tag = imageUrl
        memory.get(imageUrl)?.let {
            target.setImageBitmap(it)
            return
        }

        val subscribers = pending[imageUrl]
        if (subscribers != null) {
            subscribers.add(WeakReference(target))
            return
        }
        val newSubscribers = CopyOnWriteArrayList<WeakReference<ImageView>>()
        newSubscribers.add(WeakReference(target))
        val existing = pending.putIfAbsent(imageUrl, newSubscribers)
        if (existing != null) {
            existing.add(WeakReference(target))
            return
        }

        try {
            executor.execute {
                val bitmap = runCatching {
                    readDisk(imageUrl, targetWidth) ?: download(imageUrl, targetWidth)
                }.getOrNull()
                if (bitmap != null) memory.put(imageUrl, bitmap)
                val targets = pending.remove(imageUrl).orEmpty()
                targets.forEach { reference ->
                    val imageView = reference.get() ?: return@forEach
                    imageView.post {
                        if (imageView.tag == imageUrl) {
                            if (bitmap != null) imageView.setImageBitmap(bitmap)
                            else imageView.setImageDrawable(null)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            pending.remove(imageUrl)
        }
    }

    /** Mirrors PiliPlus ImageUtils.thumbnailUrl with its default quality preference (10). */
    private fun thumbnailUrl(source: String, quality: Int): String {
        val url = source.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
        val suffix = Regex("(@(\\d+[a-z]_?)*)(\\..*)?$", RegexOption.IGNORE_CASE)
        val match = suffix.find(url)
        return if (match != null) {
            val extension = match.groups[3]?.value ?: ".webp"
            url.substring(0, match.range.first) + (match.groups[1]?.value ?: "") +
                "_" + quality + "q" + extension
        } else {
            url + "@" + quality + "q.webp"
        }
    }

    private fun cacheFile(url: String) = File(diskDir, md5(url) + ".img")

    private fun readDisk(url: String, targetWidth: Int): Bitmap? {
        val file = cacheFile(url)
        if (!file.isFile || file.length() <= 0L) return null
        file.setLastModified(System.currentTimeMillis())
        return decode(file, targetWidth)
    }

    private fun download(url: String, targetWidth: Int): Bitmap? {
        var connection: HttpURLConnection? = null
        val destination = cacheFile(url)
        val temporary = File(diskDir, destination.name + ".part")
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 15000
                instanceFollowRedirects = true
                useCaches = true
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Referer", "https://www.bilibili.com/")
                setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            }
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { input ->
                FileOutputStream(temporary).use { output -> input.copyTo(output, 32 * 1024) }
            }
            if (!temporary.renameTo(destination)) {
                temporary.copyTo(destination, overwrite = true)
                temporary.delete()
            }
            trimDiskCache()
            decode(destination, targetWidth)
        } catch (_: Exception) {
            temporary.delete()
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun decode(file: File, targetWidth: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val requested = targetWidth.coerceAtLeast(1)
        while (bounds.outWidth / (sample * 2) >= requested * 2) sample *= 2
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
            inDither = true
        })
    }

    private fun trimDiskCache() {
        val files = diskDir.listFiles()?.filter { it.isFile && it.extension == "img" } ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_DISK_BYTES) return
        for (file in files.sortedBy { it.lastModified() }) {
            if (total <= MAX_DISK_BYTES) break
            val size = file.length()
            if (file.delete()) total -= size
        }
    }

    private fun md5(value: String): String =
        MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    companion object {
        private const val MAX_DISK_BYTES = 120L * 1024L * 1024L
        private const val DEFAULT_QUALITY = 10
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 8.0.0) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36"

        @Volatile private var instance: NativeImageLoader? = null

        fun get(context: Context): NativeImageLoader =
            instance ?: synchronized(this) {
                instance ?: NativeImageLoader(context).also { instance = it }
            }
    }
}
