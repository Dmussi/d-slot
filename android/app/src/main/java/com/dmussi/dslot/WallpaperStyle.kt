package com.dmussi.dslot

import android.content.Context

/**
 * The Default wallpaper's style (Settings > Artwork): one drawing on every
 * shelf, a colour for it, how dark it is, and whether the slot bar takes
 * that colour too. The native side draws it
 * (dslot_ui::MosaicStyle); the choice is kept here.
 */
internal object WallpaperStyle {
    private const val PREFS = "dslot_wallpaper_style"

    /** The drawings, in the native side's order (mosaic.rs MOSAIC_KEYS). */
    val DRAWINGS = listOf("Each system's own", "Game Boy Advance", "Game Boy", "Game Boy Color", "NES",
        "Super Nintendo", "Mega Drive", "Master System", "Game Gear", "Neo Geo Pocket", "WonderSwan",
        "Atari Lynx", "Pokemon mini", "PICO-8", "Neo Geo", "PC Engine", "Nintendo DS", "Nintendo 3DS",
        "PlayStation", "Nintendo 64", "PSP", "Dreamcast", "GameCube", "Nintendo Switch",
        "PlayStation 2", "Wii", "Recents", "Favorites", "GBA Video")

    /** The colours, in the native side's order (mosaic.rs ACCENTS). */
    val COLOURS = listOf("Each system's own", "Yellow", "Orange", "Red", "Pink", "Purple", "Blue", "Teal",
        "Green", "Grey")

    val TONES = listOf("Normal", "Medium", "Dark")

    /** The slot bar under a wallpaper colour: that colour's, or its theme's own. */
    val BARS = listOf("Wallpaper", "Theme")

    /** The Game Boy Color's drawing in its yellow, everywhere. */
    private const val DEFAULT_DRAWING = 3
    private const val DEFAULT_COLOUR = 1

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun drawing(context: Context) = prefs(context).getInt("drawing", DEFAULT_DRAWING).coerceIn(0, DRAWINGS.size - 1)
    fun colour(context: Context) = prefs(context).getInt("colour", DEFAULT_COLOUR).coerceIn(0, COLOURS.size - 1)
    fun tone(context: Context) = prefs(context).getInt("tone", 0).coerceIn(0, TONES.size - 1)
    fun bar(context: Context) = prefs(context).getInt("bar", 0).coerceIn(0, BARS.size - 1)

    /** Hands the style to the native side: before its first frame, and
     *  (with `remake`) after a change. */
    fun apply(activity: MainActivity, remake: Boolean) {
        activity.nativeSetWallpaperStyle(drawing(activity), colour(activity), tone(activity), bar(activity))
        if (remake) activity.nativeReloadVisualAssets()
    }

    fun set(activity: MainActivity, key: String, value: Int) {
        prefs(activity).edit().putInt(key, value).apply()
        apply(activity, remake = true)
    }
}
