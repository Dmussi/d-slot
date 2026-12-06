package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File
import java.time.ZoneId

/** The play time of each day, for the profile's week and streak. */
class PlayDaysTest {
    private val utc = ZoneId.of("UTC")
    private val hour = 3_600_000L
    // 2026-12-06 12:00 UTC.
    private val noon = 1_796_558_400_000L

    @Test fun aDayIsTheHandheldsOwn() {
        assertEquals("2026-12-06", PlayDays.day(noon, utc))
        // Late in the evening in New York it is already tomorrow in UTC.
        val late = noon + 15 * hour
        assertEquals("2026-12-07", PlayDays.day(late, utc))
        assertEquals("2026-12-06", PlayDays.day(late, ZoneId.of("America/New_York")))
        assertEquals("2026-12-07", PlayDays.day(noon + 6 * hour, ZoneId.of("Asia/Tokyo")))
    }

    @Test fun aSessionAddsToTheDayItEndedOn() {
        var days = PlayDays.ended(emptyMap(), hour, noon, utc)
        assertEquals(mapOf("2026-12-06" to hour), days)
        days = PlayDays.ended(days, 2 * hour, noon + 4 * hour, utc)
        assertEquals(mapOf("2026-12-06" to 3 * hour), days)
        // Past midnight: the whole session is the new day's.
        days = PlayDays.ended(days, 3 * hour, noon + 13 * hour, utc)
        assertEquals(mapOf("2026-12-06" to 3 * hour, "2026-12-07" to 3 * hour), days)
    }

    @Test fun absurdSessionsAreNoPlay() {
        val days = mapOf("2026-12-05" to hour)
        // Too short, too long (PlayStats.counted): nothing changes, not even today.
        assertEquals(days, PlayDays.ended(days, PlayStats.MIN_SESSION_MS - 1, noon, utc))
        assertEquals(days, PlayDays.ended(days, PlayStats.MAX_SESSION_MS + 1, noon, utc))
        assertEquals(hour + PlayStats.MIN_SESSION_MS,
            PlayDays.ended(days, PlayStats.MIN_SESSION_MS, noon - 24 * hour, utc)["2026-12-05"])
    }

    @Test fun oldDaysAreLetGo() {
        val days = mapOf("2025-11-01" to hour, "2025-11-02" to hour, "2026-12-01" to hour)
        val now = PlayDays.ended(days, hour, noon, utc)
        // 400 days before 2026-12-06 is 2025-11-01: kept; a day older is not.
        assertEquals(setOf("2025-11-01", "2025-11-02", "2026-12-01", "2026-12-06"), now.keys)
        val later = PlayDays.ended(now, hour, noon + 24 * hour, utc)
        assertFalse(later.containsKey("2025-11-01"))
        assertEquals(setOf("2025-11-02", "2026-12-01", "2026-12-06", "2026-12-07"), later.keys)
    }

    @Test fun theFileRoundTripsAndDropsWhatItDoesNotKnow() {
        val days = mapOf("2026-12-05" to 90_000L, "2026-12-06" to 7_200_000L)
        assertEquals("""{"2026-12-05":90000,"2026-12-06":7200000}""", PlayDays.encode(days))
        assertEquals(days, PlayDays.decode(PlayDays.encode(days)))
        assertEquals(mapOf("2026-12-06" to 5L),
            PlayDays.decode("""{"2026-12-06":5,"today":9,"2026-12-05":0,"2026-12-04":"x","20261203":4}"""))
        assertEquals(emptyMap<String, Long>(), PlayDays.decode("not json"))
    }

    @Test fun theFolderKeepsTheDays() {
        val dir = File(System.getProperty("java.io.tmpdir"), "dslot-play-days-${System.nanoTime()}")
        try {
            assertEquals(emptyMap<String, Long>(), PlayDays.get(dir))
            // A session that doesn't count writes nothing.
            PlayDays.add(dir, 5L, noon, utc)
            assertFalse(File(dir, PlayDays.FILE).exists())
            PlayDays.add(dir, hour, noon, utc)
            PlayDays.add(dir, hour, noon + 24 * hour, utc)
            PlayDays.add(dir, hour, noon + 25 * hour, utc)
            val kept = mapOf("2026-12-06" to hour, "2026-12-07" to 2 * hour)
            assertEquals(kept, PlayDays.get(dir))
            assertEquals(kept, PlayDays.decode(File(dir, PlayDays.FILE).readText()))
        } finally {
            dir.deleteRecursively()
        }
    }
}
