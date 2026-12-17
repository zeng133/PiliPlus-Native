package com.zeng133.piliplus.nativeapp

import android.content.Context

/** Small persistent settings for the home tab strip. */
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

    companion object {
        private const val PREFS_NAME = "native_home_settings"
        private const val KEY_DEFAULT_HOME_TAB = "default_home_tab"
        private const val KEY_SHOW_HOT_TAB = "show_hot_tab"
    }
}
