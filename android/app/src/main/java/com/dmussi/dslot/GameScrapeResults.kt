package com.dmussi.dslot

import org.json.JSONObject

/**
 * Scrape This Game (D-Slot): ScreenScraper's answer to a search by name
 * (jeuRecherche), as the rows the player picks from. No Android here.
 */
internal object GameScrapeResults {
    const val MAX = 25

    class Result(val id: String, val name: String, val year: String, val system: String, val jeu: JSONObject) {
        /** "Paper Mario · 2000 · Nintendo 64". */
        fun row(): String = listOf(name, year, system).filter { it.isNotBlank() }.joinToString(" · ")
    }

    /** A file's title as a search: no "(USA)", "[!]" or "Rev 1", no extension. */
    fun query(title: String): String =
        title.replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), " ")
            .replace(Regex("""\.[A-Za-z0-9]{2,4}$"""), "")
            .replace(Regex("""\s+"""), " ").trim()

    private fun localized(jeu: JSONObject, array: String): String {
        val list = jeu.optJSONArray(array) ?: return ""
        val all = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
        val best = listOf("wor", "us", "eu", "ss", "jp").firstNotNullOfOrNull { region ->
            all.firstOrNull { it.optString("region") == region && it.optString("text").isNotBlank() }
        } ?: all.firstOrNull { it.optString("text").isNotBlank() }
        return best?.optString("text").orEmpty()
    }

    fun parse(text: String): List<Result> {
        val jeux = JSONObject(text).optJSONObject("response")?.optJSONArray("jeux") ?: return emptyList()
        return (0 until jeux.length()).mapNotNull { i ->
            val jeu = jeux.optJSONObject(i) ?: return@mapNotNull null
            val id = jeu.optString("id")
            val name = localized(jeu, "noms")
            // No game found comes back as one empty object.
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            Result(id, name, localized(jeu, "dates").take(4),
                jeu.optJSONObject("systeme")?.optString("text").orEmpty(), jeu)
        }.take(MAX)
    }
}
