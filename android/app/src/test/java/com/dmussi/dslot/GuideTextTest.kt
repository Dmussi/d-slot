package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideTextTest {
    private val faq = """
POKEMON EMERALD WALKTHROUGH
===========================

This is a guide that was written
for the game and wraps at
eighty columns.

=================================================
1. WALKTHROUGH                            [WLK01]
=================================================

  Item        Price
  Potion      300

- First bullet item
- Second bullet item
""".trimIndent()

    @Test fun aTextGuideIsReflowedWithItsArtKept() {
        val page = GuideText.txt(faq)
        assertEquals(listOf("POKEMON EMERALD WALKTHROUGH", "1. WALKTHROUGH  [WLK01]"), page.headings.map { it.title })
        assertTrue(page.body.contains("<p>This is a guide that was written for the game and wraps at eighty columns.</p>"))
        assertTrue(page.body.contains("<pre>  Item        Price\n  Potion      300</pre>"))
        assertTrue(page.body.contains("First bullet item<br>- Second bullet item"))
    }

    @Test fun anHtmlGuideKeepsItsHeadings() {
        val page = GuideText.html("<h2 class=x>Intro &amp; <b>start</b></h2><p>a</p><h3 id=keep>Next</h3>")
        assertEquals(listOf("Intro & start", "Next"), page.headings.map { it.title })
        assertTrue(page.body.contains("<a id=\"h1\"></a><h3 id=keep>"))
    }

    @Test fun aGamesGuidesAreKept() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val store = GuideStore(dir)
        val guide = store.add("FAQ", "https://x/faqs/1", "txt", "hello", 1000)
        store.position(guide.id, 0.5f)
        store.save()
        val again = GuideStore(dir)
        assertEquals(0.5f, again.list().single().position)
        assertEquals("hello", again.file(again.list().single()).readText())
        again.add("FAQ 2", "https://x/faqs/1", "txt", "bye", 2000)
        assertEquals(listOf("FAQ 2"), again.list().map { it.title })
        again.remove(again.list().single().id)
        assertTrue(GuideStore(dir).isEmpty())
    }
}
