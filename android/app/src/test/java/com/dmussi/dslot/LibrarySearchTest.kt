package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The menu's Search over the whole library. */
class LibrarySearchTest {
    private val index = """
        0	Game Boy Advance	Pokémon Emerald (USA)	content://roms/gba/emerald.gba
        0	Game Boy Advance	The Legend of Zelda - The Minish Cap	content://roms/gba/minish.gba
        4	Super Nintendo	The Legend of Zelda - A Link to the Past	content://roms/snes/alttp.sfc
        3	NES	Zelda II - The Adventure of Link	content://roms/nes/zelda2.nes
        2	Game Boy	Pokémon Red	content://roms/gb/red.gb
        2	Game Boy	Pokémon Red	content://roms/gb/red.gb
        broken line
        x	NES	Bad rack	content://roms/nes/bad.nes
    """.trimIndent()
    private val entries = LibrarySearch.parse(index)
    private fun titles(query: String) = LibrarySearch.search(entries, query).map { it.title }

    @Test fun parseKeepsEachRomOnceAndSkipsBadLines() {
        assertEquals(5, entries.size)
        assertEquals(LibrarySearch.Entry(0, "Game Boy Advance", "Pokémon Emerald (USA)",
            "content://roms/gba/emerald.gba"), entries[0])
        assertEquals(emptyList<LibrarySearch.Entry>(), LibrarySearch.parse(null))
    }

    @Test fun caseAndAccentsDontMatter() {
        assertEquals(listOf("Pokémon Emerald (USA)", "Pokémon Red"), titles("POKEMON"))
        assertEquals(listOf("Pokémon Red"), titles("pokémon red"))
        assertEquals("strasse", LibrarySearch.normalize("Straße"))
    }

    @Test fun wordsInAnyOrder() {
        assertEquals(listOf("The Legend of Zelda - A Link to the Past"), titles("past zelda"))
        assertEquals(listOf("The Legend of Zelda - A Link to the Past", "Zelda II - The Adventure of Link"),
            titles("link zelda"))
    }

    @Test fun wordStartsComeFirst() {
        // "ink" is only inside "Link" and "Minish": after any title where a word starts with it.
        val results = titles("min")
        assertEquals("The Legend of Zelda - The Minish Cap", results.first())
        assertTrue(titles("ink").containsAll(listOf("The Legend of Zelda - A Link to the Past")))
    }

    @Test fun emptyQueryAndNoMatch() {
        assertEquals(emptyList<String>(), titles("   "))
        assertEquals(emptyList<String>(), titles("metroid"))
    }

    @Test fun exactTitleBeatsLongerTitlesEvenWithAccentsAndPunctuation() {
        val games = listOf("A Zelda Adventure", "Zelda II", "Zélda!").map {
            LibrarySearch.Entry(0, "NES", it, it)
        }
        assertEquals("Zélda!", LibrarySearch.search(games, "zelda", 1).single().title)
    }

    @Test fun resultsAreCapped() {
        val many = (1..80).map { LibrarySearch.Entry(0, "GBA", "Game $it", "u$it") }
        assertEquals(LibrarySearch.MAX_RESULTS, LibrarySearch.search(many, "game").size)
    }

    @Test fun rowsNameTheSystem() {
        assertEquals("Pokémon Red  ·  Game Boy", LibrarySearch.row(entries[4]))
    }
}
