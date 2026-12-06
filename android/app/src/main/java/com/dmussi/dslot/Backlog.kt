package com.dmussi.dslot

import org.json.JSONObject
import java.io.File

/**
 * Where each game stands for its player (D-Slot's profile, Dmussi
 * 2026-12-06): in the backlog, being played, beaten, completed or dropped.
 * Chosen in LAUNCH WITH (START on a game), counted on the systems page's
 * PROFILE tab (crates/dslot-android/src/profile.rs reads the same file,
 * and writes it when a status is changed from the tab's lists).
 * Keyed by the game's portable name (GameKeys.name), as PlayStats, so it
 * follows the game through rescans. Pure, no Android: the JVM tests cover it.
 */
internal object Backlog {
    const val FILE = "backlog.json"

    /** Each status as the file keeps it, and its name; the first is none. */
    val STATUSES: List<Pair<String, String>> = listOf(
        "" to "Not tracked", "backlog" to "Backlog", "playing" to "Playing",
        "beaten" to "Beaten", "completed" to "Completed", "dropped" to "Dropped")

    private val lock = Any()
    private var loadedFrom: File? = null
    /** The file's date and size when it was read or written here: the
     *  profile page writes it too, and then it is read again. */
    private var loadedStamp = 0L
    private val all = HashMap<String, String>()

    private fun stamp(file: File): Long = file.lastModified() * 31 + file.length()

    /** A status's place in STATUSES; none's for one the list doesn't have. */
    fun index(status: String?): Int = STATUSES.indexOfFirst { it.first == status }.coerceAtLeast(0)

    fun decode(text: String): Map<String, String> {
        val out = HashMap<String, String>()
        val json = try { JSONObject(text) } catch (_: Exception) { return out }
        for (key in json.keys()) {
            val status = json.optString(key)
            if (STATUSES.any { it.first == status && status.isNotEmpty() }) out[key] = status
        }
        return out
    }

    fun encode(statuses: Map<String, String>): String {
        val json = JSONObject()
        for ((key, status) in statuses.toSortedMap()) json.put(key, status)
        return json.toString()
    }

    /** The games with `status` set to it for `key`; none takes the game out. */
    fun changed(statuses: Map<String, String>, key: String, status: String): Map<String, String> =
        if (status.isEmpty() || STATUSES.none { it.first == status }) statuses - key else statuses + (key to status)

    private fun ensure(dir: File) {
        val file = File(dir, FILE)
        val now = stamp(file)
        if (loadedFrom == file && loadedStamp == now) return
        all.clear()
        try { if (file.isFile) all.putAll(decode(file.readText(Charsets.UTF_8))) } catch (_: Exception) { }
        loadedFrom = file
        loadedStamp = now
    }

    fun get(dir: File, key: String): String? = synchronized(lock) {
        ensure(dir)
        all[key]
    }

    /** Sets one game's status and writes the file (atomically). */
    fun set(dir: File, key: String, status: String) {
        synchronized(lock) {
            ensure(dir)
            val next = changed(all, key, status)
            all.clear()
            all.putAll(next)
            try {
                dir.mkdirs()
                val file = File(dir, FILE)
                val temp = File(dir, "$FILE.tmp")
                temp.writeText(encode(all), Charsets.UTF_8)
                if (!temp.renameTo(file)) temp.delete()
                loadedStamp = stamp(file)
            } catch (_: Exception) { }
        }
    }
}
