package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** The player's card on the PROFILE tab. */
class ProfileTest {
    @Test fun theCardRoundTrips() {
        val card = Profile.Card("Diego", "GBA")
        assertEquals(card, Profile.decode(Profile.encode(card)))
        assertEquals(Profile.Card(), Profile.decode("not json"))
    }

    @Test fun aNameIsOneShortLine() {
        assertEquals("Diego Mussi", Profile.clean("  Diego \n Mussi  "))
        assertEquals(Profile.NAME_MAX, Profile.clean("x".repeat(80)).length)
        assertEquals("", Profile.clean("   "))
    }

    @Test fun theFolderKeepsTheCard() {
        val dir = File(System.getProperty("java.io.tmpdir"), "dslot-profile-${System.nanoTime()}")
        try {
            assertEquals(Profile.Card(), Profile.read(dir))
            Profile.write(dir, Profile.Card(" Diego ", "SNES"))
            assertEquals(Profile.Card("Diego", "SNES"), Profile.read(dir))
        } finally {
            dir.deleteRecursively()
        }
    }
}
