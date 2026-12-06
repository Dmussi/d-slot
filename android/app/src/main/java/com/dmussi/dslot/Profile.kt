package com.dmussi.dslot

import android.app.Activity
import org.json.JSONObject
import java.io.File

/**
 * The player's own card on the systems page's PROFILE tab (D-Slot, Dmussi
 * 2026-12-06): their name and favourite system, in profile.json beside
 * play-stats.json (crates/dslot-android/src/profile.rs reads it). The
 * window is the page's EDIT PROFILE (MainActivity's UI action 150).
 */
internal object Profile {
    const val FILE = "profile.json"
    const val NAME_MAX = 20

    data class Card(val name: String = "", val favourite: String = "")

    fun decode(text: String): Card {
        val json = try { JSONObject(text) } catch (_: Exception) { return Card() }
        return Card(clean(json.optString("name")), json.optString("favourite"))
    }

    fun encode(card: Card): String =
        JSONObject().put("name", clean(card.name)).put("favourite", card.favourite).toString()

    /** A name as the card shows it: one line, not too long. */
    fun clean(name: String): String =
        name.replace(Regex("\\s+"), " ").trim().take(NAME_MAX).trim()

    fun read(dir: File): Card = try {
        File(dir, FILE).takeIf { it.isFile }?.let { decode(it.readText(Charsets.UTF_8)) } ?: Card()
    } catch (_: Exception) { Card() }

    fun write(dir: File, card: Card) {
        try {
            dir.mkdirs()
            val temp = File(dir, "$FILE.tmp")
            temp.writeText(encode(card), Charsets.UTF_8)
            if (!temp.renameTo(File(dir, FILE))) temp.delete()
        } catch (_: Exception) { }
    }

    /** EDIT PROFILE: the name, the favourite system, the RetroAchievements
     *  account. Whatever closes it keeps what was entered. */
    fun openWindow(activity: Activity, onClose: () -> Unit) {
        val dir = activity.filesDir
        val card = read(dir)
        val systems = RetroArchLaunch.SYSTEM_NAMES.filter { Systems.row(it.first) != null }
        val names = listOf("None") + systems.map { it.second }
        var favourite = card.favourite
        // The account's window takes this one's place, and its close.
        var replaced = false
        lateinit var nameField: android.widget.EditText
        val dialog = DSlotModalDialog(activity, "PROFILE",
            "Your card on the systems page. Kept on this handheld only.",
            onDismiss = {
                write(dir, Card(nameField.text.toString(), favourite))
                if (!replaced) onClose()
            })
        nameField = dialog.addInput("NAME", "your name")
        nameField.setText(card.name)
        dialog.addChoice("FAVOURITE SYSTEM", names,
            systems.indexOfFirst { it.first == card.favourite } + 1) { chosen ->
            favourite = systems.getOrNull(chosen - 1)?.first.orEmpty()
        }
        val account = RetroAchievements.login(activity)?.first
        dialog.addButton(if (account == null) "ADD RETROACHIEVEMENTS ACCOUNT" else "RETROACHIEVEMENTS: $account") {
            replaced = true
            dialog.dismiss()
            RetroAchievements.openWindow(activity, onClose)
        }
        dialog.addButton("DONE") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }
}
