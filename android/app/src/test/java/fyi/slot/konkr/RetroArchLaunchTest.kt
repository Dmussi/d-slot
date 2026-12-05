package fyi.slot.konkr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RetroArchLaunchTest {
    private val primary = "/storage/emulated/0"

    @Test fun internalStorageDocumentsBecomeRealPaths() {
        assertEquals("/storage/emulated/0/ROMs/gba/Zelda.gba",
            RetroArchLaunch.pathForDocumentId("primary:ROMs/gba/Zelda.gba", primary))
    }

    @Test fun sdCardDocumentsUseTheirVolume() {
        assertEquals("/storage/1A2B-3C4D/Roms/snes/Mario.sfc",
            RetroArchLaunch.pathForDocumentId("1A2B-3C4D:Roms/snes/Mario.sfc", primary))
    }

    @Test fun otherProvidersAndOddIdsAreRefused() {
        assertNull(RetroArchLaunch.pathForDocumentId("msf:1234", primary))
        assertNull(RetroArchLaunch.pathForDocumentId("primary:", primary))
        assertNull(RetroArchLaunch.pathForDocumentId("primary:ROMs/../data", primary))
        assertNull(RetroArchLaunch.pathForDocumentId("no-colon", primary))
    }

    @Test fun coresKeepSlotsPickExceptItsOwnChips() {
        assertEquals("gambatte", RetroArchLaunch.retroArchCore("gambatte", Systems.GB))
        assertEquals("genesis_plus_gx", RetroArchLaunch.retroArchCore("genesis_plus_gx", Systems.MD))
        assertEquals("mgba", RetroArchLaunch.retroArchCore("pokedaisy", Systems.GBA))
        assertEquals("gambatte", RetroArchLaunch.retroArchCore("pokedaisy", Systems.GBC))
        assertEquals("fake08", RetroArchLaunch.retroArchCore("pico8", Systems.PICO8))
        assertEquals("snes9x", RetroArchLaunch.retroArchCore("", Systems.SNES))
    }

    @Test fun cartridgeExtensionsNameTheirShelf() {
        assertEquals(Systems.NEOGEO, RetroArchLaunch.platformForExt("zip"))
        assertEquals(Systems.GBA, RetroArchLaunch.platformForExt("GBA"))
        assertEquals(Systems.PICO8, RetroArchLaunch.platformForExt("p8"))
        assertNull(RetroArchLaunch.platformForExt("iso"))
    }

    @Test fun everyShelfIsListedInTheWindow() {
        assertEquals(Systems.PLATFORMS.toSet(), RetroArchLaunch.SYSTEM_NAMES.map { it.first }.toSet())
    }
}
