package com.dmussi.dslot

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

    @Test fun otherVolumesAndDownloadsHaveTheirPaths() {
        // A card formatted as ext4 or f2fs: a long UUID Android knows.
        val uuid = "0b9e4c2a-5d1f-4e7a-9c3b-2f6d8a1e7c40"
        assertEquals("/mnt/media_rw/$uuid/Roms/gbc/Zelda.gbc",
            RetroArchLaunch.pathForDocumentId("$uuid:Roms/gbc/Zelda.gbc", primary) {
                if (it == uuid) "/mnt/media_rw/$uuid/" else null })
        assertNull(RetroArchLaunch.pathForDocumentId("$uuid:Roms/gbc/Zelda.gbc", primary))
        assertEquals("/storage/emulated/0/Documents/Roms/a.gb",
            RetroArchLaunch.pathForDocumentId("home:Roms/a.gb", primary))
        assertEquals("/storage/emulated/0/Download/Roms/a.gb",
            RetroArchLaunch.pathForDocumentId("raw:/storage/emulated/0/Download/Roms/a.gb", primary))
        assertNull(RetroArchLaunch.pathForDocumentId("raw:/data/data/x", primary))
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
        // A disc image's extension is shared: the scan goes by its folder.
        assertEquals(Systems.PSX, RetroArchLaunch.platformForExt("iso"))
        assertNull(RetroArchLaunch.platformForExt("elf"))
        assertEquals(Systems.NDS, RetroArchLaunch.platformForExt("nds"))
        assertEquals(Systems.N3DS, RetroArchLaunch.platformForExt("3ds"))
    }

    @Test fun standalonesKnowTheirSystemsAndActivities() {
        val melon = Standalones.byId("melonds")!!
        assertEquals(setOf(Systems.NDS), melon.platforms)
        assertEquals("it.dbtecno.pizzaboygba.MainActivity",
            Standalones.activityFor(Standalones.byId("pizzaboygba")!!, "it.dbtecno.pizzaboygba"))
        assertEquals("org.citra.citra_emu.activities.EmulationActivity",
            Standalones.activityFor(Standalones.byId("azahar")!!, "org.azahar_emu.azahar"))
        assertEquals(listOf("azahar", "borked3ds", "citrammj"), Standalones.forPlatform(Systems.N3DS).map { it.id })
        val duck = Standalones.byId("duckstation")!!
        assertEquals("com.github.stenzek.duckstation.EmulationActivity",
            Standalones.activityFor(duck, "com.github.stenzek.duckstation"))
        assertEquals("bootPath", duck.key)
        assertEquals(mapOf("resumeState" to false), duck.bools)
        assertEquals("paulscode.android.mupen64plusae.SplashActivity",
            Standalones.activityFor(Standalones.byId("m64plusfz")!!, "org.mupen64plusae.v3.fzurita.pro"))
        assertEquals(listOf("m64plusfz", "mupen64plusae"), Standalones.forPlatform(Systems.N64).map { it.id })
        assertEquals("org.ppsspp.ppsspp.PpssppActivity",
            Standalones.activityFor(Standalones.byId("ppsspp")!!, "org.ppsspp.ppssppgold"))
        assertEquals(listOf("flycast", "redream"), Standalones.forPlatform(Systems.DC).map { it.id })
        assertEquals("com.reicast.emulator.MainActivity",
            Standalones.activityFor(Standalones.byId("flycast")!!, "com.flycast.emulator"))
        val dolphin = Standalones.byId("dolphin")!!
        assertEquals("AutoStartFile", dolphin.key)
        assertEquals("android.intent.category.LEANBACK_LAUNCHER", dolphin.category)
        assertEquals(listOf("dolphin", "dolphinmmjr"), Standalones.forPlatform(Systems.GC).map { it.id })
        // The Switch's, started as ES-DE starts Eden and Yuzu.
        assertEquals(listOf("eden", "citron", "sudachi", "yuzu", "peanuts"), Standalones.forPlatform(Systems.SWITCH).map { it.id })
        val eden = Standalones.byId("eden")!!
        assertEquals("android.nfc.action.TECH_DISCOVERED", eden.action)
        assertEquals("org.yuzu.yuzu_emu.activities.EmulationActivity", Standalones.activityFor(eden, "dev.eden.eden_emulator"))
        assertEquals(Standalones.Rom.DATA, eden.rom)
        // The PlayStation 2's: AetherSX2 (and NetherSX2, the same app) by
        // its bootPath; ARMSX2 takes the disc as the intent's data.
        assertEquals(listOf("aethersx2", "armsx2", "armsx2old"), Standalones.forPlatform(Systems.PS2).map { it.id })
        val aether = Standalones.byId("aethersx2")!!
        assertEquals("android.intent.action.MAIN", aether.action)
        assertEquals(Standalones.Rom.URI_STRING_EXTRA, aether.rom)
        assertEquals("bootPath", aether.key)
        assertEquals("com.armsx2.BootSplashActivity",
            Standalones.activityFor(Standalones.byId("armsx2")!!, "com.armsx2.nightly"))
        // The Wii's are the GameCube's: Dolphin plays both.
        assertEquals(listOf("dolphin", "dolphinmmjr"), Standalones.forPlatform(Systems.WII).map { it.id })
        // In RetroArch the Wii's socket is Dolphin, the PlayStation 2's LRPS2 or Play!.
        assertEquals("dolphin", RetroArchLaunch.retroArchCore("dolphin_wii", Systems.WII))
        assertEquals("dolphin", RetroArchLaunch.retroArchCore("", Systems.WII))
        assertEquals("pcsx2", RetroArchLaunch.retroArchCore("", Systems.PS2))
        assertEquals("play", RetroArchLaunch.retroArchCore("play", Systems.PS2))
        assertEquals(listOf("pcsx2", "play"), RetroArchLaunch.retroArchCores(Systems.PS2).map { it.first })
        assertEquals("RetroArch", RetroArchLaunch.nameOf(Systems.WII, RetroArchLaunch.RETROARCH))
    }

    @Test fun retroArchCoresAreChosenByName() {
        assertEquals("retroarch:mgba", RetroArchLaunch.retroArchWith("mgba"))
        assertEquals("mesen-s", RetroArchLaunch.coreOf("retroarch:mesen-s"))
        assertNull(RetroArchLaunch.coreOf("retroarch"))
        assertNull(RetroArchLaunch.coreOf("melonds"))
        assertEquals(true, RetroArchLaunch.isRetroArch("retroarch"))
        assertEquals(true, RetroArchLaunch.isRetroArch("retroarch:gpsp"))
        assertEquals(false, RetroArchLaunch.isRetroArch("pizzaboygba"))
        assertEquals("RetroArch: gpSP", RetroArchLaunch.nameOf(Systems.GBA, "retroarch:gpsp"))
        assertEquals("RetroArch: mGBA", RetroArchLaunch.nameOf(Systems.GBA, "retroarch"))
        assertEquals("RetroArch", RetroArchLaunch.nameOf(Systems.N3DS, "retroarch"))
        assertEquals("melonDS", RetroArchLaunch.nameOf(Systems.NDS, "melonds"))
    }

    @Test fun theWindowOffersEachCoreAndFindsOldChoices() {
        val gba = RetroArchLaunch.retroArchOptions(Systems.GBA)
        assertEquals(listOf("retroarch:mgba", "retroarch:gpsp", "retroarch:vbam", "retroarch:vba_next"), gba.map { it.first })
        assertEquals(listOf("retroarch" to "RetroArch"), RetroArchLaunch.retroArchOptions(Systems.N3DS))
        // Plain RetroArch, stored before cores could be chosen: the system's own core.
        assertEquals(0, RetroArchLaunch.optionIndex(gba, Systems.GBA, "retroarch"))
        val gb = RetroArchLaunch.retroArchOptions(Systems.GB)
        assertEquals(1, RetroArchLaunch.optionIndex(gb, Systems.GB, "retroarch"))
        assertEquals(2, RetroArchLaunch.optionIndex(gb, Systems.GB, "retroarch:sameboy"))
        assertEquals(-1, RetroArchLaunch.optionIndex(gb, Systems.GB, "melonds"))
        // Every system RetroArch runs offers it, its own core among them.
        for (platform in Systems.PLATFORMS - Systems.NO_RETROARCH) {
            val cores = RetroArchLaunch.retroArchCores(platform).map { it.first }
            assertEquals(platform, true, cores.isNotEmpty())
            assertEquals(platform, cores.size, cores.toSet().size)
        }
    }

    @Test fun everyShelfIsListedInTheWindow() {
        val listed = RetroArchLaunch.SYSTEM_NAMES.map { it.first }.toSet()
        assertEquals(emptySet<String>(), Systems.PLATFORMS.toSet() - listed)
    }

    @Test fun anAppOfThePlayersIsItsPackageBehindAPrefix() {
        assertEquals("app:com.example.emu", RetroArchLaunch.customId("com.example.emu"))
        assertEquals("com.example.emu", RetroArchLaunch.customPackage("app:com.example.emu"))
        assertNull(RetroArchLaunch.customPackage("retroarch:mgba"))
        assertNull(RetroArchLaunch.customPackage("melonds"))
        assertNull(RetroArchLaunch.customPackage(null))
    }
}
