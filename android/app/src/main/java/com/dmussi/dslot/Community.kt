package com.dmussi.dslot

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The systems page's COMMUNITY tab's picks (D-Slot, Dmussi 2026-12-09):
 * this month's GotX games from the Retro Handhelds Discord's game club.
 * tools/gotx/fetch.py reads them off retrohandhelds.gg each day on GitHub
 * and keeps them on this repository's `community` branch; this downloads
 * that file into D-Slot's folder (crates/dslot-android/src/community.rs
 * reads it) and opens the month's post or the Discord's invite.
 */
internal object Community {
    const val FILE = "gotx.json"
    const val URL_GOTX = "https://raw.githubusercontent.com/Dmussi/d-slot/community/gotx.json"
    /** What GotX is, when the file has no post of its own yet. */
    const val ABOUT = "https://retrohandhelds.gg/gotx-what-is-it/"
    const val DISCORD = "https://discord.gg/retrohandhelds"
    /** A copy younger than this is not asked for again. */
    const val FRESH_MS = 3L * 60 * 60 * 1000

    @Volatile private var asking = false

    /** A downloaded file worth keeping: GotX's shape, with picks. */
    fun valid(text: String): Boolean = try {
        val json = JSONObject(text)
        (json.optJSONArray("picks")?.length() ?: 0) > 0
    } catch (_: Exception) {
        false
    }

    /** The post's and the Discord's addresses in the file, or the defaults;
     *  only web addresses, so the file can't open anything else. */
    fun links(text: String?): Pair<String, String> {
        val json = try { text?.let { JSONObject(it) } } catch (_: Exception) { null }
        fun web(value: String?, fallback: String) =
            value?.takeIf { it.startsWith("https://") } ?: fallback
        return web(json?.optString("article"), ABOUT) to web(json?.optString("discord"), DISCORD)
    }

    /** Downloads the picks in the background when D-Slot's copy is old. */
    fun refresh(context: Context, force: Boolean = false) {
        val file = File(context.filesDir, FILE)
        val age = System.currentTimeMillis() - file.lastModified()
        if (!force && file.isFile && age in 0 until FRESH_MS) return
        if (asking) return
        asking = true
        Thread({
            try {
                val connection = URL(URL_GOTX).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 12_000
                    connection.readTimeout = 15_000
                    connection.setRequestProperty("User-Agent", "D-Slot")
                    if (connection.responseCode == 200) {
                        val text = connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                        if (valid(text)) {
                            val temp = File(context.filesDir, "$FILE.tmp")
                            temp.writeText(text, Charsets.UTF_8)
                            if (!temp.renameTo(file)) temp.delete()
                        }
                    }
                } finally {
                    connection.disconnect()
                }
            } catch (_: Exception) {
                // Offline: the copy kept, if any, stays; the tab says so without one.
            } finally {
                asking = false
            }
        }, "slot-gotx").start()
    }

    /** Opens the month's post (`discord` false) or the Discord's invite. */
    fun open(activity: Activity, discord: Boolean) {
        val text = try { File(activity.filesDir, FILE).takeIf { it.isFile }?.readText(Charsets.UTF_8) } catch (_: Exception) { null }
        val (post, invite) = links(text)
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(if (discord) invite else post))) }
    }
}
