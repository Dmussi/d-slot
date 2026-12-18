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

    @Test fun onlyTheReadersOwnScriptRuns() {
        val hostile = GuideText.html("""<h2>Boss</h2><img src=x onerror=alert(1)><a href="javascript:alert(2)">x</a><script>alert(3)</script>""")
        val doc = GuideText.document(hostile, "Guide", 0f, nonce = "N0nce")
        val csp = Regex("""<meta http-equiv="Content-Security-Policy" content="([^"]+)">""").find(doc)!!.groupValues[1]
        // No 'unsafe-inline' or host for scripts: handlers, javascript: and the guide's own <script> are blocked.
        assertTrue(csp.contains("default-src 'none'"))
        assertEquals("script-src 'nonce-N0nce'", csp.split("; ").single { it.startsWith("script-src") })
        // The policy comes before the guide; D-Slot's script carries the nonce, the guide's doesn't.
        assertTrue(doc.indexOf("Content-Security-Policy") < doc.indexOf("<h2"))
        assertEquals(1, Regex("""<script nonce="N0nce">""").findAll(doc).count())
        // A fresh nonce each time it's built.
        val a = GuideText.document(hostile, "Guide", 0f)
        val b = GuideText.document(hostile, "Guide", 0f)
        assertTrue(Regex("""nonce="([^"]+)"""").find(a)!!.groupValues[1] != Regex("""nonce="([^"]+)"""").find(b)!!.groupValues[1])
    }
}
