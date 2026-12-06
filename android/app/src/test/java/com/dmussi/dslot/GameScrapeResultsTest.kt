package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameScrapeResultsTest {
    @Test fun aTitleBecomesASearch() {
        assertEquals("Paper Mario", GameScrapeResults.query("Paper Mario (USA)"))
        assertEquals("Legend of Zelda, The - Ocarina of Time",
            GameScrapeResults.query("Legend of Zelda, The - Ocarina of Time (USA) (Rev 2) [!].z64"))
    }

    @Test fun readsTheGamesFound() {
        val found = GameScrapeResults.parse("""{"response":{"jeux":[
            {"id":"2168","noms":[{"region":"jp","text":"Mario Story"},{"region":"us","text":"Paper Mario"}],
             "systeme":{"id":"14","text":"Nintendo 64"},"dates":[{"region":"us","text":"2001-02-05"}],
             "medias":[{"type":"support-texture","region":"us","url":"https://x/label"}]},
            {"id":"9","noms":[{"region":"eu","text":"Paper Mario 2"}]}
        ]}}""")
        assertEquals(2, found.size)
        assertEquals("Paper Mario · 2001 · Nintendo 64", found[0].row())
        assertEquals("2168", found[0].id)
        assertEquals("Paper Mario 2", found[1].row())
        assertTrue(GameScrapeResults.parse("""{"response":{"jeux":[{}]}}""").isEmpty())
    }
}
