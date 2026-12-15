package com.zeng133.piliplus.nativeapp.nativeui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.zeng133.piliplus.nativeapp.model.FavoriteFolder

class FavoriteFoldersView(
    context: Context,
    private val onRefresh: () -> Unit,
    private val onLoadMore: () -> Unit,
    private val onFolderClick: (FavoriteFolder) -> Unit,
    private val onLoginClick: () -> Unit,
) : FrameLayout(context) {
    private val refresh = SwipeRefreshLayout(context)
    private val recycler = RecyclerView(context)
    private val statusPanel = LinearLayout(context)
    private val statusText = TextView(context)
    private val statusProgress = ProgressBar(context)
    private val loginButton = Button(context)
    private val adapter = FolderAdapter(context, onFolderClick)
    private var requestingMore = false

    init {
        setBackgroundColor(resolveColor(android.R.attr.colorBackground, Color.WHITE))
        recycler.layoutManager = LinearLayoutManager(context)
        recycler.adapter = adapter
        recycler.itemAnimator = null
        recycler.setHasFixedSize(false)
        recycler.setItemViewCacheSize(8)
        recycler.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS

        refresh.setColorSchemeColors(Color.rgb(33, 150, 243))
        refresh.setOnRefreshListener(onRefresh)
        refresh.addView(recycler, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(refresh, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        statusPanel.orientation = LinearLayout.VERTICAL
        statusPanel.gravity = Gravity.CENTER
        statusPanel.setPadding(dp(24), dp(24), dp(24), dp(24))
        statusText.gravity = Gravity.CENTER
        statusText.textSize = 14f
        statusText.setTextColor(resolveColor(android.R.attr.textColorSecondary, Color.GRAY))
        statusPanel.addView(statusProgress, LinearLayout.LayoutParams(dp(32), dp(32)).apply {
            bottomMargin = dp(12)
        })
        statusPanel.addView(statusText)
        loginButton.text = "登录 / 添加账号"
        loginButton.visibility = View.GONE
        loginButton.setOnClickListener { onLoginClick() }
        statusPanel.addView(loginButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)
        ).apply { topMargin = dp(12) })
        statusPanel.visibility = View.GONE
        addView(statusPanel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || requestingMore || adapter.itemCount == 0) return
                val manager = rv.layoutManager as LinearLayoutManager
                if (manager.findLastVisibleItemPosition() >= adapter.itemCount - 4) {
                    requestingMore = true
                    onLoadMore()
                }
            }
        })
    }

    fun submit(items: List<FavoriteFolder>, append: Boolean) {
        adapter.submit(items, append)
        requestingMore = false
        refresh.isRefreshing = false
        val empty = adapter.itemCount == 0
        statusPanel.visibility = if (empty) View.VISIBLE else View.GONE
        if (empty) showStatus("这个账号还没有收藏夹", loading = false)
    }

    fun setLoading(value: Boolean) {
        requestingMore = value
        if (value && adapter.itemCount == 0) {
            statusPanel.visibility = View.VISIBLE
            showStatus("正在加载收藏夹…", loading = true)
        }
        if (!value) statusProgress.visibility = View.GONE
    }

    fun setRefreshing(value: Boolean) {
        refresh.isRefreshing = value
    }

    fun showError(message: String, hasContent: Boolean) {
        requestingMore = false
        refresh.isRefreshing = false
        if (!hasContent) {
            statusPanel.visibility = View.VISIBLE
            showStatus(message, loading = false)
        }
    }

    fun showLoginRequired() {
        refresh.isRefreshing = false
        requestingMore = false
        statusPanel.visibility = View.VISIBLE
        showStatus("登录后即可查看自己的视频收藏夹", loading = false)
        loginButton.visibility = View.VISIBLE
    }

    fun reset() {
        adapter.submit(emptyList(), append = false)
        statusPanel.visibility = View.GONE
        refresh.isRefreshing = false
        requestingMore = false
    }

    private fun showStatus(message: String, loading: Boolean) {
        statusText.text = message
        statusProgress.visibility = if (loading) View.VISIBLE else View.GONE
        loginButton.visibility = View.GONE
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun resolveColor(attribute: Int, fallback: Int): Int {
        val value = TypedValue()
        return if (context.theme.resolveAttribute(attribute, value, true)) value.data else fallback
    }

    private class FolderAdapter(
        private val context: Context,
        private val onClick: (FavoriteFolder) -> Unit,
    ) : RecyclerView.Adapter<FolderHolder>() {
        private val items = ArrayList<FavoriteFolder>()
        private val images = NativeImageLoader.get(context)

        fun submit(next: List<FavoriteFolder>, append: Boolean) {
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

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FolderHolder {
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                isClickable = true
                isFocusable = true
                val attr = TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, attr, true)) {
                    foreground = context.getDrawable(attr.resourceId)
                }
            }
            val cover = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    setColor(0xffe6e6e6.toInt())
                    cornerRadius = dp(5).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(dp(132), dp(82))
            }
            val textColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, 0, 0)
            }
            val title = TextView(context).apply {
                textSize = 15f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(resolveColor(android.R.attr.textColorPrimary, Color.DKGRAY))
                typeface = Typeface.DEFAULT_BOLD
            }
            val intro = TextView(context).apply {
                textSize = 12f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(resolveColor(android.R.attr.textColorSecondary, Color.GRAY))
                setPadding(0, dp(4), 0, 0)
            }
            val count = TextView(context).apply {
                textSize = 12f
                setTextColor(resolveColor(android.R.attr.textColorSecondary, Color.GRAY))
                setPadding(0, dp(5), 0, 0)
            }
            textColumn.addView(title)
            textColumn.addView(intro)
            textColumn.addView(count)
            root.addView(cover)
            root.addView(textColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            return FolderHolder(root, cover, title, intro, count)
        }

        override fun onBindViewHolder(holder: FolderHolder, position: Int) {
            val item = items[position]
            holder.title.text = item.title
            holder.intro.text = item.intro.ifBlank { if ((item.attr and 1) == 0) "公开收藏夹" else "私人收藏夹" }
            holder.count.text = "${item.mediaCount} 个内容"
            images.load(item.cover, holder.cover, holder.cover.width.takeIf { it > 0 } ?: dp(132))
            holder.itemView.setOnClickListener { onClick(item) }
        }

        private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
        private fun resolveColor(attribute: Int, fallback: Int): Int {
            val value = TypedValue()
            return if (context.theme.resolveAttribute(attribute, value, true)) value.data else fallback
        }
    }

    private class FolderHolder(
        itemView: View,
        val cover: ImageView,
        val title: TextView,
        val intro: TextView,
        val count: TextView,
    ) : RecyclerView.ViewHolder(itemView)
}
