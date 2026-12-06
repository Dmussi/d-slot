package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** Each game's place in its player's backlog. */
class BacklogTest {
    @Test fun aStatusIsSetChangedAndTakenAway() {
        var all = Backlog.changed(emptyMap(), "gba/emerald.gba", "playing")
        assertEquals(mapOf("gba/emerald.gba" to "playing"), all)
        all = Backlog.changed(all, "gba/emerald.gba", "beaten")
        assertEquals("beaten", all["gba/emerald.gba"])
        // Not tracked, or a status the list doesn't have, takes the game out.
        assertEquals(emptyMap<String, String>(), Backlog.changed(all, "gba/emerald.gba", ""))
        assertEquals(emptyMap<String, String>(), Backlog.changed(all, "gba/emerald.gba", "someday"))
    }

    @Test fun theFileRoundTripsAndDropsWhatItDoesNotKnow() {
        val all = mapOf("gba/emerald.gba" to "playing", "nes/zelda.nes" to "completed")
        assertEquals(all, Backlog.decode(Backlog.encode(all)))
        assertEquals(mapOf("a" to "dropped"), Backlog.decode("""{"a":"dropped","b":"someday","c":""}"""))
        assertEquals(emptyMap<String, String>(), Backlog.decode("not json"))
    }

    @Test fun theRowShowsTheStatusKept() {
        assertEquals("Not tracked", Backlog.STATUSES[Backlog.index(null)].second)
        assertEquals("Playing", Backlog.STATUSES[Backlog.index("playing")].second)
        assertEquals(0, Backlog.index("someday"))
        // The ids are the ones the profile page counts (profile.rs STATUSES).
        assertEquals(listOf("", "backlog", "playing", "beaten", "completed", "dropped"),
            Backlog.STATUSES.map { it.first })
    }

    @Test fun theFolderKeepsEachGame() {
        val dir = File(System.getProperty("java.io.tmpdir"), "dslot-backlog-${System.nanoTime()}")
        try {
            assertNull(Backlog.get(dir, "gba/emerald.gba"))
            Backlog.set(dir, "gba/emerald.gba", "playing")
            Backlog.set(dir, "nes/zelda.nes", "backlog")
            Backlog.set(dir, "nes/zelda.nes", "")
            assertEquals("playing", Backlog.get(dir, "gba/emerald.gba"))
            assertEquals(mapOf("gba/emerald.gba" to "playing"),
                Backlog.decode(File(dir, Backlog.FILE).readText()))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun aFileChangedByTheProfilePageIsReadAgain() {
        val dir = File(System.getProperty("java.io.tmpdir"), "dslot-backlog-out-${System.nanoTime()}")
        try {
            Backlog.set(dir, "gba/emerald.gba", "playing")
            assertEquals("playing", Backlog.get(dir, "gba/emerald.gba"))
            // The Rust side writes the whole file (profile.rs set_status).
            val file = File(dir, Backlog.FILE)
            file.writeText("""{"gba/emerald.gba":"completed","nes/zelda.nes":"backlog"}""")
            assertEquals("completed", Backlog.get(dir, "gba/emerald.gba"))
            assertEquals("backlog", Backlog.get(dir, "nes/zelda.nes"))
            // The same size a moment later: the date alone says it changed.
            file.writeText("""{"gba/emerald.gba":"completed","nes/zelda.nes":"dropped"}""")
            file.setLastModified(file.lastModified() + 2000)
            assertEquals("dropped", Backlog.get(dir, "nes/zelda.nes"))
            // A status set here goes on top of what was written there.
            Backlog.set(dir, "nes/zelda.nes", "")
            assertEquals(mapOf("gba/emerald.gba" to "completed"), Backlog.decode(file.readText()))
            // The file gone: nothing is tracked.
            file.delete()
            assertNull(Backlog.get(dir, "gba/emerald.gba"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
