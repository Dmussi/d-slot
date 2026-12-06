package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sync Saves with RomM for games played in RetroArch (RommExternalSaves). */
class ExternalSaveRulesTest {
    private val exts = ExternalSaveRules.extensions("srm")
    private fun e(folder: String, name: String, modified: Long, size: Long = 32768) =
        ExternalSaveRules.Entry(folder, name, modified, size)

    @Test fun stemIsTheNameWithoutItsLastExtension() {
        assertEquals("Pokemon Emerald (USA)", ExternalSaveRules.romStem("Pokemon Emerald (USA).gba"))
        assertEquals("Sonic (USA, Europe)", ExternalSaveRules.romStem("Sonic (USA, Europe).zip"))
        assertEquals("Game v1.1", ExternalSaveRules.romStem("Game v1.1.sfc"))
        assertEquals("Game", ExternalSaveRules.romStem("roms/gba/Game.gba"))
        assertEquals(".hidden", ExternalSaveRules.romStem(".hidden"))
    }

    @Test fun extensionsPutTheCoresOwnFirst() {
        assertEquals(listOf("srm", "sav"), ExternalSaveRules.extensions("srm"))
        assertEquals(listOf("eeprom", "srm", "sav"), ExternalSaveRules.extensions("eeprom"))
        assertEquals(listOf("srm", "sav"), ExternalSaveRules.extensions(null))
    }

    @Test fun namesMatchWithoutCaseAndOnlyWithSaveExtensions() {
        assertTrue(ExternalSaveRules.matches("Zelda (USA).srm", "Zelda (USA)", exts))
        assertTrue(ExternalSaveRules.matches("zelda (usa).SAV", "Zelda (USA)", exts))
        assertFalse(ExternalSaveRules.matches("Zelda (USA).state", "Zelda (USA)", exts))
        assertFalse(ExternalSaveRules.matches("Zelda (USA).srm.before-slot", "Zelda (USA)", exts))
        assertFalse(ExternalSaveRules.matches("Zelda (Europe).srm", "Zelda (USA)", exts))
        assertFalse(ExternalSaveRules.matches("Zelda (USA) [b].srm", "Zelda (USA)", exts))
    }

    @Test fun pickFindsTheSaveAtTheTopOrOneLevelDown() {
        val entries = listOf(e("", "Other.srm", 5), e("mGBA", "Game.srm", 10), e("gba", "Unrelated.srm", 50))
        assertEquals(e("mGBA", "Game.srm", 10), ExternalSaveRules.pick(entries, "Game", exts, listOf("mGBA", "gba")))
        assertNull(ExternalSaveRules.pick(entries, "Missing", exts, listOf("mGBA")))
    }

    @Test fun pickTakesTheNewestAndNeverAnEmptyFile() {
        val entries = listOf(e("", "Game.srm", 10), e("mGBA", "Game.srm", 20), e("gba", "Game.srm", 30, size = 0))
        assertEquals("mGBA", ExternalSaveRules.pick(entries, "Game", exts, listOf("mGBA", "gba"))?.folder)
    }

    @Test fun onEqualTimesPreferredFolderThenTopThenSrm() {
        val entries = listOf(e("other", "Game.srm", 10), e("", "Game.srm", 10), e("gba", "Game.srm", 10))
        assertEquals("gba", ExternalSaveRules.pick(entries, "Game", exts, listOf("mGBA", "gba"))?.folder)
        assertEquals("", ExternalSaveRules.pick(entries.filter { it.folder != "gba" }, "Game", exts,
            listOf("mGBA", "gba"))?.folder)
        val kinds = listOf(e("", "Game.sav", 10), e("", "Game.srm", 10))
        assertEquals("Game.srm", ExternalSaveRules.pick(kinds, "Game", exts, emptyList())?.name)
    }

    @Test fun newSavesGoToTheCoresFolderWhenItExists() {
        assertEquals("mGBA", ExternalSaveRules.folderForNew(listOf("Gambatte", "mgba"), listOf("mGBA", "gba"))
            .let { if (it == "mgba") "mGBA" else it })
        assertEquals("gba", ExternalSaveRules.folderForNew(listOf("gba"), listOf("mGBA", "gba")))
        assertEquals("", ExternalSaveRules.folderForNew(listOf("Snes9x"), listOf("mGBA", "gba")))
        // The folder's own spelling is kept.
        assertEquals("mgba", ExternalSaveRules.folderForNew(listOf("mgba"), listOf("mGBA")))
    }

