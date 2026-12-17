package com.dmussi.dslot

import com.dmussi.dslot.SetupWizardPlan.Facts
import com.dmussi.dslot.SetupWizardPlan.Start
import com.dmussi.dslot.SetupWizardPlan.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupWizardPlanTest {
    @Test fun aFreshInstallShowsTheWizard() {
        assertEquals(Start.SHOW, SetupWizardPlan.onStart(null, null, hasRomFolder = false))
    }

    @Test fun anInstallSetUpBeforeTheWizardIsMarkedDoneQuietly() {
        assertEquals(Start.MARK_DONE, SetupWizardPlan.onStart(null, null, hasRomFolder = true))
    }

    @Test fun aFinishedOrSkippedWizardStaysAway() {
        assertEquals(Start.NONE, SetupWizardPlan.onStart(SetupWizardPlan.DONE, null, false))
        assertEquals(Start.NONE, SetupWizardPlan.onStart(SetupWizardPlan.SKIPPED, null, false))
        // A re-run from Settings closed by Android doesn't come back by itself.
        assertEquals(Start.NONE, SetupWizardPlan.onStart(SetupWizardPlan.DONE, "SAVES", true))
    }

    @Test fun aFirstRunClosedBehindThePickerComesBackAtItsStep() {
        // The ROM folder was just chosen there: still the wizard, not "done".
        assertEquals(Start.SHOW, SetupWizardPlan.onStart(null, "ROMS", hasRomFolder = true))
        assertEquals(Step.ROMS, SetupWizardPlan.resumeStep("ROMS"))
        assertEquals(Step.WELCOME, SetupWizardPlan.resumeStep(null))
        assertEquals(Step.WELCOME, SetupWizardPlan.resumeStep("SOMETHING_OLD"))
    }

    @Test fun skipForNowNeverUndoesAFinishedSetup() {
        assertEquals(SetupWizardPlan.SKIPPED, SetupWizardPlan.stateAfter(null, finished = false))
        assertEquals(SetupWizardPlan.DONE, SetupWizardPlan.stateAfter(SetupWizardPlan.DONE, finished = false))
        assertEquals(SetupWizardPlan.DONE, SetupWizardPlan.stateAfter(SetupWizardPlan.SKIPPED, finished = true))
    }

    @Test fun stepsGoForwardAndBackInOrder() {
        val order = generateSequence(Step.WELCOME) { if (it == Step.DONE) null else SetupWizardPlan.next(it) }.toList()
        assertEquals(Step.values().toList(), order)
        assertEquals(Step.DONE, SetupWizardPlan.next(Step.DONE))
        assertEquals(Step.WELCOME, SetupWizardPlan.back(Step.WELCOME))
        assertEquals(Step.ARTWORK, SetupWizardPlan.back(Step.DONE))
        assertEquals(Step.ROMS, SetupWizardPlan.back(Step.GET_EMULATORS))
    }

    @Test fun theCountedStepsShowTheirPlace() {
        assertNull(SetupWizardPlan.progress(Step.WELCOME))
        assertNull(SetupWizardPlan.progress(Step.DONE))
        assertEquals("Step 1 of 5", SetupWizardPlan.progress(Step.ROMS))
        assertEquals("Step 5 of 5", SetupWizardPlan.progress(Step.ARTWORK))
        assertTrue(SetupWizardPlan.needsLibrary(Step.CHOOSE_EMULATORS))
        assertFalse(SetupWizardPlan.needsLibrary(Step.SAVES))
    }

    @Test fun theLibrarysSystemsComeOnceInEmulatorsOrder() {
        val games = """[{"platform":"PSX","title":"a"},{"platform":"GBA"},{"platform":"PSX"},
            {"title":"no platform"},{"platform":""},{"platform":"ZZZ"},{"platform":"AAA"}]"""
        assertEquals(listOf("PSX", "GBA", "ZZZ", "AAA"), SetupWizardPlan.platformsOf(games))
        assertEquals(listOf("GBA", "PSX", "AAA", "ZZZ"),
            SetupWizardPlan.ordered(SetupWizardPlan.platformsOf(games), listOf("GBA", "GB", "PSX")))
        assertEquals(emptyList<String>(), SetupWizardPlan.platformsOf("[]"))
        assertEquals(listOf("PSX" to 2, "GBA" to 1, "ZZZ" to 1, "AAA" to 1), SetupWizardPlan.countsOf(games).toList())
    }

    @Test fun aSystemLacksAnEmulatorWithoutRetroArchOrAnApp() {
        val systems = listOf("GBA", "PSX", "GC", "ODD")
        val retroArchSystems = setOf("GBA", "PSX", "GC")
        // Nothing installed: every system.
        assertEquals(systems, SetupWizardPlan.missingEmulators(systems, false, retroArchSystems, emptyMap()))
        // RetroArch covers its systems; an app covers its own.
        assertEquals(listOf("ODD"), SetupWizardPlan.missingEmulators(systems, true, retroArchSystems, emptyMap()))
        assertEquals(listOf("GBA", "GC", "ODD"),
            SetupWizardPlan.missingEmulators(systems, false, retroArchSystems, mapOf("PSX" to 1, "GC" to 0)))
        assertEquals(emptyList<String>(),
            SetupWizardPlan.missingEmulators(systems, true, retroArchSystems, mapOf("ODD" to 2)))
    }

    @Test fun theFirstChoiceIsTheStoredOneThenRetroArchThenTheFirstApp() {
        assertEquals(-1, SetupWizardPlan.defaultIndex(0, -1, -1))
        assertEquals(2, SetupWizardPlan.defaultIndex(4, 2, 0))
        assertEquals(1, SetupWizardPlan.defaultIndex(4, -1, 1))
        assertEquals(0, SetupWizardPlan.defaultIndex(2, -1, -1))
        // A stored index past the list (an app since removed) is passed over.
        assertEquals(1, SetupWizardPlan.defaultIndex(2, 5, 1))
    }

    @Test fun summaryOffersTheRelevantStepOnlyAfterTheScan() {
        val empty = Facts("Roms", emptyList(), emptyList(), null, null, null, null)
        assertEquals(Step.ROMS, SetupWizardPlan.recovery(empty.copy(romFolder = null)))
        assertEquals(Step.ROMS, SetupWizardPlan.recovery(empty))
        val scanning = empty.copy(scanning = true)
        assertTrue(SetupWizardPlan.recovery(scanning) == null)
        assertTrue(SetupWizardPlan.summary(scanning)[1].startsWith("Reading your games"))
        val games = empty.copy(systems = listOf("PSP"))
        assertEquals(Step.GET_EMULATORS, SetupWizardPlan.recovery(games.copy(missing = games.systems)))
        assertTrue(SetupWizardPlan.recovery(games) == null)
    }

    @Test fun theSummarySaysWhatWasSetAndWhereToChangeIt() {
        val all = SetupWizardPlan.summary(Facts("Roms", listOf("Game Boy Advance", "PlayStation"),
            emptyList(), "RetroArch/saves", "diego", "ES-DE", true))
        assertEquals(listOf(
            "ROM folder: Roms. Change it in Library > Choose ROM Folder.",
            "Emulators: ready for all 2 systems. Change them in Library > Emulators.",
            "Save folder: RetroArch/saves. Change it in Library > Saves & States.",
            "Artwork: ScreenScraper as diego, ES-DE folder ES-DE. Settings > Artwork.",
            "Second screen: on. Settings > Artwork.",
        ), all)
        val none = SetupWizardPlan.summary(Facts(null, emptyList(), emptyList(), null, null, null, null))
        assertEquals(listOf(
            "ROM folder: skipped. Choose it in Library > Choose ROM Folder.",
            "Emulators: choose a ROM folder first, then Library > Emulators.",
            "Save folder: skipped (optional). Library > Saves & States.",
            "Artwork: skipped (optional). Settings > Artwork.",
        ), none)
        val some = SetupWizardPlan.summary(Facts("Roms", listOf("Game Boy Advance", "PSP", "GameCube"),
            listOf("PSP", "GameCube"), null, null, null, false))
        assertEquals("Emulators: 1 of 3 systems ready. Still missing: PSP, GameCube. Get them in Library > Get Apps.",
            some[1])
        assertEquals("Second screen: off. Settings > Artwork.", some.last())
        val empty = SetupWizardPlan.summary(Facts("Roms", emptyList(), emptyList(), null, null, null, null))
        assertTrue(empty[1].startsWith("Emulators: no games found yet."))
        val one = SetupWizardPlan.summary(Facts("Roms", listOf("NES"), emptyList(), null, null, null, null))
        assertEquals("Emulators: ready for your system. Change them in Library > Emulators.", one[1])
    }
}
