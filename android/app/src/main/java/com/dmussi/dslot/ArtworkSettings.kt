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
            "Local files come first. Public sources work without an account. Downloaded art stays available offline.",
            onDismiss = {
                esdeRow = null
                accountRow = null
                onClose()
            })
        dialog.addRow("SCRAPE MISSING ARTWORK") { ArtworkOptions.scan(activity, dialog, false) }
        dialog.addRow("REVIEW UNMATCHED GAMES") { ArtworkOptions.scan(activity, dialog, true) }
        dialog.addRow("MANAGE DOWNLOADED MEDIA") { ArtworkOptions.manage(activity) }
        dialog.addSection("DOWNLOAD SETTINGS")
        ArtworkOptions.controls(activity, dialog)
        dialog.addSection("LOCAL MEDIA & ACCOUNT")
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
        // The wallpaper's drawing, colour and bar are Interface > Theme's now.
        dialog.setLegend("LEFT RIGHT" to "CHANGE", "A" to "SELECT", "B" to "BACK")
        dialog.addButton("DONE") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }
}
