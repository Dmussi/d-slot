package com.dmussi.dslot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock

/**
 * The game playing in another emulator now (Diego 2026-12-16, after
 * Cocoon's session tracking): when it started and how long it has played,
 * the time with the screen off (the handheld asleep, the game paused)
 * left out. Read by the in-game Game tab's live clock (Now Playing) and,
 * when D-Slot is back, by PlayStats. Main thread, or [elapsed] anywhere.
 */
internal object PlaySession {
    @Volatile var uri: String = ""; private set
    @Volatile private var started = 0L
    @Volatile private var pausedAt = 0L
    @Volatile private var pausedMs = 0L
    private var watching = false

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> pause()
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> resume()
            }
        }
    }

    /** A game left for its emulator. */
    fun start(context: Context, rawUri: String) {
        uri = rawUri
        started = SystemClock.elapsedRealtime()
        pausedAt = 0L
        pausedMs = 0L
        if (!watching) {
            try {
                context.applicationContext.registerReceiver(screen, IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                })
                watching = true
            } catch (error: Exception) {
                DSlotLog.w("PlaySession", "Cannot watch the screen", error)
            }
        }
    }

    /** D-Slot is back: the session's play, the screen-off time left out. */
    fun end(): Long {
        val played = elapsed()
        uri = ""
        started = 0L
        return played
    }

    fun active(): Boolean = started > 0L

    /** Played so far (0 without a game). */
    fun elapsed(now: Long = SystemClock.elapsedRealtime()): Long {
        val begun = started
        if (begun <= 0L) return 0L
        val asleep = pausedMs + (pausedAt.takeIf { it > 0L }?.let { now - it } ?: 0L)
        return (now - begun - asleep).coerceAtLeast(0L)
    }

    private fun pause() {
        if (started > 0L && pausedAt == 0L) pausedAt = SystemClock.elapsedRealtime()
    }

    private fun resume() {
        val at = pausedAt
        if (at > 0L) {
            pausedMs += SystemClock.elapsedRealtime() - at
            pausedAt = 0L
        }
    }

    /** 1:02:03, or 4:05 under an hour. */
    fun clock(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s / 60) % 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
}
