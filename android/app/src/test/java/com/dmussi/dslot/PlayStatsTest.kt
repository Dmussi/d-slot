package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Last played, launches and play time of games played in other emulators. */
class PlayStatsTest {
    @Test fun aLaunchCountsAndDatesTheGame() {
        val first = PlayStats.launched(null, 1_000L)
        assertEquals(PlayStats.Stats(1_000L, 1, 0L), first)
        assertEquals(PlayStats.Stats(5_000L, 2, 0L), PlayStats.launched(first, 5_000L))
    }

    @Test fun absurdSessionsAddNoPlayTime() {
        val stats = PlayStats.Stats(1L, 1, 60_000L)
        assertEquals(60_000L, PlayStats.ended(stats, 9_999L).playedMs)
        assertEquals(60_000L + 10_000L, PlayStats.ended(stats, 10_000L).playedMs)
        assertEquals(60_000L, PlayStats.ended(stats, 13L * 60 * 60 * 1000).playedMs)
        assertEquals(60_000L + 3_600_000L, PlayStats.ended(stats, 3_600_000L).playedMs)
        // The last played date and the count stay.
        assertEquals(1L, PlayStats.ended(stats, 5L).lastPlayed)
        assertEquals(1, PlayStats.ended(stats, 5L).launches)
    }

    @Test fun theFileRoundTrips() {
        val stats = mapOf("gba/emerald.gba" to PlayStats.Stats(42L, 3, 7_200_000L),
            "nes/zelda.nes" to PlayStats.Stats(7L, 1, 0L))
        assertEquals(stats, PlayStats.decode(PlayStats.encode(stats)))
        assertEquals(emptyMap<String, PlayStats.Stats>(), PlayStats.decode("not json"))
    }

    @Test fun durationsInPlainWords() {
        assertEquals("under a minute", PlayStats.duration(59_000L))
        assertEquals("12 min", PlayStats.duration(12 * 60_000L + 30_000L))
        assertEquals("2 h 05 min", PlayStats.duration((125) * 60_000L))
    }

    @Test fun secondScreenLines() {
        assertNull(PlayStats.lines(null) { "x" })
        assertEquals("Last played: today\nPlay time: 1 h 00 min\nPlayed 3 times",
            PlayStats.lines(PlayStats.Stats(5L, 3, 3_600_000L)) { "today" })
        assertEquals("Last played: today\nPlayed once", PlayStats.lines(PlayStats.Stats(5L, 1, 0L)) { "today" })
    }

    @Test fun updatesAreKeptInTheFile() {
        val dir = java.nio.file.Files.createTempDirectory("playstats").toFile()
        PlayStats.update(dir, "gba/a.gba") { PlayStats.launched(it, 10L) }
        PlayStats.update(dir, "gba/a.gba") { PlayStats.ended(it, 600_000L) }
        val read = PlayStats.decode(java.io.File(dir, PlayStats.FILE).readText())
        assertEquals(PlayStats.Stats(10L, 1, 600_000L), read["gba/a.gba"])
        assertEquals(PlayStats.Stats(10L, 1, 600_000L), PlayStats.get(dir, "gba/a.gba"))
        dir.deleteRecursively()
    }
}
