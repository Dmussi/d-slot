package com.dmussi.dslot

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * When each game was played (Diego 2026-12-16, for the screenshot gallery
 * after Cocoon's Picnic): a game's portable name with the start and end of
 * each session in wall-clock time, the newest [MAX] kept. A screenshot taken
 * during a session is that game's. Pure but for the file; the JVM tests
 * cover the matching.
 */
internal object PlaySessions {
    const val FILE = "play-sessions.json"
    const val MAX = 3000
    /** A screenshot taken this soon after a session ended is still its. */
    const val GRACE_MS = 60_000L

    data class Session(val game: String, val start: Long, val end: Long)

    private val lock = Any()

    fun decode(text: String): List<Session> = try {
        val array = JSONArray(text)
        (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.let { Session(it.optString("g"), it.optLong("s"), it.optLong("e")) }
                ?.takeIf { it.game.isNotBlank() && it.end >= it.start }
        }
    } catch (_: Exception) { emptyList() }

    fun encode(sessions: List<Session>): String = JSONArray().apply {
        sessions.forEach { put(JSONObject().put("g", it.game).put("s", it.start).put("e", it.end)) }
    }.toString()

    fun all(dir: File): List<Session> = synchronized(lock) {
        val file = File(dir, FILE)
        if (file.isFile) decode(file.readText()) else emptyList()
    }

    fun add(dir: File, session: Session) = synchronized(lock) {
        val file = File(dir, FILE)
        val next = ((if (file.isFile) decode(file.readText()) else emptyList()) + session).takeLast(MAX)
        val temp = File(dir, "$FILE.tmp")
        temp.writeText(encode(next))
        if (!temp.renameTo(file)) { file.writeText(encode(next)); temp.delete() }
    }

    /** The game a picture taken at [at] belongs to, or null. */
    fun gameAt(sessions: List<Session>, at: Long): String? =
        sessions.lastOrNull { at >= it.start && at <= it.end + GRACE_MS }?.game
}
