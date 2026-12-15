package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.zeng133.piliplus.nativeapp.account.AccountSessionStore
import com.zeng133.piliplus.nativeapp.data.FavoriteRepository
import com.zeng133.piliplus.nativeapp.model.FavoriteVideo
import com.zeng133.piliplus.nativeapp.model.FavoriteVideoPage
import com.zeng133.piliplus.nativeapp.nativeui.NativeImageLoader
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import java.util.concurrent.Executors

class FavoriteFolderActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var http: BiliHttpClient
    private lateinit var repository: FavoriteRepository
    private lateinit var accountId: String
    private lateinit var title: String
    private var mediaId = 0L
    private var nextPage = 1
    private var hasMore = true
    private var loading = false
    private val items = ArrayList<FavoriteVideo>()
    private lateinit var refresh: SwipeRefreshLayout
    private lateinit var recycler: RecyclerView
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var adapter: VideoAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mediaId = intent.getLongExtra(EXTRA_MEDIA_ID, 0L)
        title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "收藏夹" }
        accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID).orEmpty()
        if (mediaId <= 0L || accountId.isBlank()) {
            finish()
            return
        }

        http = BiliHttpClient(AccountSessionStore(this))
        repository = FavoriteRepository(http)
        buildContent()
        load(refresh = true)
    }

    private fun buildContent() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(resolveColor(android.R.attr.colorBackground, Color.WHITE))
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
            setBackgroundColor(resolveColor(android.R.attr.colorBackground, Color.WHITE))
        }
        val back = TextView(this).apply {
            text = "‹"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(resolveColor(android.R.attr.textColorPrimary, Color.BLACK))
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(52))
            setOnClickListener { finish() }
        }
        val heading = TextView(this).apply {
            text = title
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(resolveColor(android.R.attr.textColorPrimary, Color.BLACK))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
        }
        toolbar.addView(back)
        toolbar.addView(heading)
        root.addView(toolbar)

        val body = FrameLayout(this)
        refresh = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(0xff2196f3.toInt())
            setOnRefreshListener { load(refresh = true) }
        }
        recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@FavoriteFolderActivity)
            setHasFixedSize(false)
            itemAnimator = null
        }
        adapter = VideoAdapter()
        recycler.adapter = adapter
        refresh.addView(recycler, SwipeRefreshLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        body.addView(refresh, FrameLayout.LayoutParams(-1, -1))

        val statusPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        progress = ProgressBar(this).apply {
            visibility = View.GONE
        }
        status = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 14f
            setTextColor(resolveColor(android.R.attr.textColorSecondary, Color.GRAY))
        }
        statusPanel.addView(progress, LinearLayout.LayoutParams(dp(32), dp(32)).apply {
            bottomMargin = dp(12)
        })
        statusPanel.addView(status)
        statusPanel.visibility = View.GONE
        body.addView(statusPanel, FrameLayout.LayoutParams(-1, -1))
        status.tag = statusPanel
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || loading || !hasMore || adapter.itemCount == 0) return
                val manager = rv.layoutManager as LinearLayoutManager
                if (manager.findLastVisibleItemPosition() >= adapter.itemCount - 4) load(refresh = false)
            }
        })
    }

    private fun load(refresh: Boolean) {
        if (loading) {
            if (refresh) this.refresh.isRefreshing = false
            return
        }
        if (!hasMore && !refresh) return
        loading = true
        val requestedPage = if (refresh) 1 else nextPage
        this.refresh.isRefreshing = refresh
        if (items.isEmpty()) showStatus("正在加载收藏内容…", true)
        io.execute {
            val result = runCatching {
                repository.loadFolderVideos(accountId, mediaId, requestedPage, PAGE_SIZE)
            }
            main.post {
                if (isFinishing || isDestroyed) return@post
                loading = false
                this.refresh.isRefreshing = false
                result.onSuccess { page ->
                    if (refresh) {
                        items.clear()
                        nextPage = 1
                    }
                    items.addAll(page.videos)
                    hasMore = page.hasMore
                    nextPage = requestedPage + 1
                    adapter.submit(page.videos, append = !refresh)
                    val panel = status.tag as? View
                    panel?.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                    status.text = if (items.isEmpty()) "这个收藏夹暂无内容" else ""
                    progress.visibility = View.GONE
                }.onFailure { error ->
                    if (items.isEmpty()) showStatus("收藏内容加载失败：${error.message ?: "网络异常"}", false)
                    else Toast.makeText(this, "加载失败，请下拉重试", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showStatus(message: String, loading: Boolean) {
        status.text = message
        progress.visibility = if (loading) View.VISIBLE else View.GONE
        (status.tag as? View)?.visibility = View.VISIBLE
    }

    private fun openVideo(item: FavoriteVideo) {
        if (item.bvid.isBlank() || item.cid <= 0L) {
            Toast.makeText(this, "该收藏内容暂不支持视频播放", Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(Intent(this, VideoDetailActivity::class.java).apply {
            putExtra("bvid", item.bvid)
            putExtra("aid", item.id)
            putExtra("cid", item.cid)
            putExtra("cover", item.cover)
        })
    }

    private inner class VideoAdapter : RecyclerView.Adapter<VideoHolder>() {
        private val images = NativeImageLoader.get(this@FavoriteFolderActivity)
        private val data = ArrayList<FavoriteVideo>()

        fun submit(next: List<FavoriteVideo>, append: Boolean) {
            if (append) {
                val start = data.size
                data.addAll(next)
                if (next.isNotEmpty()) notifyItemRangeInserted(start, next.size)
            } else {
                data.clear()
                data.addAll(next)
                notifyDataSetChanged()
            }
        }

        override fun getItemCount() = data.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoHolder {
            val row = LinearLayout(this@FavoriteFolderActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                isClickable = true
                isFocusable = true
            }
            val cover = ImageView(this@FavoriteFolderActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xffe6e6e6.toInt())
                layoutParams = LinearLayout.LayoutParams(dp(132), dp(82))
            }
            val text = LinearLayout(this@FavoriteFolderActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, 0, 0)
            }
            val name = TextView(this@FavoriteFolderActivity).apply {
                textSize = 14f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(resolveColor(android.R.attr.textColorPrimary, Color.BLACK))
            }
            val meta = TextView(this@FavoriteFolderActivity).apply {
                textSize = 12f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(resolveColor(android.R.attr.textColorSecondary, Color.GRAY))
                setPadding(0, dp(5), 0, 0)
            }
            text.addView(name)
            text.addView(meta)
            row.addView(cover)
            row.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            return VideoHolder(row, cover, name, meta)
        }

        override fun onBindViewHolder(holder: VideoHolder, position: Int) {
            val item = data[position]
            holder.title.text = item.title
            holder.meta.text = listOf(
                item.ownerName,
                if (item.playCount > 0) "${compact(item.playCount)} 播放" else "",
                if (item.durationSeconds > 0) duration(item.durationSeconds) else "",
            ).filter(String::isNotBlank).joinToString(" · ")
            images.load(item.cover, holder.cover, holder.cover.width.takeIf { it > 0 } ?: dp(132))
            holder.itemView.setOnClickListener { openVideo(item) }
        }
    }

    private class VideoHolder(
        itemView: View,
        val cover: ImageView,
        val title: TextView,
        val meta: TextView,
    ) : RecyclerView.ViewHolder(itemView)

    private fun compact(value: Long): String = when {
        value >= 100_000_000 -> "${value / 100_000_000}亿"
        value >= 10_000 -> "${value / 10_000}万"
        else -> value.toString()
    }

    private fun duration(seconds: Int): String = "%d:%02d".format(seconds / 60, seconds % 60)

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun resolveColor(attribute: Int, fallback: Int): Int {
        val typed = android.util.TypedValue()
        return if (theme.resolveAttribute(attribute, typed, true)) typed.data else fallback
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        io.shutdown()
        if (::http.isInitialized) {
            val client = http
            Thread({
                try {
                    if (!io.awaitTermination(3, java.util.concurrent.TimeUnit.SECONDS)) {
                        io.shutdownNow()
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    io.shutdownNow()
                } finally {
                    client.close()
                }
            }, "FavoriteFolder-cleanup").apply { isDaemon = true; start() }
        } else {
            io.shutdownNow()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_MEDIA_ID = "favorite_media_id"
        const val EXTRA_ACCOUNT_ID = "favorite_account_id"
        const val EXTRA_TITLE = "favorite_title"
        private const val PAGE_SIZE = 20
    }
}
