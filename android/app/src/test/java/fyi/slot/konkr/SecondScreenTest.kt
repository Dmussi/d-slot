package fyi.slot.konkr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SecondScreenTest {
    @Test fun readsTheShelfSelection() {
        assertEquals(SecondScreen.Selection("Game Boy Advance", "Zelda", "content://a/b"),
            SecondScreen.Selection.parse("Game Boy Advance\tZelda\tcontent://a/b"))
    }

    @Test fun nothingSelectedMeansNoCart() {
        assertNull(SecondScreen.Selection.parse(null))
        assertNull(SecondScreen.Selection.parse("Game Boy\tTetris"))
        assertNull(SecondScreen.Selection.parse("Game Boy\tTetris\t "))
    }
}
