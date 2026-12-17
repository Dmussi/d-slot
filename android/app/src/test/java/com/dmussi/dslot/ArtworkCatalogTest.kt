package com.dmussi.dslot

import org.junit.Assert.*
import org.junit.Test

class ArtworkCatalogTest {
    @Test fun readsGameDbWithDifferentColumnOrders() {
        val rows = mutableListOf<ArtworkCatalog.Match>()
        ArtworkCatalog.parseTsv(sequenceOf("ID\ttitle\tcrc32\tgenre\tdeveloper\trelease_date\trelease_name",
            "Q\tRacer\t0xabc12345\tN/A\tStudio\t1998-06\tRacer (USA)"), rows::add)
        assertEquals("ABC12345", rows.single().crc)
        assertEquals("Racer (USA)", rows.single().release)
        assertEquals("1998", rows.single().info.year)
        assertEquals("", rows.single().info.genre)
    }

    @Test fun combinesDatFieldsWithoutReplacingExistingInfo() {
        val rows = mutableListOf<ArtworkCatalog.Match>()
        ArtworkCatalog.parseDat(sequenceOf("game (", " comment \"Racer (USA)\"", " genre \"Sport\"",
            " users 2", " rom ( crc 56C83C16 )", ")"), rows::add)
        val row = rows.single()
        assertEquals("56C83C16", row.crc)
        assertEquals("Sport", row.info.genre)
        assertEquals("2", row.info.players)
        val merged = ArtworkCatalog.merge(row.info, row.info.copy(genre = "Race", year = "1997"))
        assertEquals("Sport", merged.genre)
        assertEquals("1997", merged.year)
    }

    @Test fun titleAndDiscMatching() {
        assertEquals("GMSE01", ArtworkCatalog.discId("Sunshine [GMSE01]"))
        assertNull(ArtworkCatalog.discId("A normal title"))
        assertEquals("fire emblem", ArtworkCatalog.clean("Fire Emblem (USA, Australia)"))
        assertEquals("fire emblem 2", ArtworkCatalog.clean("Fire Emblem 2 (Europe) (En,Es,It)"))
        assertEquals(listOf("Game (USA)", "Game (USA, Australia)", "Game (World)", "Game"),
            SecondScreenArt.candidates("Game (USA)", "Japan", "Game (USA, Australia)"))
    }

    @Test fun readsGameTdbInPreferredLanguage() {
        val xml = """<datafile><game><id>GMSE01</id><locale lang="EN"><title>Game</title></locale>
            <locale lang="ES"><title>Juego</title><synopsis>Texto</synopsis></locale>
            <date year="2002"/><input players="1"/></game></datafile>"""
        val game = GameTdb.parse(xml.byteInputStream(), "ES").getValue("GMSE01")
        assertEquals("Juego", game.name)
        assertEquals("Texto", game.synopsis)
        assertEquals("2002", game.year)
        assertEquals("1", game.players)
    }

    @Test fun stableRetroArchIsNotANumericPlaceholder() {
        val app = AppSources.parse("""[{"id":"487343354","url":"https://buildbot.libretro.com/stable",
            "additionalSettings":{"customLinkFilterRegex":"RetroArch_aarch64.apk"}}]""").single()
        assertEquals("com.retroarch.aarch64", app.id)
        assertEquals("https://buildbot.libretro.com/stable/", app.url)
        assertEquals("https://buildbot.libretro.com/stable/1.22.2/",
            AppSources.links("""<a href="1.22.2/">release</a>""", app.url, false, false).single().first)
    }

    @Test fun incompatibleSingleApkIsNotOffered() {
        assertNull(AppSources.pickApk(listOf("test-x86_64.apk" to "x"), "", false, 0, listOf("arm64-v8a")))
    }
}
