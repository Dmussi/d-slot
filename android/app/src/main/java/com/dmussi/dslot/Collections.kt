package com.dmussi.dslot

import android.app.Activity
import java.io.File

/**
 * Collections' file and windows (CollectionsData). Main menu > Collections
 * picks the one the shelf's Collection rack shows, and makes, renames and
 * deletes them; a game's LAUNCH WITH window puts it in or takes it out.
 * The shelf hears of each change (MainActivity.nativeCollectionsChanged).
 */
internal object Collections {
    private val lock = Any()

    fun load(dir: File): CollectionsData = synchronized(lock) {
        val file = File(dir, CollectionsData.FILE)
        if (file.isFile) CollectionsData.decode(file.readText()) else CollectionsData()
    }

    private fun save(dir: File, data: CollectionsData) = synchronized(lock) {
        val file = File(dir, CollectionsData.FILE)
        val temp = File(dir, CollectionsData.FILE + ".tmp")
        temp.writeText(data.encode())
        if (!temp.renameTo(file)) { file.writeText(data.encode()); temp.delete() }
    }

    private fun change(activity: Activity, show: Boolean, edit: (CollectionsData) -> CollectionsData): CollectionsData {
        val next = edit(load(activity.filesDir))
        save(activity.filesDir, next)
        (activity as? MainActivity)?.collectionsChanged(show)
        return next
    }

    /** Main menu > Collections. */
    fun manage(activity: Activity, onClose: () -> Unit) {
        val data = load(activity.filesDir)
        var replaced = false
        val dialog = DSlotModalDialog(activity, "COLLECTIONS",
            if (data.lists.isEmpty()) "Your own groups of games, a game in as many as you like. " +
                "Make one here, then add games from a game's LAUNCH WITH window (its COLLECTIONS button)."
            else "The one picked shows on the shelf's Collection rack. Add games from a game's " +
                "LAUNCH WITH window (its COLLECTIONS button).",
            onDismiss = { if (!replaced) onClose() })
        for (entry in data.lists) {
            val mark = if (entry.name == data.shown) "  (on the shelf)" else ""
            dialog.addRow("${entry.name}  ·  ${entry.games.size} games$mark") {
                replaced = true
                dialog.dismiss()
                one(activity, entry.name, onClose)
            }
        }
        dialog.addRow("New collection…") {
            replaced = true
            dialog.dismiss()
            name(activity, "NEW COLLECTION", "") { typed ->
                if (typed != null) change(activity, false) { it.create(typed) }
                manage(activity, onClose)
            }
        }
        dialog.show()
    }

    /** One collection: show it, rename it, delete it. */
    private fun one(activity: Activity, name: String, onClose: () -> Unit) {
        val entry = load(activity.filesDir).of(name) ?: return manage(activity, onClose)
        var replaced = false
        val dialog = DSlotModalDialog(activity, entry.name.uppercase(),
            "${entry.games.size} games.", onDismiss = { if (!replaced) manage(activity, onClose) })
        dialog.addButton("SHOW ON THE SHELF") {
            replaced = true
            change(activity, true) { it.show(entry.name) }
            dialog.dismiss()
            onClose()
        }
        dialog.addButton("RENAME") {
            replaced = true
            dialog.dismiss()
            name(activity, "RENAME", entry.name) { typed ->
                if (typed != null) change(activity, false) { it.rename(entry.name, typed) }
                manage(activity, onClose)
            }
        }
        dialog.addButton("DELETE") {
            replaced = true
            dialog.dismiss()
            var sure = false
            val confirm = DSlotModalDialog(activity, "DELETE ${entry.name.uppercase()}?",
                "The collection goes; its games stay in your library.",
                onDismiss = { if (!sure) one(activity, entry.name, onClose) else manage(activity, onClose) })
            confirm.addButton("DELETE") {
                sure = true
                change(activity, false) { it.delete(entry.name) }
                confirm.dismiss()
            }
            confirm.addButton("KEEP") { confirm.dismiss() }
            confirm.show()
        }
        dialog.show()
    }

    /** A name typed in; null when left without one. */
    private fun name(activity: Activity, title: String, now: String, done: (String?) -> Unit) {
        var typed: String? = null
        val dialog = DSlotModalDialog(activity, title, "Up to ${CollectionsData.MAX_NAME} letters.",
            onDismiss = { done(typed) })
        val field = dialog.addInput("NAME", "RPGs, Couch co-op, Finished…")
        field.setText(now)
        dialog.addButton("SAVE") {
            val clean = CollectionsData.clean(field.text?.toString().orEmpty())
            val taken = load(activity.filesDir).of(clean)
            if (clean.isEmpty()) { dialog.setError("Type a name."); return@addButton }
            if (taken != null && !taken.name.equals(now, ignoreCase = true)) {
                dialog.setError("There's a collection called ${taken.name} already."); return@addButton
            }
            typed = clean
            dialog.dismiss()
        }
        dialog.show()
    }

    /** A game's LAUNCH WITH > COLLECTIONS: in or out of each. */
    fun forGame(activity: Activity, title: String, game: String, onClose: () -> Unit) {
        val data = load(activity.filesDir)
        var replaced = false
        val dialog = DSlotModalDialog(activity, "COLLECTIONS", "$title\nPick a collection to put it in or take it out.",
            onDismiss = { if (!replaced) onClose() })
        for (entry in data.lists) {
            lateinit var row: android.widget.TextView
            fun label(inside: Boolean) = (if (inside) "[x]  " else "[  ]  ") + entry.name
            row = dialog.addRow(label(game in entry.games)) {
                val next = change(activity, false) { it.toggle(entry.name, game) }
                row.text = label(next.holds(entry.name, game))
            }
        }
        dialog.addRow("New collection with it…") {
            replaced = true
            dialog.dismiss()
            name(activity, "NEW COLLECTION", "") { typed ->
                if (typed != null) change(activity, false) { it.create(typed).toggle(CollectionsData.clean(typed), game) }
                forGame(activity, title, game, onClose)
            }
        }
        dialog.show()
    }
}
