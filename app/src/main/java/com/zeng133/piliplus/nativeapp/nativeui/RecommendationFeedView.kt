package com.zeng133.piliplus.nativeapp.nativeui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
        private val imageLoader = NativeImageLoader.get(context)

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
            // NativeImageLoader clears a reused holder when its cover URL changes;
            // cached covers remain immediate and uncached covers show the neutral placeholder.
            val targetWidth = holder.cover.width.takeIf { it > 0 } ?: dp(180)
            imageLoader.load(item.cover, holder.cover, targetWidth)
            holder.itemView.setOnClickListener { onClick(item) }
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
