package com.ayash.islamickeyboard

import android.content.Context
import android.content.SharedPreferences

/** What the setup screen saves and the keyboard reads. */
object Prefs {
    const val FILE = "islamic_keyboard"

    const val KEY_STYLE = "key_style"
    const val STYLE_ROUNDED = "rounded" // Samsung-like
    const val STYLE_FLAT = "flat" // iPhone-like

    const val BACKGROUND_PRESET = "background_preset"
    const val BACKGROUND_IS_IMAGE = "background_is_image"
    const val BACKGROUND_IMAGE_FILE = "keyboard_background.jpg"

    const val ATTACH_SOURCE = "attach_source"

    /** Start and end colour of each background; equal colours give a flat fill. */
    val BACKGROUNDS: List<Triple<Int, Int, Int>> = listOf(
        Triple(R.string.bg_dark, 0xFF17181B.toInt(), 0xFF17181B.toInt()),
        Triple(R.string.bg_night, 0xFF0F2027.toInt(), 0xFF2C5364.toInt()),
        Triple(R.string.bg_green, 0xFF0B3D2E.toInt(), 0xFF14654C.toInt()),
        Triple(R.string.bg_maroon, 0xFF3A0D1A.toInt(), 0xFF6B1B2E.toInt()),
        Triple(R.string.bg_violet, 0xFF1F1147.toInt(), 0xFF3B2A7A.toInt()),
        Triple(R.string.bg_black, 0xFF000000.toInt(), 0xFF000000.toInt()),
    )

    fun of(context: Context): SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
