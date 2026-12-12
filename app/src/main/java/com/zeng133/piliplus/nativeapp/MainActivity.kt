package com.zeng133.piliplus.nativeapp

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private data class Tab(val title: String, val subtitle: String)

    private val tabs = listOf(
        Tab("首页", "原生推荐页将在此实现"),
        Tab("动态", "动态功能尚未迁移"),
        Tab("收藏", "收藏功能尚未迁移"),
        Tab("我的", "账户与个人中心尚未迁移")
    )

    private lateinit var toolbarTitle: TextView
    private lateinit var pageTitle: TextView
    private lateinit var pageSubtitle: TextView
    private lateinit var bottomNavigation: LinearLayout
    private var selectedTab = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        toolbarTitle = findViewById(R.id.toolbar_title)
        pageTitle = findViewById(R.id.page_title)
        pageSubtitle = findViewById(R.id.page_subtitle)
        bottomNavigation = findViewById(R.id.bottom_navigation)

        selectedTab = savedInstanceState?.getInt("selected_tab") ?: 0
        renderTabs()
        selectTab(selectedTab)
    }

    private fun renderTabs() {
        bottomNavigation.removeAllViews()
        tabs.forEachIndexed { index, tab ->
            val item = TextView(this).apply {
                text = tab.title
                gravity = Gravity.CENTER
                textSize = 13f
                isFocusable = true
                isClickable = true
                setPadding(4, 0, 4, 0)
                layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f)
                setOnClickListener { selectTab(index) }
            }
            bottomNavigation.addView(item)
        }
    }

    private fun selectTab(index: Int) {
        selectedTab = index.coerceIn(tabs.indices)
        val tab = tabs[selectedTab]
        toolbarTitle.text = if (selectedTab == 0) "推荐" else tab.title
        pageTitle.text = if (selectedTab == 0) "PiliPlus Native" else tab.title
        pageSubtitle.text = tab.subtitle

        for (i in 0 until bottomNavigation.childCount) {
            val item = bottomNavigation.getChildAt(i) as TextView
            val selected = i == selectedTab
            item.setTextColor(
                getColorCompat(if (selected) R.color.primary else R.color.text_secondary)
            )
            item.isSelected = selected
        }
    }

    private fun getColorCompat(colorId: Int): Int {
        @Suppress("DEPRECATION")
        return resources.getColor(colorId)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("selected_tab", selectedTab)
        super.onSaveInstanceState(outState)
    }
}
