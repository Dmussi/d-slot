package com.dmussi.dslot

import java.text.Normalizer
import java.util.Locale

/**
 * The menu's Search: every game of the library by its title, case- and
 * accent-insensitive, the words typed in any order. The library comes from
 * dslot-android (nativeSearchIndex, built when Search opens). Pure, no
 * Android: the JVM tests cover it.
 */
internal object LibrarySearch {
    /** The most results a search shows. */
    const val MAX_RESULTS = 50

    /** A game of the library: its shelf, its system's name, title and ROM. */
    data class Entry(val rack: Int, val system: String, val title: String, val uri: String) {
        internal val words: List<String> = words(title)
        internal val flat: String = words.joinToString(" ")
    }

    /** dslot-android's list: one game per line, "rack\tsystem\ttitle\turi". */
    fun parse(text: String?): List<Entry> {
        if (text.isNullOrEmpty()) return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<Entry>()
        for (line in text.split('\n')) {
            val parts = line.split('\t')
            if (parts.size != 4) continue
            val rack = parts[0].toIntOrNull() ?: continue
            if (parts[2].isBlank() || parts[3].isBlank() || !seen.add(parts[3])) continue
            out.add(Entry(rack, parts[1], parts[2], parts[3]))
        }
        return out
    }

    /** Lower case, without accents, letters and digits only. */
    fun normalize(text: String): String {
        val bare = Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)
            // Letters an accent removal doesn't split.
            .replace("ß", "ss").replace("æ", "ae").replace("œ", "oe").replace("ø", "o")
        val out = StringBuilder(bare.length)
        for (c in bare) out.append(if (c.isLetterOrDigit()) c else ' ')
        return out.toString()
    }

    fun words(text: String): List<String> = normalize(text).split(' ').filter { it.isNotEmpty() }

    /**
     * The games whose titles hold every word typed, in any order. Titles
     * matching the full query come first, then word starts, then those
     * where it is anywhere in one; then by title. At most [limit].
     */
    fun search(entries: List<Entry>, query: String, limit: Int = MAX_RESULTS): List<Entry> {
        val wanted = words(query)
        if (wanted.isEmpty()) return emptyList()
        val exact = wanted.joinToString(" ")
        val found = ArrayList<Pair<Int, Entry>>()
        for (entry in entries) {
            var rank = 0
            var all = true
            for (word in wanted) {
                when {
                    entry.words.any { it.startsWith(word) } -> {}
                    entry.flat.contains(word) -> rank = 1
                    else -> { all = false; break }
                }
            }
            if (all) found.add((if (entry.flat == exact) -1 else rank) to entry)
        }
        return found.sortedWith(compareBy<Pair<Int, Entry>> { it.first }
            .thenBy { it.second.flat }.thenBy { it.second.system })
            .take(limit).map { it.second }
    }

    /** A result's row: its title, then its system. */
    fun row(entry: Entry): String = if (entry.system.isBlank()) entry.title else "${entry.title}  ·  ${entry.system}"
}
