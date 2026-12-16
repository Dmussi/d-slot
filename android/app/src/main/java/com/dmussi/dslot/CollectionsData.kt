package com.dmussi.dslot

import org.json.JSONArray
import org.json.JSONObject

/**
 * Collections (Diego 2026-12-16, after CocoonFE): the player's own named
 * groups of games, a game in as many as they like, kept by portable name
 * (GameKeys.name) in collections.json beside Favorites. The shelf's
 * Collection rack shows the one chosen (`shown`; collections.rs reads the
 * same file). Pure; Collections.kt keeps the file and the windows.
 */
internal data class CollectionsData(val shown: String = "", val lists: List<Entry> = emptyList()) {
    data class Entry(val name: String, val games: List<String>)

    fun names(): List<String> = lists.map { it.name }
    fun of(name: String): Entry? = lists.firstOrNull { it.name.equals(name, ignoreCase = true) }
    fun holds(name: String, game: String): Boolean = of(name)?.games?.contains(game) == true

    /** A new empty collection, named as given (trimmed); unchanged when
     *  that name is blank or taken. */
    fun create(name: String): CollectionsData {
        val clean = clean(name)
        if (clean.isEmpty() || of(clean) != null) return this
        return copy(lists = lists + Entry(clean, emptyList()), shown = shown.ifEmpty { clean })
    }

    fun toggle(name: String, game: String): CollectionsData = copy(lists = lists.map {
        if (!it.name.equals(name, ignoreCase = true)) it
        else if (game in it.games) it.copy(games = it.games - game) else it.copy(games = it.games + game)
    })

    fun rename(from: String, to: String): CollectionsData {
        val clean = clean(to)
        if (clean.isEmpty() || (of(clean) != null && !clean.equals(from, ignoreCase = true))) return this
        return copy(lists = lists.map { if (it.name.equals(from, ignoreCase = true)) it.copy(name = clean) else it },
            shown = if (shown.equals(from, ignoreCase = true)) clean else shown)
    }

    fun delete(name: String): CollectionsData {
        val left = lists.filterNot { it.name.equals(name, ignoreCase = true) }
        return copy(lists = left,
            shown = if (shown.equals(name, ignoreCase = true)) left.firstOrNull()?.name.orEmpty() else shown)
    }

    fun show(name: String): CollectionsData = of(name)?.let { copy(shown = it.name) } ?: this

    fun encode(): String = JSONObject().put("shown", shown).put("lists", JSONArray().apply {
        lists.forEach { put(JSONObject().put("name", it.name).put("games", JSONArray(it.games))) }
    }).toString(2)

    companion object {
        const val FILE = "collections.json"
        /** A name the shelf can print on one line. */
        const val MAX_NAME = 24

        fun clean(name: String): String = name.trim().replace(Regex("\\s+"), " ").take(MAX_NAME)

        fun decode(text: String): CollectionsData = try {
            val root = JSONObject(text)
            val array = root.optJSONArray("lists") ?: JSONArray()
            val lists = (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val games = o.optJSONArray("games") ?: JSONArray()
                Entry(clean(o.optString("name")), (0 until games.length()).map { games.optString(it) }
                    .filter { it.isNotBlank() }.distinct()).takeIf { it.name.isNotEmpty() }
            }.distinctBy { it.name.lowercase() }
            CollectionsData(root.optString("shown"), lists)
        } catch (_: Exception) { CollectionsData() }
    }
}
