package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemsTest {
    @Test fun extensionsFileCartsOnTheirShelf() {
        assertEquals("NES", Systems.platformFor("FC"))
        assertEquals("SNES", Systems.platformFor("smc"))
        assertEquals("MD", Systems.platformFor("gen"))
        assertEquals("GB", Systems.platformFor("gb"))
        // A disc image's shelf is its folder's (Systems.discFile), whatever this says.
        assertTrue(Systems.folderDecided("iso"))
        assertEquals(null, Systems.platformFor("exe"))
    }

    @Test fun coreFoldersFollowTheNativePickOnlyWhenItRunsTheSystem() {
        assertEquals("bsnes", Systems.coreFolder("bsnes", "sfc"))
        assertEquals("Snes9x", Systems.coreFolder("mgba", "sfc"))
        assertEquals("Genesis Plus GX", Systems.coreFolder("", "md"))
        assertEquals("PicoDrive", Systems.coreFolder("picodrive", "bin"))
        assertEquals("Nestopia", Systems.coreFolder("nestopia", "nes"))
        assertEquals("mGBA", Systems.coreFolder("gambatte", "gba"))
        assertEquals("Gambatte", Systems.coreFolder("gambatte", "gbc"))
        // Private files use the same key as the native side.
        assertEquals("genesis_plus_gx", Systems.keyForFolder("Genesis Plus GX"))
        assertEquals("mgba", Systems.keyForFolder("mGBA"))
        assertEquals("FCEUmm", Systems.folderForKey("fceumm"))
    }

    @Test fun binNeedsASegaHeader() {
        val sega = ByteArray(0x200).also { "SEGA GENESIS    ".toByteArray().copyInto(it, 0x100) }
        assertTrue(Systems.acceptsHeader("bin", sega))
        assertFalse(Systems.acceptsHeader("bin", ByteArray(0x200)))
        assertTrue(Systems.acceptsHeader("md", ByteArray(0x200)))
    }

    @Test fun nesBatteryComesFromTheInesHeader() {
        val rom = ByteArray(0x150).also {
            "NES".toByteArray().copyInto(it)
            it[3] = 0x1a
            it[6] = 0x02
        }
        assertTrue(Systems.homeHeader("nes", rom, "Zelda (USA).nes").battery)
        rom[6] = 0
        assertFalse(Systems.homeHeader("nes", rom, "Mario.nes").battery)
        assertEquals("J", Systems.homeHeader("nes", rom, "Mario (Japan).nes").region)
    }

    @Test fun snesHeaderGivesTitleRegionAndBattery() {
        val rom = ByteArray(0x10000)
        val base = 0xffc0
        "ZELDA".padEnd(21).toByteArray().copyInto(rom, base)
        rom[base + 0x15] = 0x21          // HiROM
        rom[base + 0x16] = 0x02          // ROM + RAM + battery
        rom[base + 0x18] = 0x03          // 8 KiB SRAM
        rom[base + 0x19] = 0x00          // Japan
        rom[base + 0x1c] = 0xff.toByte(); rom[base + 0x1d] = 0xff.toByte()
        val header = Systems.homeHeader("sfc", rom, "game.sfc")
        assertEquals("ZELDA", header.title)
        assertEquals("J", header.region)
        assertTrue(header.battery)
        // The file name's No-Intro region wins over the header.
        assertEquals("U", Systems.homeHeader("sfc", rom, "Zelda (USA).sfc").region)
    }

    @Test fun megaDriveHeaderGivesRegionAndBattery() {
        val rom = ByteArray(0x200)
        "SEGA MEGA DRIVE ".toByteArray().copyInto(rom, 0x100)
        "PHANTASY STAR".toByteArray().copyInto(rom, 0x150)
        "RA".toByteArray().copyInto(rom, 0x1b0)
        rom[0x1b2] = 0xf8.toByte()
        "J".toByteArray().copyInto(rom, 0x1f0)
        val header = Systems.homeHeader("md", rom, "ps.md")
        assertEquals("PHANTASY STAR", header.title)
        assertEquals("J", header.region)
        assertTrue(header.battery)
        "JUE".toByteArray().copyInto(rom, 0x1f0)
        assertEquals("U", Systems.homeHeader("md", rom, "ps.md").region)
        "E  ".toByteArray().copyInto(rom, 0x1f0)
        assertEquals("E", Systems.homeHeader("md", rom, "ps.md").region)
        "4  ".toByteArray().copyInto(rom, 0x1f0)
        assertEquals("U", Systems.homeHeader("md", rom, "ps.md").region)
    }

    @Test fun aTinyPico8TextCartIsStillACart() {
        assertEquals(16, Systems.minRomBytes("p8"))
        assertEquals(RomSource.MIN_ROM_BYTES, Systems.minRomBytes("nes"))
        assertEquals(RomSource.MIN_ROM_BYTES, Systems.minRomBytes("gba"))
    }

    @Test fun pico8CartsAreP8FilesAndCartPictures() {
        assertEquals("PICO8", Systems.platformFor("p8"))
        assertEquals("PICO8", Systems.platformFor("PNG"))
        assertEquals("fake-08", Systems.coreFolder("", "png"))
        assertEquals("PICO-8", Systems.coreFolder("pico8", "p8"))
        // The player's own PICO-8 plays fake-08's save of the game.
        assertEquals("fake-08", Systems.saveFolder("PICO-8"))
        // Without Share Core Saves it keeps its own.
        assertEquals("PICO-8", Systems.saveFolder("PICO-8", shareCoreSaves = false))
        assertEquals("mGBA", Systems.saveFolder("PokeDaisy", shareCoreSaves = false))
        fun png(w: Int, h: Int) = ByteArray(0x150).also {
            byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(),
                0x0d, 0x0a, 0x1a, 0x0a).copyInto(it)
            "IHDR".toByteArray().copyInto(it, 12)
            it[18] = (w shr 8).toByte(); it[19] = w.toByte()
            it[22] = (h shr 8).toByte(); it[23] = h.toByte()
        }
        assertTrue(Systems.acceptsHeader("png", png(160, 205)))
        assertFalse(Systems.acceptsHeader("png", png(160, 144)))
        assertFalse(Systems.acceptsHeader("png", ByteArray(0x150)))
        assertEquals("Celeste Classic 2", Systems.titleOf("Celeste Classic 2.p8.png"))
        assertTrue(Systems.acceptsName("Celeste.P8.PNG"))
        assertFalse(Systems.acceptsName("covers/front.png"))
        assertTrue(Systems.acceptsName("Sonic.md"))
        assertEquals("Jelpi", Systems.titleOf("Jelpi.p8"))
        assertEquals("Sonic (USA)", Systems.titleOf("Sonic (USA).md"))
        // The game's own cartdata copy is its in-game save.
        assertEquals("p8d.txt", Systems.saveExtension(Systems.saveFolder("fake-08")))
        assertTrue(Systems.isSaveName("Celeste.p8d.txt"))
        assertEquals("Celeste", Systems.saveStem("Celeste.p8d.txt"))
    }

    @Test fun everySystemHasOneCompleteRow() {
        assertEquals(listOf("GBA", "GB", "GBC", "NES", "SNES", "MD", "SMS", "GG", "NGP", "WS", "LYNX", "POKEMINI", "PICO8",
            "NEOGEO", "PCE", "NDS", "N3DS", "PSX", "N64", "PSP", "DC", "GC", "SWITCH", "PS2", "WII"), Systems.PLATFORMS)
        for (row in Systems.TABLE) {
            val p = row.platform
            assertTrue(p, row.extensions.isNotEmpty() && row.folders.isNotEmpty() && row.romm.isNotEmpty())
            assertEquals(p, 2, row.cores.size)
            // The Wii's key shares the GameCube's Dolphin folder, so its folder leads back to "dolphin".
            for (core in row.cores) assertEquals(p, if (core == "dolphin_wii") "dolphin" else core,
                Systems.keyForFolder(Systems.folderForKey(core)))
            // A Neo Geo set's "zip" is the whole ZIP (RomSource.NeoGeoSet).
            for (ext in row.extensions) assertTrue("$p .$ext", ext in Systems.ROM_EXTENSIONS || ext == Systems.NEOGEO_SET)
            for (slug in row.romm) assertEquals("$p $slug", p, Romm.platformOf(slug))
            assertEquals(p, row.home, p in Systems.HOME_PLATFORMS)
            // PICO-8 and the Switch have no RetroAchievements set (0).
            assertTrue(p, (row.retroAchievements > 0 || p in setOf(Systems.PICO8, Systems.SWITCH)) && row.screenScraper > 0)
        }
        val achievements = Systems.TABLE.map { it.retroAchievements }.filter { it > 0 }
        assertEquals(achievements.size, achievements.toSet().size)
        assertEquals(Systems.TABLE.size, Systems.TABLE.map { it.screenScraper }.toSet().size)
    }

    @Test fun theFileDecidesTheNeoGeoAndSuperGrafxCore() {
        assertEquals("NEOGEO", Systems.platformFor("neo"))
        assertEquals("NEOGEO", Systems.platformFor(Systems.NEOGEO_SET))
        assertEquals("PCE", Systems.platformFor("SGX"))
        assertEquals("FinalBurn Neo", Systems.coreFolder("geolith", Systems.NEOGEO_SET))
        assertEquals("Geolith", Systems.coreFolder("fbneo", "neo"))
        assertEquals("Beetle PCE", Systems.coreFolder("mednafen_pce_fast", "sgx"))
        assertEquals("Beetle PCE Fast", Systems.coreFolder("", "pce"))
        assertEquals("Beetle PCE", Systems.coreFolder("mednafen_pce", "pce"))
        assertTrue(Systems.isNeoGeoBios("neogeo.zip"))
        assertTrue(Systems.isNeoGeoBios("AES.ZIP"))
        assertFalse(Systems.isNeoGeoBios("mslug.zip"))
        assertFalse(Systems.isNeoGeoBios("neogeo.neo"))
        assertEquals("PCE", Romm.platformOf("tg16"))
        assertEquals("NEOGEO", Romm.platformOf("neogeoaes"))
    }

    @Test fun discsAreToldApartByTheirFolder() {
        assertEquals(Systems.PSX, Systems.platformForFolder("PSX"))
        assertEquals(Systems.PSX, Systems.platformForFolder("playstation"))
        assertNull(Systems.platformForFolder("gba"))
        assertTrue(Systems.folderDecided("ISO") && Systems.folderDecided("chd") && Systems.folderDecided("m3u"))
        assertFalse(Systems.folderDecided("gba") || Systems.folderDecided("bin") || Systems.folderDecided("zip"))
        assertEquals(Systems.PSX, Systems.platformForCore("swanstation"))
        assertEquals(Systems.PSX, Systems.platformForCore("pcsx_rearmed"))
        assertNull(Systems.platformForCore("mgba"))
        // The PSP's discs share .iso, .chd and .pbp with the PlayStation's.
        assertEquals(Systems.PSP, Systems.platformForFolder("psp"))
        assertEquals(Systems.PSP, Systems.platformForCore("ppsspp"))
        assertTrue(Systems.discFile("pbp", Systems.PSP) && Systems.discFile("cso", Systems.PSP))
        assertFalse(Systems.discFile("cue", Systems.PSP) || Systems.discFile("cso", Systems.PSX))
        // The Dreamcast's: a .gdi's .bin tracks are no games (.raw is no cart at all).
        assertEquals(Systems.DC, Systems.platformForFolder("dreamcast"))
        assertEquals(Systems.DC, Systems.platformForCore("flycast"))
        assertTrue(Systems.discFile("gdi", Systems.DC) && Systems.discFile("cue", Systems.DC))
        assertFalse(Systems.discFile("bin", Systems.DC) || Systems.discFile("gdi", Systems.PSX))
        // The GameCube's, in ES-DE's gc folder or a gamecube one.
        assertEquals(Systems.GC, Systems.platformForFolder("gc"))
        assertEquals(Systems.GC, Systems.platformForFolder("GameCube"))
        assertEquals(Systems.GC, Systems.platformForCore("dolphin"))
        assertTrue(Systems.discFile("rvz", Systems.GC) && Systems.discFile("iso", Systems.GC))
        assertFalse(Systems.discFile("rvz", null) || Systems.discFile("chd", Systems.GC))
        // The Switch's, by their own extensions wherever they are; RetroArch has no core for it.
        assertEquals(Systems.SWITCH, Systems.platformFor("nsp"))
        assertEquals(Systems.SWITCH, Systems.platformFor("XCI"))
        assertEquals(Systems.SWITCH, Systems.platformFor("nup"))
        assertTrue(Systems.SWITCH in Systems.NO_RETROARCH && Systems.SWITCH in Systems.EXTERNAL_ONLY)
        assertFalse(Systems.SWITCH in Systems.FOLDER_SYSTEMS)
        // The PlayStation 2's and the Wii's discs, by their folders: their
        // extensions are the other disc systems' too.
        assertEquals(Systems.PS2, Systems.platformForFolder("ps2"))
        assertEquals(Systems.PS2, Systems.platformForFolder("PlayStation 2"))
        assertEquals(Systems.WII, Systems.platformForFolder("wii"))
        assertEquals(Systems.WII, Systems.platformForFolder("Nintendo-Wii"))
        assertEquals(Systems.PS2, Systems.platformForCore("pcsx2"))
        assertEquals(Systems.PS2, Systems.platformForCore("play"))
        // The Wii's socket has a key of its own; RetroArch gets Dolphin.
        assertEquals(Systems.WII, Systems.platformForCore("dolphin_wii"))
        assertTrue(Systems.discFile("iso", Systems.PS2) && Systems.discFile("chd", Systems.PS2))
        assertTrue(Systems.discFile("wbfs", Systems.WII) && Systems.discFile("iso", Systems.WII) && Systems.discFile("wad", Systems.WII))
        assertFalse(Systems.discFile("wbfs", null) || Systems.discFile("wbfs", Systems.GC) || Systems.discFile("zso", Systems.PSP))
        assertFalse(Systems.discFile("bin", Systems.PS2))
        assertTrue(Systems.FOLDER_SYSTEMS.containsAll(listOf(Systems.PS2, Systems.WII)))
        assertFalse(Systems.PS2 in Systems.NO_RETROARCH || Systems.WII in Systems.NO_RETROARCH)
        // A disc image counts only in its system's folder; there a .bin is a track.
        assertTrue(Systems.discFile("chd", Systems.PSX))
        assertFalse(Systems.discFile("chd", null))
        assertFalse(Systems.discFile("bin", Systems.PSX))
        assertTrue(Systems.discFile("bin", null))
        assertTrue(Systems.discFile("gba", null))
        // A playlist stands for its discs, never for a sequel.
        assertEquals(setOf("FF7 (USA).m3u", "FF7 2 (USA).chd", "Other.cue"),
            Systems.withoutPlaylistDiscs(listOf("FF7 (USA).m3u", "FF7 (USA) (Disc 1).chd", "FF7 (USA) (Disc 2).CHD",
                "FF7 2 (USA).chd", "Other.cue")))
        // Without a playlist a game on several discs is its first disc
        // alone; another form of it, or another game, is its own cart.
        assertEquals(setOf("A (Disc 1).cue"),
            Systems.withoutPlaylistDiscs(listOf("A (Disc 1).cue", "A (Disc 2).cue")))
        assertEquals(setOf("Valkyrie Profile (USA) (Disc 1).chd", "Valkyrie Profile (USA) (Disc 1).cue",
            "Valkyrie Profile 2 (USA).chd", "B (Europe) (Disc 2 of 3).chd", "Solo [Disk 3].chd"),
            Systems.withoutPlaylistDiscs(listOf("Valkyrie Profile (USA) (Disc 2).chd",
                "Valkyrie Profile (USA) (Disc 1).chd", "Valkyrie Profile (USA) (Disc 1).cue",
                "Valkyrie Profile 2 (USA).chd", "B (Europe) (Disc 3 of 3).chd", "B (Europe) (Disc 2 of 3).chd",
                "Solo [Disk 3].chd")))
        assertEquals("valkyrie profile (usa).chd" to 2, Systems.discOf("Valkyrie Profile (USA) (Disc 2).CHD"))
        assertEquals("game (usa) (rev 1).cue" to 1, Systems.discOf("Game (USA) (CD1) (Rev 1).cue"))
        assertEquals(null, Systems.discOf("Disc Station (Japan).chd"))
    }

    @Test fun aSwitchGamesUpdatesAndAddOnsAreNoCarts() {
        val game = "Super Mario 3D World + Bowser's Fury [010028600EBDA000][v0].nsp"
        assertFalse(Systems.switchExtra(game))
        assertTrue(Systems.switchExtra("Super Mario 3D World + Bowser's Fury [010028600EBDA800][v65536].nsp"))
        assertTrue(Systems.switchExtra("Some Game [0100ABCD12345001][v0] (DLC).nsp"))
        assertTrue(Systems.switchExtra("Some Game [0100ABCD12346001].nsz"))
        assertTrue(Systems.switchExtra("Some Game (UPD) [v131072].nsp"))
        assertTrue(Systems.switchExtra("Some Game [Update 1.0.2].nsp"))
        assertTrue(Systems.switchExtra("Some Game [v196608].nsp"))
        // A card's dump, a plain name, and other systems' files are games.
        assertFalse(Systems.switchExtra("Some Game [v196608].xci"))
        assertFalse(Systems.switchExtra("Paper Mario - The Thousand-Year Door.nsp"))
        assertFalse(Systems.switchExtra("Updated Classics (USA).nsp"))
        assertFalse(Systems.switchExtra("Game (Update) (USA).gba"))
    }

    @Test fun ofASwitchGamesFilesTheGameIsTheCart() {
        val gb = 1L shl 30
        // Odyssey's update, named as nothing D-Slot knew, and the game
        // named as an update: the game, by its size, is the cart.
        val files = listOf(
            "Super Mario Odyssey (Update v1.3.0).nsp" to 600L * (1 shl 20),
            "Super Mario Odyssey [v196608].nsp" to 5 * gb,
            "Super Mario Odyssey 1.3.0.nsp" to 580L * (1 shl 20),
            "Pikmin 4 [0100B7C00933A000][v0].nsp" to 8 * gb,
            "Pikmin 4 [0100B7C00933A800][v262144].nsp" to gb,
            "Celeste.nsp" to gb,
            "Some Game [0100ABCD12345001] (DLC).nsp" to gb,
            "Pokemon Emerald (USA).gba" to (16L shl 20),
        )
        val kept = Systems.switchCarts(files).map { files[it].first }.toSet()
        assertEquals(setOf("Super Mario Odyssey [v196608].nsp", "Pikmin 4 [0100B7C00933A000][v0].nsp",
            "Celeste.nsp", "Pokemon Emerald (USA).gba"), kept)
        // With no sizes, the names decide.
        val unsized = listOf("Pikmin 4 [0100B7C00933A800][v262144].nsp" to -1L, "Pikmin 4 [0100B7C00933A000][v0].nsp" to -1L)
        assertEquals(setOf(1), Systems.switchCarts(unsized))
        assertEquals(Systems.switchGameKey("Super Mario Odyssey [0100000000010000][v0].nsp"),
            Systems.switchGameKey("Super Mario Odyssey (UPD) v1.3.0.nsz"))
    }

    @Test fun ourOwnFoldersAreNeverSkippedByTheScan() {
        // RomLibrary skips ES-DE folders of systems slot. does not run
        // (gamegear, ngp, wonderswan...): a system joining the table must
        // leave that list, or its carts are never found.
        for (row in Systems.TABLE) for (folder in row.folders) {
            assertFalse("${row.platform} $folder", folder in RomLibrary.OTHER_SYSTEM_DIRECTORIES)
            assertFalse("${row.platform} $folder", folder in RomLibrary.IGNORED_DIRECTORIES)
        }
    }

    @Test fun theTableKeepsTheSixSystemsAsTheyWere() {
        assertEquals(setOf("gba", "gb", "gbc", "nes", "fc", "unf", "unif", "sfc", "smc", "md", "gen", "smd", "bin",
            "sms", "gg", "ngp", "ngc", "ngpc", "ws", "wsc", "lnx", "lyx", "min", "p8", "png", "neo", "pce", "sgx",
            "nds", "3ds", "cci", "cxi", "z3ds", "cue", "chd", "pbp", "m3u", "iso", "z64", "n64", "v64", "cso", "gdi", "cdi", "rvz", "gcz", "ciso", "gcm", "nsp", "xci", "nsz", "xcz", "nro", "nup",
            "zso", "wbfs", "wad", "wia"),
            Systems.ROM_EXTENSIONS)
        assertEquals(setOf("NES", "SNES", "MD", "SMS", "GG", "NGP", "WS", "LYNX", "POKEMINI", "PICO8", "NEOGEO", "PCE",
            "NDS", "N3DS", "PSX", "N64", "PSP", "DC", "GC", "SWITCH", "PS2", "WII"), Systems.HOME_PLATFORMS)
        assertEquals("GBA", Systems.platformFor("GBA"))
        assertEquals("GBC", Systems.platformFor("gbc"))
        assertEquals("MD", Systems.platformFor("bin"))
        assertEquals(mapOf("GB" to 4, "GBA" to 5, "GBC" to 6, "NES" to 7, "SNES" to 3, "MD" to 1,
            "SMS" to 11, "GG" to 15, "NGP" to 14, "WS" to 53, "LYNX" to 13, "POKEMINI" to 24, "PICO8" to null,
            "NEOGEO" to 27, "PCE" to 8, "NDS" to 18, "N3DS" to 62, "PSX" to 12, "N64" to 2, "PSP" to 41, "DC" to 40, "GC" to 16, "SWITCH" to null, "PS2" to 21, "WII" to 19),
            Systems.PLATFORMS.associateWith { Systems.retroAchievementsId(it) })
        assertEquals(mapOf("GB" to null, "GBA" to null, "GBC" to null, "NES" to 3, "SNES" to 4, "MD" to 1,
            "SMS" to 2, "GG" to 21, "NGP" to 25, "WS" to 45, "LYNX" to 28, "POKEMINI" to 211, "PICO8" to 234,
            "NEOGEO" to 142, "PCE" to 31, "NDS" to 15, "N3DS" to 17, "PSX" to 57, "N64" to 14, "PSP" to 61, "DC" to 23, "GC" to 13, "SWITCH" to 225, "PS2" to 58, "WII" to 16),
            Systems.PLATFORMS.associateWith { HomeCartLabels.systemId(it) })
        assertEquals("MD", Romm.platformOf("Sega-Mega-Drive"))
        assertEquals("GG", Romm.platformOf("gamegear"))
        assertEquals("SMS", Systems.platformFor("SMS"))
        assertEquals(listOf("genesis_plus_gx", "gearsystem"), Systems.row("GG")!!.cores)
        assertEquals("Gearsystem", Systems.coreFolder("gearsystem", "sms"))
        assertEquals("Genesis Plus GX", Systems.coreFolder("", "gg"))
        assertEquals("PSX", Romm.platformOf("psx"))
        assertEquals("PS2", Romm.platformOf("ps2"))
        assertEquals("WII", Romm.platformOf("wii"))
        assertEquals(null, Romm.platformOf("ps3"))
        assertEquals("NGP", Romm.platformOf("neo-geo-pocket-color"))
        assertEquals("WS", Romm.platformOf("wonderswan-color"))
        assertEquals("NGP", Systems.platformFor("ngc"))
        assertEquals("WS", Systems.platformFor("WSC"))
        assertEquals("Beetle NeoPop", Systems.coreFolder("", "ngp"))
        assertEquals("RACE", Systems.coreFolder("race", "ngc"))
        assertEquals("Beetle WonderSwan", Systems.coreFolder("", "wsc"))
        assertEquals("LYNX", Romm.platformOf("lynx"))
        assertEquals("POKEMINI", Romm.platformOf("pokemon-mini"))
        assertEquals("LYNX", Systems.platformFor("LNX"))
        assertEquals("POKEMINI", Systems.platformFor("min"))
        assertEquals("Handy", Systems.coreFolder("", "lnx"))
        assertEquals("Beetle Lynx", Systems.coreFolder("mednafen_lynx", "lyx"))
        assertEquals("PokeMini", Systems.coreFolder("", "min"))
        assertEquals("PokeDaisy", Systems.coreFolder("pokedaisy", "gba"))
        assertEquals("PokeDaisy", Systems.coreFolder("pokedaisy", "gbc"))
        assertEquals("Snes9x", Systems.coreFolder("pokedaisy", "sfc"))
        assertEquals("pokedaisy", Systems.keyForFolder("PokeDaisy"))
        assertEquals("mGBA", Systems.saveFolder("PokeDaisy"))
        assertEquals("Gambatte", Systems.saveFolder("Gambatte"))
        assertEquals(listOf("atarilynx", "lynx"), Romm.folderNames("lynx", "LYNX"))
        assertEquals(listOf("ngpc", "ngp"), Romm.folderNames("neo-geo-pocket-color", "NGP"))
        assertEquals(listOf("ngp", "ngpc"), Romm.folderNames("neo-geo-pocket", "NGP"))
        assertEquals(listOf("wonderswancolor", "wonderswan"), Romm.folderNames("wonderswan-color", "WS"))
        assertEquals(listOf("famicom", "nes"), Romm.folderNames("famicom", "NES"))
        assertEquals(listOf("sfc", "snes"), Romm.folderNames("sfam", "SNES"))
        assertEquals(listOf("nes", "famicom"), Romm.folderNames("nes", "NES"))
        assertEquals(listOf("snes", "sfc", "snesna"), Romm.folderNames("snes", "SNES"))
        assertEquals(listOf("megadrive", "genesis", "megadrivejp"), Romm.folderNames("genesis", "MD"))
        assertEquals(listOf("gb"), Romm.folderNames("gb", "GB"))
        // SuperGrafx games in their own folder, PC Engine's in the shelf's.
        assertEquals(listOf("supergrafx"), Romm.folderNames("supergrafx", Systems.PCE))
        assertEquals("pcengine", Romm.folderNames("tg16", Systems.PCE).first())
        assertEquals(Systems.PICO8, Systems.platformForRommSlug("pico8"))
        assertEquals(Systems.PICO8, Systems.platformForRommSlug("pico"))
    }

    @Test
    fun aHuCardInASuperGrafxFolderIsASuperGrafxGame() {
        assertEquals("sgx", RomLibrary.superGrafxCart("pce", superGrafx = true))
        assertEquals("pce", RomLibrary.superGrafxCart("pce", superGrafx = false))
        assertEquals("sgx", RomLibrary.superGrafxCart("sgx", superGrafx = false))
        assertEquals("gba", RomLibrary.superGrafxCart("gba", superGrafx = true))
        assertEquals("Beetle PCE", Systems.coreFolder("mednafen_pce", "pce"))
    }

    @org.junit.Test
    fun the_3_0_boards_show_a_battery_where_the_cart_had_one() {
        // WonderSwan: SRAM in the footer's save type, EEPROM none.
        fun ws(type: Int) = ByteArray(0x20000).also { it[it.size - 5] = type.toByte() }
        assertTrue(Systems.wsBattery(java.io.ByteArrayInputStream(ws(0x01))))
        assertTrue(Systems.wsBattery(java.io.ByteArrayInputStream(ws(0x04))))
        assertFalse(Systems.wsBattery(java.io.ByteArrayInputStream(ws(0x10))))
        assertFalse(Systems.wsBattery(java.io.ByteArrayInputStream(ws(0x00))))
        // Master System / Game Gear: the known battery games.
        val header = ByteArray(0x8000)
        assertTrue(Systems.homeHeader("gg", header, "Sylvan Tale (Japan).gg").battery)
        assertTrue(Systems.homeHeader("sms", header, "Phantasy Star (USA, Europe).sms").battery)
        assertFalse(Systems.homeHeader("gg", header, "Columns (USA, Europe, Brazil) (En).gg").battery)
    }
}
