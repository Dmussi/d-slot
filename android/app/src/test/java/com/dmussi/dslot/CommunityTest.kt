package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The GotX file as tools/gotx/fetch.py writes it. */
class CommunityTest {
    private val sample = """{"month":"2026-12","article":"https://retrohandhelds.gg/game-of-the-month-december-2026/",
        "discord":"https://discord.gg/retrohandhelds","picks":[{"kind":"GotM","title":"Secret of Mana"}]}"""

    @Test fun onlyAFileWithPicksIsKept() {
        assertTrue(Community.valid(sample))
        assertFalse(Community.valid("""{"picks":[]}"""))
        assertFalse(Community.valid("<html>404</html>"))
    }

    @Test fun theLinksAreTheFilesWebAddressesOrTheDefaults() {
        assertEquals("https://retrohandhelds.gg/game-of-the-month-december-2026/" to "https://discord.gg/retrohandhelds",
            Community.links(sample))
        assertEquals(Community.ABOUT to Community.DISCORD, Community.links(null))
        // Nothing but a web page opens from the file.
        assertEquals(Community.ABOUT to Community.DISCORD,
            Community.links("""{"article":"intent://x","discord":"file:///sdcard/a"}"""))
    }
}
