package com.zeng133.piliplus.nativeapp

import android.content.Context

enum class RecommendationSource(val index: Int, val label: String) {
    APP(0, "App 端"),
    WEB(1, "Web 端"),
    DESKTOP(2, "桌面端 / PC");

    companion object {
        fun fromIndex(index: Int): RecommendationSource =
            values().firstOrNull { it.index == index } ?: WEB
    }
}

/** Persistent home-tab, recommendation-source and content-filter preferences. */
class HomeSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var defaultHomeTab: Int
        get() = prefs.getInt(KEY_DEFAULT_HOME_TAB, 0).coerceIn(0, 1)
        set(value) {
            prefs.edit().putInt(KEY_DEFAULT_HOME_TAB, value.coerceIn(0, 1)).apply()
        }

    var showHotTab: Boolean
        get() = prefs.getBoolean(KEY_SHOW_HOT_TAB, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_HOT_TAB, value).apply()
        }

    var recommendationSource: RecommendationSource
        get() = RecommendationSource.fromIndex(prefs.getInt(KEY_RECOMMENDATION_SOURCE, RecommendationSource.WEB.index))
        set(value) {
            prefs.edit().putInt(KEY_RECOMMENDATION_SOURCE, value.index).apply()
        }

    var minimumLikeRatioPercent: Int
        get() = prefs.getInt(KEY_MIN_LIKE_RATIO, 0).coerceIn(0, 4)
        set(value) { prefs.edit().putInt(KEY_MIN_LIKE_RATIO, value.coerceIn(0, 4)).apply() }

    var minimumPlayCount: Int
        get() = prefs.getInt(KEY_MIN_PLAY_COUNT, 0).coerceIn(0, 1_000_000)
        set(value) { prefs.edit().putInt(KEY_MIN_PLAY_COUNT, value.coerceIn(0, 1_000_000)).apply() }

    var minimumDurationSeconds: Int
        get() = prefs.getInt(KEY_MIN_DURATION_SECONDS, 0).coerceIn(0, 120)
        set(value) { prefs.edit().putInt(KEY_MIN_DURATION_SECONDS, value.coerceIn(0, 120)).apply() }

    var blockedTitleKeywords: String
        get() = prefs.getString(KEY_BLOCKED_TITLE_KEYWORDS, "").orEmpty()
        set(value) { prefs.edit().putString(KEY_BLOCKED_TITLE_KEYWORDS, value.take(2000)).apply() }

    fun filterSignature(): String = listOf(
        recommendationSource.index,
        minimumLikeRatioPercent,
        minimumPlayCount,
        minimumDurationSeconds,
        blockedTitleKeywords,
    ).joinToString("|")

    companion object {
        private const val PREFS_NAME = "native_home_settings"
        private const val KEY_DEFAULT_HOME_TAB = "default_home_tab"
        private const val KEY_SHOW_HOT_TAB = "show_hot_tab"
        private const val KEY_RECOMMENDATION_SOURCE = "recommendation_source"
        private const val KEY_MIN_LIKE_RATIO = "minimum_like_ratio_percent"
        private const val KEY_MIN_PLAY_COUNT = "minimum_play_count"
        private const val KEY_MIN_DURATION_SECONDS = "minimum_duration_seconds"
        private const val KEY_BLOCKED_TITLE_KEYWORDS = "blocked_title_keywords"
    }
}
