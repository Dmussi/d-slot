package com.dmussi.dslot

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.Base64

/**
 * The Guide's saved guides and their reader pages (D-Slot), with no Android
 * in it: GuideActivity shows what this builds.
 *
 * A game's guides live in Guides/<game key>/: guides.json lists them, each
 * one's text or page beside it (<id>.txt, <id>.html). A plain-text guide
 * (GameFAQs' classic FAQs) is reflowed to the screen's width, its ASCII art
 * and tables kept as they are, and its sections found for the contents; an
 * HTML guide keeps its own headings.
 */
internal object GuideText {
    data class Heading(val id: String, val title: String, val level: Int)
    data class Page(val body: String, val headings: List<Heading>)

    fun escape(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private val SEPARATOR = Regex("""^\s*([=\-*~#_+.])\1{9,}\s*$""")
    private val UNDERLINE = Regex("""^\s*([=\-*~#])\1{2,}\s*$""")
    private val CODE = Regex("""\[[A-Za-z0-9.]{2,10}]\s*$""")
    private val NUMBERED = Regex("""^\s*(\d{1,2}(\.\d{1,2})*\.?|[IVX]{1,5}\.)\s+\S.*$""")
    private val ART = Regex(""" {3,}|\t|[|+]-{2,}|-{2,}[|+]|[|#]{2,}|^\s*\|""")
    private val BULLET = Regex("""^\s*([-*•o]|\d{1,2}[.)])\s+""")

    private fun isSeparator(line: String) = SEPARATOR.matches(line)

    /** A section title: underlined, a GameFAQs section code, numbered, or
     *  in capitals, standing alone between blank or separator lines. */
    private fun isHeading(line: String, before: String?, after: String?): Boolean {
        val t = line.trim()
        if (t.length !in 3..70 || isSeparator(line)) return false
        val alone = (before == null || before.isBlank() || isSeparator(before)) &&
            (after == null || after.isBlank() || isSeparator(after) || UNDERLINE.matches(after))
        if (!alone) return false
        if (after != null && UNDERLINE.matches(after)) return true
        if (CODE.containsMatchIn(t)) return true
        val letters = t.count { it.isLetter() }
        if (letters < 3) return false
        if (t.length <= 50 && t.none { it.isLowerCase() }) return true
        return NUMBERED.matches(t) && t.length <= 50 && !t.endsWith(".")
    }

    /** A plain-text guide as a reader page: prose joined into paragraphs
     *  that fit the screen, art and tables kept line for line. */
    fun txt(text: String): Page {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n').map { it.trimEnd() }
        val out = StringBuilder()
        val headings = ArrayList<Heading>()
        val block = ArrayList<String>()

        fun flush() {
            if (block.isEmpty()) return
            // Prose: no runs of spaces, tabs or box lines in any of its lines.
            val prose = block.none { ART.containsMatchIn(it.trim()) }
            if (prose) {
                out.append("<p>")
                block.forEachIndexed { i, line ->
                    if (i > 0) out.append(if (BULLET.containsMatchIn(line)) "<br>" else " ")
                    out.append(escape(line.trim()))
                }
                out.append("</p>\n")
            } else {
                out.append("<pre>").append(escape(block.joinToString("\n"))).append("</pre>\n")
            }
            block.clear()
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val before = lines.getOrNull(i - 1)
            val after = lines.getOrNull(i + 1)
            when {
                line.isBlank() -> flush()
                isSeparator(line) -> { flush(); out.append("<hr>\n") }
                block.isEmpty() && isHeading(line, before, after) -> {
                    val id = "s${headings.size}"
                    val title = line.trim()
                    headings += Heading(id, title.replace(Regex("""\s{2,}"""), "  "), 3)
                    out.append("<h3 id=\"").append(id).append("\">").append(escape(title)).append("</h3>\n")
                    if (after != null && UNDERLINE.matches(after) && !isSeparator(after)) i++
                }
                else -> block += line
            }
            i++
        }
        flush()
        return Page(out.toString(), headings)
    }

    private val HEADING = Regex("""<h([1-4])(\s[^>]*)?>(.*?)</h\1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TAG = Regex("""<[^>]+>""")
    private val ID_ATTR = Regex("""\sid\s*=""", RegexOption.IGNORE_CASE)

    /** An HTML guide as a reader page: its h1 to h4 are the contents. */
    fun html(body: String): Page {
        val headings = ArrayList<Heading>()
        val marked = HEADING.replace(body) { match ->
            val level = match.groupValues[1].toInt()
            val attrs = match.groupValues[2]
            val inner = match.groupValues[3]
            val title = TAG.replace(inner, "").replace("&amp;", "&").replace("&nbsp;", " ")
                .replace(Regex("""\s+"""), " ").trim()
            if (title.isEmpty()) return@replace match.value
            val id = "h${headings.size}"
            headings += Heading(id, title, level)
            // A heading with an id of its own gets ours in a marker before it.
            if (ID_ATTR.containsMatchIn(attrs)) "<a id=\"$id\"></a>${match.value}"
            else "<h$level id=\"$id\"$attrs>$inner</h$level>"
        }
        return Page(marked, headings)
    }

    /** The reader's whole page: dark, readable, images within the screen,
     *  back at [position] (0 top, 1 end) once laid out. A saved guide comes
     *  from any website, so only D-Slot's own script runs (its nonce, new for
     *  every page): the guide's scripts, handlers and javascript: links don't. */
    fun document(page: Page, title: String, position: Float, nonce: String = nonce()): String = """<!DOCTYPE html>
<html><head><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src https: http: data:; style-src 'unsafe-inline'; script-src 'nonce-$nonce'; base-uri 'none'; form-action 'none'">
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
html,body{background:#17161a;color:#ece9e2;margin:0}
body{font-family:sans-serif;font-size:1em;line-height:1.55;padding:10px 14px 45vh;overflow-wrap:anywhere}
.g,.g *{background:transparent!important;color:#ece9e2!important;max-width:100%}
.g a,.g a *{color:#d2bc86!important}
.g h1,.g h2,.g h3,.g h4{color:#d2bc86!important;line-height:1.25;margin:1.2em 0 .5em}
.g img{height:auto!important}
.g pre{font-family:monospace;font-size:.82em;line-height:1.3;white-space:pre;overflow-x:auto;background:#1f1e23!important;padding:6px 8px;border-radius:4px}
.g table{display:block;overflow-x:auto;border-collapse:collapse}
.g td,.g th{border:1px solid #3a3940;padding:3px 5px}
.g hr{border:0;border-top:1px solid #3a3940}
.t{color:#aeabb4;font-size:.85em;margin:0 0 1em}
</style></head><body><p class="t">${escape(title)}</p><div class="g">
${page.body}
</div><script nonce="$nonce">
var P=${position.coerceIn(0f, 1f)};
function room(){return document.documentElement.scrollHeight-window.innerHeight;}
function back(){var h=room();if(h>0)window.scrollTo(0,P*h);}
window.addEventListener('load',function(){back();setTimeout(back,350);});
var t=0;window.addEventListener('scroll',function(){if(t)return;t=setTimeout(function(){t=0;var h=room();
if(window.Guide)Guide.position(h>0?window.scrollY/h:0);},300);});
function go(id){var e=document.getElementById(id);if(e)e.scrollIntoView();}
</script></body></html>"""

    private val random = SecureRandom()
    private fun nonce(): String = ByteArray(16).also(random::nextBytes).let(Base64.getEncoder()::encodeToString)

    /** A link to a web page as the reader shows a shortcut guide. */
    fun isWebAddress(text: String): Boolean =
        Regex("""^https?://[^\s/$.?#][^\s]*$""", RegexOption.IGNORE_CASE).matches(text.trim())
}

/** One game's saved guides, in Guides/<game key>/. */
internal class GuideStore(private val dir: File) {
    // Used from the UI thread and the Guide's file thread: each call whole.
    /** [kind]: "txt" or "html" (saved, read offline), "link" (a page read
     *  on the web, a shortcut), "mht" (an offline copy from before). */
    data class Guide(val id: String, val title: String, val source: String, val kind: String,
                     val position: Float, val opened: Long) {
        val saved: Boolean get() = kind == "txt" || kind == "html" || kind == "mht"
    }

    private val index = File(dir, "guides.json")
    private var guides: MutableList<Guide> = read()

    private fun read(): MutableList<Guide> = try {
        val array = JSONArray(index.readText())
        (0 until array.length()).mapNotNull { array.optJSONObject(it) }.map {
            Guide(it.optString("id"), it.optString("title"), it.optString("source"), it.optString("kind"),
                it.optDouble("position", 0.0).toFloat(), it.optLong("opened"))
        }.filter { it.id.isNotBlank() }.toMutableList()
    } catch (_: Exception) { ArrayList() }

    private fun write() {
        dir.mkdirs()
        val array = JSONArray()
        for (g in guides) array.put(JSONObject().put("id", g.id).put("title", g.title).put("source", g.source)
            .put("kind", g.kind).put("position", g.position.toDouble()).put("opened", g.opened))
        val temp = File(dir, "guides.json.part")
        temp.writeText(array.toString())
        if (!temp.renameTo(index)) { index.writeText(array.toString()); temp.delete() }
    }

    /** Last read first. */
    @Synchronized
    fun list(): List<Guide> = guides.sortedByDescending { it.opened }

    @Synchronized
    fun isEmpty() = guides.isEmpty()

    @Synchronized
    fun get(id: String): Guide? = guides.firstOrNull { it.id == id }

    fun file(guide: Guide): File = File(dir, "${guide.id}.${guide.kind}")

    /** Saves a guide ([content] its text or page; null for a link). */
    @Synchronized
    fun add(title: String, source: String, kind: String, content: String?, now: Long): Guide {
        // The same page saved again replaces the old copy.
        guides.firstOrNull { it.source == source && it.kind == kind }?.let { remove(it.id) }
        val id = "g" + java.lang.Long.toString(now, 36) + (guides.size)
        val guide = Guide(id, title.ifBlank { source }, source, kind, 0f, now)
        dir.mkdirs()
        if (content != null) file(guide).writeText(content)
        guides.add(guide)
        write()
        return guide
    }

    /** A file kept from before (the offline copy of 1.x guides). */
    @Synchronized
    fun adopt(title: String, source: String, kind: String, from: File, now: Long): Guide? {
        val id = "g" + java.lang.Long.toString(now, 36) + "m"
        val guide = Guide(id, title, source, kind, 0f, now)
        dir.mkdirs()
        if (!from.renameTo(file(guide))) return null
        guides.add(guide)
        write()
        return guide
    }

    @Synchronized
    fun remove(id: String) {
        val guide = get(id) ?: return
        file(guide).delete()
        guides.remove(guide)
        write()
    }

    /** The reading place, kept in memory until [save]. */
    @Synchronized
    fun position(id: String, position: Float) {
        val at = guides.indexOfFirst { it.id == id }
        if (at >= 0) guides[at] = guides[at].copy(position = position.coerceIn(0f, 1f))
    }

    @Synchronized
    fun opened(id: String, now: Long) {
        val at = guides.indexOfFirst { it.id == id }
        if (at >= 0) { guides[at] = guides[at].copy(opened = now); write() }
    }

    @Synchronized
    fun save() { if (guides.isNotEmpty() || index.isFile) write() }
}
