package com.dmussi.dslot

import android.app.Activity
import android.content.Context
import android.widget.TextView
import java.lang.ref.WeakReference

/**
 * Settings > Artwork (D-Slot): where the carts' labels and the second
 * screen's pictures and game info come from, as a frontend sets them up.
 *
 *   ES-DE FOLDER   an ES-DE install's own scrape (downloaded_media and
 *                  gamelists), read before any website (EsdeMedia)
 *   SCREENSCRAPER  the player's own screenscraper.fr account, for labels,
 *                  box art and game info (ScreenScraperAccount)
 *   SECOND SCREEN  the cart and its info on a dual-screen handheld's other
 *                  screen (SecondScreen), where the handheld has one
 *
 * These lived at the bottom of Library > Emulators before.
 */
internal object ArtworkSettings {
    /** The open window's two rows, to show a folder or an account chosen
     *  over it (the folder picker answers MainActivity, not this window). */
    private var esdeRow: WeakReference<TextView>? = null
    private var accountRow: WeakReference<TextView>? = null

    private fun esdeLabel(context: Context): String {
        val value = when {
            EsdeMedia.tree(context) == null -> "Choose folder"
            else -> EsdeMedia.folderName(context).ifBlank { "Storage root" }
        }
        return "ES-DE FOLDER   $value"
    }

    private fun accountLabel(context: Context): String =
        "SCREENSCRAPER   " + ScreenScraperAccount.user(context).ifBlank { "Sign in" }

    /** The rows again, after the ES-DE folder or the account changed. */
    fun refresh(context: Context) {
        esdeRow?.get()?.let { row ->
            esdeLabel(context).let { row.text = it; row.contentDescription = it }
        }
        accountRow?.get()?.let { row ->
            accountLabel(context).let { row.text = it; row.contentDescription = it }
        }
    }

    /** [onClose] when the window closes. */
    fun openWindow(activity: Activity, onClose: () -> Unit) {
        val dialog = DSlotModalDialog(activity, "ARTWORK",
            "Labels, box art and game info come from your ES-DE folder first, then from ScreenScraper. " +
                "The wallpaper rows style Interface > Wallpaper's Default.",
            onDismiss = {
                esdeRow = null
                accountRow = null
                onClose()
            })
        val esde = dialog.addRow(esdeLabel(activity)) { EsdeMedia.pick(activity) }
        // The account's own window, over this one.
        val account = dialog.addRow(accountLabel(activity)) {
            ScreenScraperAccount.openWindow(activity) { refresh(activity) }
        }
        esdeRow = WeakReference(esde)
        accountRow = WeakReference(account)
        if (SecondScreen.available(activity)) {
            dialog.addChoice("SECOND SCREEN", listOf("Off", "Cart & info"),
                if (SecondScreen.enabled(activity)) 1 else 0) {
                SecondScreen.setEnabled(activity, it == 1)
            }
        }
        // The Default wallpaper's style, drawn by the native side.
        (activity as? MainActivity)?.let { main ->
            dialog.addChoice("WALLPAPER", WallpaperStyle.DRAWINGS, WallpaperStyle.drawing(main)) {
                WallpaperStyle.set(main, "drawing", it)
            }
            dialog.addChoice("WALLPAPER COLOUR", WallpaperStyle.COLOURS, WallpaperStyle.colour(main)) {
                WallpaperStyle.set(main, "colour", it)
            }
            dialog.addChoice("WALLPAPER TONE", WallpaperStyle.TONES, WallpaperStyle.tone(main)) {
                WallpaperStyle.set(main, "tone", it)
            }
            dialog.addChoice("BAR COLOUR", WallpaperStyle.BARS, WallpaperStyle.bar(main)) {
                WallpaperStyle.set(main, "bar", it)
            }
        }
        dialog.addButton("DONE") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }
}
