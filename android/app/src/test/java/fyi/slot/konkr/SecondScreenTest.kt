package fyi.slot.konkr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SecondScreenTest {
    @Test fun readsTheShelfSelection() {
        assertEquals(SecondScreen.Selection("Game Boy Advance", "Zelda", "content://a/b"),
            SecondScreen.Selection.parse("Game Boy Advance\tZelda\tcontent://a/b"))
    }

    @Test fun theShelfKeyComesLast() {
        assertEquals(SecondScreen.Selection("Nintendo DS", "Mario Kart DS", "content://a/b", "NDS"),
            SecondScreen.Selection.parse("Nintendo DS\tMario Kart DS\tcontent://a/b\tNDS"))
    }

    @Test fun swipesWrapAroundThePages() {
        assertEquals(SecondScreen.Page.BOX, SecondScreen.Page.LABEL.next(1))
        assertEquals(SecondScreen.Page.GUIDE, SecondScreen.Page.LABEL.next(-1))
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
        assertEquals("https://gamefaqs.gamespot.com/search?game=Fire+Emblem",
            GuideActivity.gameFaqsSearch("Fire Emblem (USA)"))
    }

    @Test fun nothingSelectedMeansNoCart() {
        assertNull(SecondScreen.Selection.parse(null))
        assertNull(SecondScreen.Selection.parse("Game Boy\tTetris"))
        assertNull(SecondScreen.Selection.parse("Game Boy\tTetris\t "))
    }
}
