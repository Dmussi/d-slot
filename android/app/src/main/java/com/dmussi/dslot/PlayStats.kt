package com.dmussi.dslot

import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * What D-Slot knows about each game's play (games played in another
 * emulator): when it was last played, how many times it was started and
 * how long it was played in all, the time between the launch and D-Slot's
 * return. Keyed by the game's portable name (GameKeys.name, as favorites
 * and recents), so it follows the game through rescans. One small JSON
 * file in D-Slot's own files. Pure, no Android: the JVM tests cover it.
 */
internal object PlayStats {
    const val FILE = "play-stats.json"
    /** A session shorter than this didn't count as play (the emulator
     *  closed at once, or opened on the other screen). */
    const val MIN_SESSION_MS = 10_000L
    /** Longer than this, the handheld slept with the game open: not counted. */
    const val MAX_SESSION_MS = 12L * 60 * 60 * 1000

    data class Stats(val lastPlayed: Long = 0L, val launches: Int = 0, val playedMs: Long = 0L)

    private val lock = Any()
    private var loadedFrom: File? = null
    private val all = HashMap<String, Stats>()

    /** A launch: last played now, one more start. */
    fun launched(stats: Stats?, now: Long): Stats =
        (stats ?: Stats()).let { it.copy(lastPlayed = now, launches = it.launches + 1) }

    /** The session's play time, or 0 when absurd (too short or too long). */
    fun counted(sessionMs: Long): Long =
        if (sessionMs < MIN_SESSION_MS || sessionMs > MAX_SESSION_MS) 0L else sessionMs

    /** A session ended: its time added, when it counts. */
    fun ended(stats: Stats?, sessionMs: Long): Stats =
        (stats ?: Stats()).let { it.copy(playedMs = it.playedMs + counted(sessionMs)) }

    fun decode(text: String): Map<String, Stats> {
        val out = HashMap<String, Stats>()
        val json = try { JSONObject(text) } catch (_: Exception) { return out }
        for (key in json.keys()) {
            val one = json.optJSONObject(key) ?: continue
            out[key] = Stats(one.optLong("last"), one.optInt("count"), one.optLong("ms"))
        }
        return out
    }

    fun encode(stats: Map<String, Stats>): String {
        val json = JSONObject()
        for ((key, one) in stats.toSortedMap()) {
            json.put(key, JSONObject().put("last", one.lastPlayed).put("count", one.launches).put("ms", one.playedMs))
        }
        return json.toString()
    }

    /** "2 h 05 min", "12 min", "under a minute". */
    fun duration(ms: Long): String {
        val minutes = ms / 60_000
        return when {
            minutes < 1 -> "under a minute"
            minutes < 60 -> "$minutes min"
            else -> String.format(Locale.ROOT, "%d h %02d min", minutes / 60, minutes % 60)
        }
    }

    /** The second screen's lines: last played, play time, launches. Null
     *  when the game was never played from D-Slot. [date] words a time
     *  (the Android side formats it in the player's locale). */
    fun lines(stats: Stats?, date: (Long) -> String): String? {
        if (stats == null || stats.launches <= 0 || stats.lastPlayed <= 0L) return null
        return buildString {
            appendLine("Last played: ${date(stats.lastPlayed)}")
            if (stats.playedMs > 0) appendLine("Play time: ${duration(stats.playedMs)}")
            append(if (stats.launches == 1) "Played once" else "Played ${stats.launches} times")
        }
    }

    // -----------------------------------------------------------------
    // The file, read once and kept in memory. Callers stay off the UI
    // thread for writes (MainActivity's worker).

    private fun ensure(dir: File) {
        val file = File(dir, FILE)
        if (loadedFrom == file) return
        all.clear()
        try { if (file.isFile) all.putAll(decode(file.readText(Charsets.UTF_8))) } catch (_: Exception) { }
        loadedFrom = file
    }

    fun get(dir: File, key: String): Stats? = synchronized(lock) {
        ensure(dir)
        all[key]
    }

    /** Changes one game's stats and writes the file (atomically). */
    fun update(dir: File, key: String, change: (Stats?) -> Stats) {
        synchronized(lock) {
            ensure(dir)
            all[key] = change(all[key])
            try {
                dir.mkdirs()
                val file = File(dir, FILE)
                val temp = File(dir, "$FILE.tmp")
                temp.writeText(encode(all), Charsets.UTF_8)
                if (!temp.renameTo(file)) temp.delete()
            } catch (_: Exception) { }
        }
    }
}
