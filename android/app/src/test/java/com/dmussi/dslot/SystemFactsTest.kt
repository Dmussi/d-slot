package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemFactsTest {
    @Test fun everyShelfHasItsFacts() {
        for (system in listOf(Systems.GBA, Systems.GB, Systems.GBC, Systems.NES, Systems.SNES, Systems.MD,
            Systems.SMS, Systems.GG, Systems.NGP, Systems.WS, Systems.LYNX, Systems.POKEMINI, Systems.PICO8,
            Systems.NEOGEO, Systems.PCE, Systems.NDS, Systems.N3DS, Systems.PSX, Systems.N64, Systems.PSP,
            Systems.DC, Systems.GC, Systems.SWITCH, Systems.PS2, Systems.WII)) {
            assertNotNull(system, SystemFacts.of(system))
        }
        assertEquals("Sony · 1994 · Console", SystemFacts.headline(SystemFacts.of(Systems.PSX)))
        assertEquals("", SystemFacts.headline(null))
    }

    @Test fun aShelfsPlayRecordAddsUp() {
        var sum = SystemFacts.Played()
        sum = SystemFacts.add(sum, "Never Played", null)
        sum = SystemFacts.add(sum, "Short One", PlayStats.Stats(lastPlayed = 2_000, launches = 1, playedMs = 60_000))
        sum = SystemFacts.add(sum, "Long One", PlayStats.Stats(lastPlayed = 1_000, launches = 3, playedMs = 7_200_000))
        assertEquals(3, sum.games)
        assertEquals(2, sum.played)
        assertEquals(4, sum.launches)
        assertEquals("Short One", sum.lastTitle)
        assertEquals("Long One", sum.mostTitle)
        val text = SystemFacts.text(SystemFacts.of(Systems.PSX), 3, sum) { "then" }
        assertTrue(text, text.startsWith("3 games\nPlayed: 2 of 3\nPlay time: 2 h 01 min\nLast played: Short One, then"))
        assertTrue(text, "Released 1994 by Sony" in text)
        assertEquals("1 game\nNothing played from D-Slot yet", SystemFacts.text(null, 1, SystemFacts.Played(games = 1)) { "" })
    }
}
