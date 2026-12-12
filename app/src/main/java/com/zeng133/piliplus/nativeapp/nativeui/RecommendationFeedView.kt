package com.zeng133.piliplus.nativeapp.nativeui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.zeng133.piliplus.nativeapp.model.VideoItem
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Fully native recommendation grid. No Flutter view or PlatformView is involved. */
class RecommendationFeedView(
    context: Context,
    private val onRefresh: () -> Unit,
    private val onLoadMore: () -> Unit,
    private val onVideoClick: (VideoItem) -> Unit,
) : FrameLayout(context) {
    private val refresh = SwipeRefreshLayout(context)
    private val recycler = RecyclerView(context)
    private val status = TextView(context)
    private val adapter = FeedAdapter(context, onVideoClick)
    private var requestingMore = false

    init {
        setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
        recycler.layoutManager = GridLayoutManager(context, 2).apply {
            initialPrefetchItemCount = 4
        }
        recycler.adapter = adapter
        recycler.setHasFixedSize(true)
        recycler.setItemViewCacheSize(6)
        recycler.itemAnimator = null
        recycler.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        recycler.setPadding(dp(8), dp(8), dp(8), dp(12))
        recycler.clipToPadding = false

        refresh.setColorSchemeColors(Color.rgb(33, 150, 243))
        refresh.setOnRefreshListener(onRefresh)
        refresh.addView(recycler, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(refresh, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        status.apply {
            gravity = Gravity.CENTER
            textSize = 14f
            setTextColor(color(android.R.attr.textColorSecondary, Color.GRAY))
            visibility = View.GONE
        }
        addView(status, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                adapter.setScrolling(newState != RecyclerView.SCROLL_STATE_IDLE, rv)
            }

            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || requestingMore || adapter.itemCount == 0) return
                val manager = rv.layoutManager as GridLayoutManager
                if (manager.findLastVisibleItemPosition() >= adapter.itemCount - 4) {
                    requestingMore = true
                    onLoadMore()
                }
            }
        })
    }

    fun submit(items: List<VideoItem>, append: Boolean) {
        adapter.submit(items, append)
        requestingMore = false
        status.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        if (items.isEmpty()) status.text = "暂无推荐内容"
    }

    fun setRefreshing(value: Boolean) { refresh.isRefreshing = value }
    fun setLoading(value: Boolean) { requestingMore = value }

    fun showError(message: String, hasContent: Boolean) {
        refresh.isRefreshing = false
        requestingMore = false
        if (!hasContent) {
            status.text = message
            status.visibility = View.VISIBLE
        }
    }

    fun scrollToTop() { recycler.scrollToPosition(0) }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun color(attribute: Int, fallback: Int): Int {
        val value = TypedValue()
        return if (context.theme.resolveAttribute(attribute, value, true)) {
            if (value.resourceId != 0) runCatching { context.getColor(value.resourceId) }.getOrDefault(value.data)
            else value.data
        } else fallback
    }

    private class FeedAdapter(
        private val context: Context,
        private val onClick: (VideoItem) -> Unit,
    ) : RecyclerView.Adapter<FeedHolder>() {
        private val items = ArrayList<VideoItem>()
        private val cache = object : LruCache<String, Bitmap>(6 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = (value.byteCount / 1024).coerceAtLeast(1)
        }
        private val inFlight = ConcurrentHashMap.newKeySet<String>()
        private val pool = ThreadPoolExecutor(
            2, 2, 0L, TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(20),
            ThreadPoolExecutor.AbortPolicy(),
        )
        @Volatile private var scrolling = false

        fun submit(next: List<VideoItem>, append: Boolean) {
            if (append) {
                val start = items.size
                items.addAll(next)
                if (next.isNotEmpty()) notifyItemRangeInserted(start, next.size)
            } else {
                items.clear()
                items.addAll(next)
                notifyDataSetChanged()
            }
        }

        fun setScrolling(value: Boolean, recycler: RecyclerView) {
            if (scrolling == value) return
            scrolling = value
            if (value) {
                pool.queue.clear()
                inFlight.clear()
            } else {
                val manager = recycler.layoutManager as? GridLayoutManager ?: return
                val first = manager.findFirstVisibleItemPosition()
                val last = manager.findLastVisibleItemPosition()
                if (first >= 0 && last >= first) notifyItemRangeChanged(first, last - first + 1, "cover")
            }
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FeedHolder {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(color(android.R.attr.colorBackground, Color.WHITE))
                    cornerRadius = dp(4).toFloat()
                }
                isClickable = true
                isFocusable = true
                val out = TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)) {
                    foreground = context.getDrawable(out.resourceId)
                }
            }
            val cover = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(Color.rgb(232, 232, 232))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(104))
            }
            val title = TextView(context).apply {
                textSize = 13f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(color(android.R.attr.textColorPrimary, Color.DKGRAY))
                typeface = Typeface.DEFAULT
                setPadding(dp(7), dp(7), dp(7), dp(2))
            }
            val meta = TextView(context).apply {
                textSize = 10f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(color(android.R.attr.textColorSecondary, Color.GRAY))
                setPadding(dp(7), dp(3), dp(7), dp(8))
            }
            card.addView(cover)
            card.addView(title)
            card.addView(meta)
            return FeedHolder(card, cover, title, meta)
        }

        override fun onBindViewHolder(holder: FeedHolder, position: Int) {
            val item = items[position]
            holder.title.text = item.title
            holder.meta.text = listOf(item.ownerName, compact(item.viewCount), duration(item.durationSeconds))
                .filter(String::isNotBlank).joinToString(" · ")
            holder.cover.tag = item.cover
            holder.cover.setImageBitmap(null)
            val cached = cache.get(item.cover)
            if (cached != null) {
                holder.cover.setImageBitmap(cached)
            } else if (item.cover.isNotBlank() && !scrolling && inFlight.add(item.cover)) {
                val targetWidth = holder.cover.width.takeIf { it > 0 } ?: dp(180)
                try {
                    pool.execute {
                        val bitmap = download(item.cover, targetWidth)
                        inFlight.remove(item.cover)
                        if (bitmap != null) {
                            cache.put(item.cover, bitmap)
                            holder.cover.post {
                                if (holder.cover.tag == item.cover) holder.cover.setImageBitmap(bitmap)
                            }
                        }
                    }
                } catch (_: Exception) {
                    inFlight.remove(item.cover)
                }
            }
            holder.itemView.setOnClickListener { onClick(item) }
        }

        private fun download(url: String, targetWidth: Int): Bitmap? {
            var connection: HttpURLConnection? = null
            return try {
                connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 10000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 8.0.0) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
                    setRequestProperty("Referer", "https://www.bilibili.com/")
                }
                val bytes = connection.inputStream.use { it.readBytes() }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= targetWidth * 2) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                })
            } catch (_: Exception) {
                null
            } finally {
                connection?.disconnect()
            }
        }

        private fun compact(value: Long): String = when {
            value >= 100_000_000 -> "${value / 100_000_000}亿播放"
            value >= 10_000 -> "${value / 10_000}万播放"
            value > 0 -> "${value}播放"
            else -> ""
        }

        private fun duration(seconds: Int): String {
            if (seconds <= 0) return ""
            return "%d:%02d".format(seconds / 60, seconds % 60)
        }

        private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
        private fun color(attribute: Int, fallback: Int): Int {
            val value = TypedValue()
            return if (context.theme.resolveAttribute(attribute, value, true)) value.data else fallback
        }
    }

    private class FeedHolder(
        item: View,
        val cover: ImageView,
        val title: TextView,
        val meta: TextView,
    ) : RecyclerView.ViewHolder(item)
}
