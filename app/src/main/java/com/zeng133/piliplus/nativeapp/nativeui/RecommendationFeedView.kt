package com.zeng133.piliplus.nativeapp.nativeui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.Rect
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
import com.zeng133.piliplus.nativeapp.R
import com.zeng133.piliplus.nativeapp.model.VideoItem
import java.util.Locale

/** Native two-column recommendation grid matching original PiliPlus VideoCardV. */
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
        setBackgroundColor(resolveColor(android.R.attr.colorBackground, Color.WHITE))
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
        recycler.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(
                outRect: Rect,
                view: View,
                parent: RecyclerView,
                state: RecyclerView.State,
            ) {
                val spacing = dp(4)
                outRect.set(spacing, spacing, spacing, spacing)
            }
        })

        refresh.setColorSchemeColors(Color.rgb(33, 150, 243))
        refresh.setOnRefreshListener(onRefresh)
        refresh.addView(recycler, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(refresh, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        status.apply {
            gravity = Gravity.CENTER
            textSize = 14f
            setTextColor(resolveColor(android.R.attr.textColorSecondary, Color.GRAY))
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

    private fun resolveColor(attribute: Int, fallback: Int): Int {
        val attrs = context.obtainStyledAttributes(intArrayOf(attribute))
        return try {
            attrs.getColorStateList(0)?.defaultColor ?: attrs.getColor(0, fallback)
        } finally {
            attrs.recycle()
        }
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
            val primary = resolveColor(android.R.attr.textColorPrimary, Color.WHITE)
            val secondary = resolveColor(android.R.attr.textColorSecondary, Color.GRAY)
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(resolveColor(android.R.attr.colorBackgroundFloating, resolveColor(android.R.attr.colorBackground, Color.WHITE)))
                    cornerRadius = dp(12).toFloat()
                }
                clipToOutline = true
                isClickable = true
                isFocusable = true
                foreground = selectableBackground()
            }

            // Original PiliPlus Style.aspectRatio = 16 / 10.
            val coverFrame = FrameLayout(context).apply {
                clipChildren = true
                clipToPadding = true
            }
            val cover = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    setColor(if (isNight()) 0xff424242.toInt() else 0xffe9ebee.toInt())
                }
            }
            coverFrame.addView(cover, FrameLayout.LayoutParams(-1, -1))

            val duration = TextView(context).apply {
                textSize = 10f
                includeFontPadding = false
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setPadding(dp(5), dp(3), dp(5), dp(3))
                background = GradientDrawable().apply {
                    cornerRadius = dp(3).toFloat()
                    setColor(0xb9000000.toInt())
                }
            }
            coverFrame.addView(
                duration,
                FrameLayout.LayoutParams(-2, dp(19), Gravity.BOTTOM or Gravity.END).apply {
                    rightMargin = dp(6)
                    bottomMargin = dp(6)
                },
            )
            card.addView(coverFrame, LinearLayout.LayoutParams(-1, dp(112)))

            val body = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(6), dp(5), dp(6), dp(5))
            }
            val title = TextView(context).apply {
                textSize = 13.5f
                includeFontPadding = false
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setLineSpacing(dp(1).toFloat(), 1f)
                setTextColor(primary)
            }
            body.addView(title, LinearLayout.LayoutParams(-1, dp(38)))

            val statsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(2))
            }
            statsRow.addView(statIcon(R.drawable.ic_stat_eye, secondary), LinearLayout.LayoutParams(dp(13), dp(13)))
            val viewCount = statText(secondary)
            statsRow.addView(viewCount, LinearLayout.LayoutParams(-2, -1).apply {
                leftMargin = dp(2)
                rightMargin = dp(7)
            })
            statsRow.addView(statIcon(R.drawable.ic_stat_subtitles, secondary), LinearLayout.LayoutParams(dp(13), dp(13)))
            val danmakuCount = statText(secondary)
            statsRow.addView(danmakuCount, LinearLayout.LayoutParams(-2, -1).apply {
                leftMargin = dp(2)
            })
            body.addView(statsRow, LinearLayout.LayoutParams(-1, dp(19)))

            val footer = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val reason = TextView(context).apply {
                textSize = 9f
                includeFontPadding = false
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(secondary)
                setPadding(dp(3), dp(2), dp(3), dp(2))
                background = GradientDrawable().apply {
                    cornerRadius = dp(3).toFloat()
                    setColor(if (isNight()) 0xff424242.toInt() else 0xfff1f2f3.toInt())
                }
            }
            footer.addView(reason, LinearLayout.LayoutParams(-2, dp(17)).apply {
                rightMargin = dp(4)
            })
            val owner = TextView(context).apply {
                textSize = 10f
                includeFontPadding = false
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(secondary)
            }
            footer.addView(owner, LinearLayout.LayoutParams(0, dp(17), 1f))
            val followed = TextView(context).apply {
                text = "已关注"
                textSize = 9f
                includeFontPadding = false
                setTextColor(secondary)
                visibility = View.GONE
            }
            footer.addView(followed, LinearLayout.LayoutParams(-2, dp(17)))
            body.addView(footer, LinearLayout.LayoutParams(-1, dp(18)))
            card.addView(body, LinearLayout.LayoutParams(-1, -2))

            return FeedHolder(card, cover, duration, title, viewCount, danmakuCount, reason, owner, followed)
        }

        override fun onBindViewHolder(holder: FeedHolder, position: Int) {
            val item = items[position]
            holder.title.text = item.title.ifBlank { "无标题视频" }
            holder.viewCount.text = compact(item.viewCount)
            holder.danmakuCount.text = compact(item.danmakuCount)
            holder.reason.text = item.reason.orEmpty()
            holder.reason.visibility = if (item.reason.isNullOrBlank()) View.GONE else View.VISIBLE
            holder.owner.text = item.ownerName.ifBlank { "UP主" }
            holder.followed.visibility = if (item.isFollowed) View.VISIBLE else View.GONE
            holder.duration.text = duration(item.durationSeconds)
            holder.duration.visibility = if (item.durationSeconds > 0) View.VISIBLE else View.GONE

            // Keep the source image crop/ratio, but never show another recycled card's cover.
            val targetWidth = holder.cover.width.takeIf { it > 0 } ?: dp(180)
            imageLoader.load(item.cover, holder.cover, targetWidth)
            holder.itemView.setOnClickListener { onClick(item) }
        }

        private fun statIcon(resource: Int, tint: Int) = ImageView(context).apply {
            setImageResource(resource)
            imageTintList = android.content.res.ColorStateList.valueOf(tint)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        private fun statText(tint: Int) = TextView(context).apply {
            textSize = 10.5f
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(tint)
        }

        private fun compact(value: Long): String = when {
            value >= 100_000_000 -> String.format(Locale.US, "%.1f亿", value / 100_000_000.0)
            value >= 10_000 -> String.format(Locale.US, "%.1f万", value / 10_000.0)
            value > 0 -> value.toString()
            else -> "0"
        }

        private fun duration(seconds: Int): String {
            if (seconds <= 0) return ""
            return if (seconds >= 3600) {
                "%d:%02d:%02d".format(seconds / 3600, (seconds % 3600) / 60, seconds % 60)
            } else {
                "%d:%02d".format(seconds / 60, seconds % 60)
            }
        }

        private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()

        private fun resolveColor(attribute: Int, fallback: Int): Int {
            val attrs = context.obtainStyledAttributes(intArrayOf(attribute))
            return try {
                attrs.getColorStateList(0)?.defaultColor ?: attrs.getColor(0, fallback)
            } finally {
                attrs.recycle()
            }
        }

        private fun isNight(): Boolean = (context.resources.configuration.uiMode and 0x30) == 0x20

        private fun selectableBackground(): android.graphics.drawable.Drawable? {
            val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
            return try {
                attrs.getDrawable(0)
            } finally {
                attrs.recycle()
            }
        }
    }

    private class FeedHolder(
        item: View,
        val cover: ImageView,
        val duration: TextView,
        val title: TextView,
        val viewCount: TextView,
        val danmakuCount: TextView,
        val reason: TextView,
        val owner: TextView,
        val followed: TextView,
    ) : RecyclerView.ViewHolder(item)
}
