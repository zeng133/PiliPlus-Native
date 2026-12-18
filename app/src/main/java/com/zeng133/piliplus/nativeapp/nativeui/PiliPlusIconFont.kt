package com.zeng133.piliplus.nativeapp.nativeui

import android.content.Context
import android.graphics.Typeface

/** Original PiliPlus custom glyphs plus Font Awesome Solid icons used by PiliPlus UI. */
internal object PiliPlusIconFont {
    @Volatile private var customTypeface: Typeface? = null
    @Volatile private var awesomeTypeface: Typeface? = null
    @Volatile private var regularTypeface: Typeface? = null

    fun custom(context: Context): Typeface =
        customTypeface ?: synchronized(this) {
            customTypeface ?: Typeface.createFromAsset(
                context.applicationContext.assets,
                "fonts/custom_icon.ttf",
            ).also { customTypeface = it }
        }

    fun awesome(context: Context): Typeface =
        awesomeTypeface ?: synchronized(this) {
            awesomeTypeface ?: Typeface.createFromAsset(
                context.applicationContext.assets,
                "fonts/fa-solid-900.ttf",
            ).also { awesomeTypeface = it }
        }

    fun regular(context: Context): Typeface =
        regularTypeface ?: synchronized(this) {
            regularTypeface ?: Typeface.createFromAsset(
                context.applicationContext.assets,
                "fonts/fa-regular-400.ttf",
            ).also { regularTypeface = it }
        }

    fun glyph(codePoint: Int): String = String(Character.toChars(codePoint))

    const val DOWNLOAD = 0xe804
    const val FOLDER_DOWNLOAD_OUTLINE = 0xe806
    const val HISTORY = 0xe807
    const val MOTION_PHOTOS_ON = 0xe80a
    const val MOTION_PHOTOS_ON_OUTLINED = 0xe80b
    const val STAR_FAVORITE_LINE = 0xe81a
    const val STAR_FAVORITE_SOLID = 0xe81b
    const val SUBSCRIPTIONS_OUTLINED = 0xe81c
    const val WATCH_LATER_OUTLINED = 0xe820
}
