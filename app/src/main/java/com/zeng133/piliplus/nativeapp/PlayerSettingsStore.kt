package com.zeng133.piliplus.nativeapp

import android.content.Context

/**
 * Persistent Android-side player preferences shared with the Flutter playback
 * surface through FlutterPlaybackView's MethodChannel.
 */
class PlayerSettingsStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    var defaultVideoQuality: Int
        get() = preferences.getInt(KEY_DEFAULT_VIDEO_QUALITY, DEFAULT_VIDEO_QUALITY)
        set(value) = preferences.edit()
            .putInt(KEY_DEFAULT_VIDEO_QUALITY, value.coerceIn(6, 127))
            .apply()

    var enableQuickDouble: Boolean
        get() = preferences.getBoolean(KEY_ENABLE_QUICK_DOUBLE, true)
        set(value) = preferences.edit().putBoolean(KEY_ENABLE_QUICK_DOUBLE, value).apply()

    var quickSeekSeconds: Int
        get() = preferences.getInt(KEY_QUICK_SEEK_SECONDS, 10).coerceIn(5, 15)
        set(value) = preferences.edit().putInt(KEY_QUICK_SEEK_SECONDS, value.coerceIn(5, 15)).apply()

    var enableSlideVolumeBrightness: Boolean
        get() = preferences.getBoolean(KEY_ENABLE_SLIDE_VOLUME_BRIGHTNESS, true)
        set(value) = preferences.edit().putBoolean(KEY_ENABLE_SLIDE_VOLUME_BRIGHTNESS, value).apply()

    var enableSlideFullscreen: Boolean
        get() = preferences.getBoolean(KEY_ENABLE_SLIDE_FULLSCREEN, true)
        set(value) = preferences.edit().putBoolean(KEY_ENABLE_SLIDE_FULLSCREEN, value).apply()

    var seekDurationSeconds: Int
        get() = preferences.getInt(KEY_SEEK_DURATION_SECONDS, 90).coerceIn(25, 100)
        set(value) = preferences.edit().putInt(KEY_SEEK_DURATION_SECONDS, value.coerceIn(25, 100)).apply()

    var reverseFullscreenGesture: Boolean
        get() = preferences.getBoolean(KEY_REVERSE_FULLSCREEN_GESTURE, false)
        set(value) = preferences.edit().putBoolean(KEY_REVERSE_FULLSCREEN_GESTURE, value).apply()

    var hardwareDecoding: Boolean
        get() = preferences.getBoolean(KEY_HARDWARE_DECODING, true)
        set(value) = preferences.edit().putBoolean(KEY_HARDWARE_DECODING, value).apply()

    var danmakuFontScalePercent: Int
        get() = preferences.getInt(KEY_DANMAKU_FONT_SCALE, 100).coerceIn(80, 140)
        set(value) = preferences.edit().putInt(KEY_DANMAKU_FONT_SCALE, value.coerceIn(80, 140)).apply()

    var danmakuOpacityPercent: Int
        get() = preferences.getInt(KEY_DANMAKU_OPACITY, 80).coerceIn(40, 100)
        set(value) = preferences.edit().putInt(KEY_DANMAKU_OPACITY, value.coerceIn(40, 100)).apply()

    var danmakuMaxLanes: Int
        get() = preferences.getInt(KEY_DANMAKU_MAX_LANES, 7).coerceIn(3, 10)
        set(value) = preferences.edit().putInt(KEY_DANMAKU_MAX_LANES, value.coerceIn(3, 10)).apply()

    var danmakuEnabled: Boolean
        get() = preferences.getBoolean(KEY_DANMAKU_ENABLED, true)
        set(value) = preferences.edit().putBoolean(KEY_DANMAKU_ENABLED, value).apply()

    fun asFlutterMap(): Map<String, Any> = mapOf(
        "defaultVideoQuality" to defaultVideoQuality,
        "enableQuickDouble" to enableQuickDouble,
        "quickSeekSeconds" to quickSeekSeconds,
        "enableSlideVolumeBrightness" to enableSlideVolumeBrightness,
        "enableSlideFullscreen" to enableSlideFullscreen,
        "seekDurationSeconds" to seekDurationSeconds,
        "reverseFullscreenGesture" to reverseFullscreenGesture,
        "hardwareDecoding" to hardwareDecoding,
        "danmakuFontScalePercent" to danmakuFontScalePercent,
        "danmakuOpacityPercent" to danmakuOpacityPercent,
        "danmakuMaxLanes" to danmakuMaxLanes,
        "danmakuEnabled" to danmakuEnabled,
    )

    companion object {
        const val DEFAULT_VIDEO_QUALITY = 16 // PiliPlus VideoQuality.fluent360
        private const val PREFS_NAME = "native_player_settings"
        private const val KEY_DEFAULT_VIDEO_QUALITY = "default_video_quality"
        private const val KEY_ENABLE_QUICK_DOUBLE = "enable_quick_double"
        private const val KEY_QUICK_SEEK_SECONDS = "quick_seek_seconds"
        private const val KEY_ENABLE_SLIDE_VOLUME_BRIGHTNESS = "enable_slide_volume_brightness"
        private const val KEY_ENABLE_SLIDE_FULLSCREEN = "enable_slide_fullscreen"
        private const val KEY_SEEK_DURATION_SECONDS = "seek_duration_seconds"
        private const val KEY_REVERSE_FULLSCREEN_GESTURE = "reverse_fullscreen_gesture"
        private const val KEY_HARDWARE_DECODING = "hardware_decoding"
        private const val KEY_DANMAKU_FONT_SCALE = "danmaku_font_scale_percent"
        private const val KEY_DANMAKU_OPACITY = "danmaku_opacity_percent"
        private const val KEY_DANMAKU_MAX_LANES = "danmaku_max_lanes"
        private const val KEY_DANMAKU_ENABLED = "danmaku_enabled"
    }
}
