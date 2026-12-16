package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaySessionsTest {
    @Test fun aScreenshotBelongsToTheGamePlayingThen() {
        val s = listOf(PlaySessions.Session("gba/zelda.gba", 1_000, 5_000), PlaySessions.Session("gb/tetris.gb", 100_000, 200_000))
        assertEquals("gba/zelda.gba", PlaySessions.gameAt(s, 3_000))
        assertEquals("gba/zelda.gba", PlaySessions.gameAt(s, 5_000 + PlaySessions.GRACE_MS))
        assertNull(PlaySessions.gameAt(s, 90_000))
        assertEquals("gb/tetris.gb", PlaySessions.gameAt(s, 150_000))
        assertEquals(s, PlaySessions.decode(PlaySessions.encode(s)))
    }
}
