package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionsDataTest {
    @Test fun gamesGoInSeveralCollectionsAndTheFileKeepsThem() {
        var c = CollectionsData().create("  RPGs ").create("Couch").create("rpgs")
        assertEquals(listOf("RPGs", "Couch"), c.names())
        assertEquals("RPGs", c.shown)
        c = c.toggle("RPGs", "gba/Golden Sun.gba").toggle("Couch", "gba/Golden Sun.gba")
        assertTrue(c.holds("RPGs", "gba/Golden Sun.gba") && c.holds("Couch", "gba/Golden Sun.gba"))
        c = c.toggle("couch", "gba/Golden Sun.gba")
        assertFalse(c.holds("Couch", "gba/Golden Sun.gba"))
        c = c.show("couch").rename("Couch", "Party")
        assertEquals("Party", c.shown)
        assertEquals(c, CollectionsData.decode(c.encode()))
        c = c.delete("Party")
        assertEquals("RPGs", c.shown)
        assertEquals(CollectionsData(), CollectionsData.decode("not json"))
    }
}