    private val stamp = "2026-12-01T10:00:00+00:00"
    private val stampMillis = ExternalSaveRules.stampMillis(stamp)!!

    @Test fun beforeLaunchServerUnchangedDoesNothing() {
        assertEquals(ExternalSaveRules.Before.NOTHING,
            ExternalSaveRules.before(stamp, "a", "b", 0, stamp, null))
        assertEquals(ExternalSaveRules.Before.NOTHING,
            ExternalSaveRules.before(null, null, "b", 0, null, null))
    }

    @Test fun beforeLaunchSameBytesOnlyRemembers() {
        assertEquals(ExternalSaveRules.Before.SAME,
            ExternalSaveRules.before(null, null, "x", 0, stamp, "x"))
    }

    @Test fun beforeLaunchServerChangedHandheldNotDownloads() {
        assertEquals(ExternalSaveRules.Before.DOWNLOAD,
            ExternalSaveRules.before("old", "a", "a", stampMillis + 99_999, stamp, "s"))
        assertEquals(ExternalSaveRules.Before.DOWNLOAD,
            ExternalSaveRules.before(null, null, null, 0, stamp, "s"))
    }

    @Test fun bothChangedTheNewerWins() {
        // This device's save written after the server's: it stays.
        assertEquals(ExternalSaveRules.Before.KEEP_LOCAL,
            ExternalSaveRules.before("old", "a", "b", stampMillis + 1_000, stamp, "s"))
        // The server's is newer: it comes in (this device's backed up).
        assertEquals(ExternalSaveRules.Before.DOWNLOAD,
            ExternalSaveRules.before("old", "a", "b", stampMillis - 1_000, stamp, "s"))
        // Never exchanged, a save on each side: the same rule.
        assertEquals(ExternalSaveRules.Before.KEEP_LOCAL,
            ExternalSaveRules.before(null, null, "b", stampMillis + 1, stamp, "s"))
    }

    @Test fun anUnreadableServerDateNeverReplacesTheDevicesSave() {
        assertFalse(ExternalSaveRules.serverIsNewer("yesterday", 0))
        assertEquals(ExternalSaveRules.Before.KEEP_LOCAL,
            ExternalSaveRules.before("old", "a", "b", 0, "garbage", "s"))
    }

    @Test fun serverDatesInRommsFormats() {
        assertEquals(stampMillis, ExternalSaveRules.stampMillis("2026-12-01T11:00:00+01:00"))
        assertEquals(stampMillis, ExternalSaveRules.stampMillis("2026-12-01 10:00:00+00:00"))
        assertEquals(stampMillis + 123, ExternalSaveRules.stampMillis("2026-12-01T10:00:00.123456+00:00"))
        assertEquals(stampMillis, ExternalSaveRules.stampMillis("2026-12-01T10:00:00"))
        assertNull(ExternalSaveRules.stampMillis(""))
    }

    @Test fun uploadOnlyWhatChanged() {
        assertTrue(ExternalSaveRules.shouldUpload(null, "a"))
        assertTrue(ExternalSaveRules.shouldUpload("a", "b"))
        assertFalse(ExternalSaveRules.shouldUpload("a", "a"))
        assertFalse(ExternalSaveRules.shouldUpload("a", null))
    }

    @Test fun backupNamesSortByTimeAndAreSafe() {
        val a = ExternalSaveRules.backupName(stampMillis, "device", "Game: Part 1.srm")
        val b = ExternalSaveRules.backupName(stampMillis + 1_000, "romm", "Game: Part 1.srm")
        assertEquals("20261201-100000-000-device-Game_ Part 1.srm", a)
        assertTrue(a < b)
        assertFalse(b.contains('/') || b.contains(':'))
    }

    @Test fun backupRotationKeepsTheNewest() {
        val names = (1..8).map { ExternalSaveRules.backupName(stampMillis + it * 1_000L, "device", "G.srm") }
        val gone = ExternalSaveRules.backupsToDelete(names.shuffled(), keep = 5)
        assertEquals(names.take(3), gone)
        assertEquals(emptyList<String>(), ExternalSaveRules.backupsToDelete(names.take(5), keep = 5))
    }
}
