package com.dmussi.dslot

import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * How long was played on each day (D-Slot's profile, Dmussi 2026-12-06):
 * PlayStats keeps each game's total, this keeps the days, for the PROFILE
 * tab's week and streak (crates/dslot-android/src/profile.rs reads the
 * same file). One small JSON file, {"2026-12-06": ms}, each day as the
 * handheld's own calendar had it when the session ended: a session past
 * midnight is the day it ended on. Only the last KEPT_DAYS days are kept.
 * Pure, no Android: the JVM tests cover it.
 */
internal object PlayDays {
    const val FILE = "play-days.json"
    /** Over a year, so a streak a year long still shows whole. */
    const val KEPT_DAYS = 400L

    private val lock = Any()
    private var loadedFrom: File? = null
    private val all = HashMap<String, Long>()

    /** The day `now` falls on in `zone`, as the file names it: 2026-12-06. */
    fun day(now: Long, zone: ZoneId): String = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()

    private val DAY = Regex("""\d{4}-\d{2}-\d{2}""")

    /** A session that ended at `now`: its time on that day, when it counts
     *  (PlayStats.counted), and the days too old to matter let go. */
    fun ended(days: Map<String, Long>, sessionMs: Long, now: Long, zone: ZoneId): Map<String, Long> {
        val played = PlayStats.counted(sessionMs)
        if (played <= 0L) return days
        val today = day(now, zone)
        val oldest = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(KEPT_DAYS).toString()
        // The names sort as the days do.
        return (days + (today to (days[today] ?: 0L) + played)).filterKeys { it >= oldest }
    }

    fun decode(text: String): Map<String, Long> {
        val out = HashMap<String, Long>()
        val json = try { JSONObject(text) } catch (_: Exception) { return out }
        for (key in json.keys()) {
            val ms = json.optLong(key)
            if (DAY.matches(key) && ms > 0L) out[key] = ms
        }
        return out
    }

    fun encode(days: Map<String, Long>): String {
        val json = JSONObject()
        for ((day, ms) in days.toSortedMap()) json.put(day, ms)
        return json.toString()
    }

    // -----------------------------------------------------------------
    // The file, read once and kept in memory. Callers stay off the UI
    // thread (MainActivity's worker).

    private fun ensure(dir: File) {
        val file = File(dir, FILE)
        if (loadedFrom == file) return
        all.clear()
        try { if (file.isFile) all.putAll(decode(file.readText(Charsets.UTF_8))) } catch (_: Exception) { }
        loadedFrom = file
    }

    fun get(dir: File): Map<String, Long> = synchronized(lock) {
        ensure(dir)
        HashMap(all)
    }

    /** Adds a session that ended at `now` and writes the file (atomically);
     *  nothing is written for one that doesn't count. */
    fun add(dir: File, sessionMs: Long, now: Long, zone: ZoneId) {
        synchronized(lock) {
            ensure(dir)
            val next = ended(all, sessionMs, now, zone)
            if (next == all) return
            all.clear()
            all.putAll(next)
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
