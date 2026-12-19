package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SecondScreenTest {
    @Test fun detailsSkipRepeatedTitlesAndStudios() {
        val info = SecondScreenArt.Info("Race", "1998", "Studio", "Studio", "Racing", "2", "Summary")
        assertEquals("1998 · Racing\nPlayers: 2\nDeveloper: Studio", SecondScreen.detailLines(info, "RACE"))
        assertEquals("Race\n1998 · Racing\nPlayers: 2\nDeveloper: Studio\nPublisher: Games",
            SecondScreen.detailLines(info.copy(publisher = "Games"), "Other"))
    }

    @Test fun readsTheShelfSelection() {
        assertEquals(SecondScreen.Selection("Game Boy Advance", "Zelda", "content://a/b"),
            SecondScreen.Selection.parse("Game Boy Advance\tZelda\tcontent://a/b"))
    }

    @Test fun theShelfKeyComesLast() {
        assertEquals(SecondScreen.Selection("Nintendo DS", "Mario Kart DS", "content://a/b", "NDS"),
            SecondScreen.Selection.parse("Nintendo DS\tMario Kart DS\tcontent://a/b\tNDS"))
    }

    @Test fun readsAMenuRowOverTheShelfsGame() {
        val menu = SecondScreen.MenuSelection.parse(
            "@menu\tSettings\tTheme\tLight or dark.\tNintendo DS\tMario Kart DS\tcontent://a/b\tNDS")
        assertEquals(SecondScreen.Card("Theme", "Settings", "Light or dark."), menu?.card)
        assertEquals(SecondScreen.Selection("Nintendo DS", "Mario Kart DS", "content://a/b", "NDS"), menu?.behind)
        // No game on the shelf: the card alone.
        assertNull(SecondScreen.MenuSelection.parse("@menu\tMenu\tSearch\tFind a game.")?.behind)
        assertNull(SecondScreen.MenuSelection.parse("Game Boy Advance\tZelda\tcontent://a/b"))
    }

    @Test fun swipesWrapAroundThePages() {
        assertEquals(SecondScreen.Page.SCREENSHOT, SecondScreen.Page.BOX.next(1))
        assertEquals(SecondScreen.Page.GUIDE, SecondScreen.Page.BOX.next(-1))
    }

    @Test fun libretroNamesFollowTheFile() {
        assertEquals("Fire Emblem (USA)", SecondScreenArt.gameName("file:///roms/gba/Fire%20Emblem%20(USA).gba"))
        assertEquals("Sonic _ Knuckles (USA)", SecondScreenArt.libretroFile("Sonic & Knuckles (USA)"))
        assertEquals("https://thumbnails.libretro.com/Nintendo%20-%20Game%20Boy%20Advance/Named_Boxarts/Fire%20Emblem%20%28USA%29.png",
            SecondScreenArt.libretroUrl("Nintendo - Game Boy Advance", SecondScreenArt.Kind.BOX, "Fire Emblem (USA)"))
    }

    @Test fun guidesAreFiledAndSearchedByTheGamesName() {
        assertEquals("fireemblem", GuideActivity.keyOf("Fire Emblem (USA) [!]"))
        assertEquals("Fire Emblem", GuideActivity.searchName("Fire Emblem (USA) [!]"))
        assertEquals("The Legend of Zelda A Link to the Past",
            GuideActivity.searchName("Legend of Zelda, The - A Link to the Past (USA)"))
        assertEquals("Pokemon Emerald Version", GuideActivity.searchName("Pokemon - Emerald_Version (USA, Europe)"))
        assertEquals("https://duckduckgo.com/?q=%5C+Fire+Emblem+Game+Boy+Advance+guides+site%3Agamefaqs.gamespot.com",
            GuideActivity.gameFaqsPage("Fire Emblem (USA)", "Game Boy Advance"))
        assertEquals("https://duckduckgo.com/?q=Fire+Emblem+walkthrough+guide",
            GuideActivity.webSearch("Fire Emblem (USA)", ""))
    }

    @Test fun nothingSelectedMeansNoCart() {
        assertNull(SecondScreen.Selection.parse(null))
        assertNull(SecondScreen.Selection.parse("Game Boy\tTetris"))
        assertNull(SecondScreen.Selection.parse("Game Boy\tTetris\t "))
    }
}
