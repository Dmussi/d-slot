package com.dmussi.dslot

import android.app.Activity
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * The player's RetroAchievements account, read only (D-Slot, Dmussi
 * 2026-12-06). D-Slot runs no emulator, so achievements are earned in
 * RetroArch or another app signed in there; this asks retroachievements.org
 * what the account has (its web API: the username and the web API key from
 * the site's settings, typed here by the player) and keeps the answer in
 * ra-profile.json for the PROFILE tab (crates/dslot-android/src/profile.rs)
 * and for a game's line in LAUNCH WITH. The key stays in this app's private
 * preferences: never in that file, a log or a backup.
 */
internal object RetroAchievements {
    const val FILE = "ra-profile.json"
    /** A copy older than this is asked for again when the profile opens. */
    const val STALE_MS = 20L * 60 * 1000
    private const val PREFS = "dslot_retroachievements"
    private const val KEY_USER = "user"
    private const val KEY_API = "web_api_key"
    private const val BASE = "https://retroachievements.org/API/"
    private const val PAGE = 500
    private const val MAX_PAGES = 6
    /** A system's list of games with achievements is asked for again after this. */
    private const val GAME_LIST_MS = 7L * 24 * 60 * 60 * 1000

    /** A game the account has unlocked something in (or only opened). */
    data class Game(val id: Int, val title: String, val console: Int, val earned: Int, val total: Int,
                    val award: String)

    data class Unlock(val title: String, val game: String, val points: Int, val date: String)

    data class Snapshot(
        val user: String, val points: Long = 0, val softcore: Long = 0, val rank: Long = 0,
        val recent: List<Unlock> = emptyList(), val progress: List<Game> = emptyList(), val fetched: Long = 0,
    ) {
        /** Games with every achievement; games beaten short of that; games with any. */
        val mastered get() = progress.count { it.award == "mastered" || it.award == "completed" }
        val beaten get() = progress.count { it.award.startsWith("beaten") }
        val games get() = progress.count { it.earned > 0 }
        val earned get() = progress.sumOf { it.earned }
    }

    // -----------------------------------------------------------------
    // The account, on this device only.

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** (username, web API key), or null when none is saved. */
    fun login(context: Context): Pair<String, String>? {
        val user = prefs(context).getString(KEY_USER, "").orEmpty()
        val key = prefs(context).getString(KEY_API, "").orEmpty()
        return if (user.isBlank() || key.isBlank()) null else user to key
    }

    private fun save(context: Context, user: String, key: String) {
        prefs(context).edit().putString(KEY_USER, user.trim()).putString(KEY_API, key.trim()).apply()
    }

    private fun clear(context: Context) {
        prefs(context).edit().clear().apply()
        try { File(context.filesDir, FILE).delete() } catch (_: Exception) { }
        synchronized(lock) { cache = null }
    }

    // -----------------------------------------------------------------
    // What the site answers. Pure: the JVM tests cover it.

    /** API_GetUserSummary's reply; null when it isn't an account's. */
    fun parseSummary(body: String): Snapshot? {
        val json = try { JSONObject(body) } catch (_: Exception) { return null }
        val user = json.optString("User")
        if (user.isBlank()) return null
        val unlocks = ArrayList<Unlock>()
        // RecentAchievements: by game id, then by achievement id.
        val byGame = json.optJSONObject("RecentAchievements")
        if (byGame != null) for (game in byGame.keys()) {
            val list = byGame.optJSONObject(game) ?: continue
            for (id in list.keys()) {
                val one = list.optJSONObject(id) ?: continue
                if (one.has("IsAwarded") && one.optString("IsAwarded") !in setOf("1", "true")) continue
                unlocks.add(Unlock(one.optString("Title"), one.optString("GameTitle"),
                    one.optInt("Points"), one.optString("DateAwarded")))
            }
        }
        return Snapshot(user, json.optLong("TotalPoints"), json.optLong("TotalSoftcorePoints"),
            json.optLong("Rank"), unlocks.sortedByDescending { it.date }.take(5))
    }

    /** API_GetUserCompletionProgress's page: its games, and how many there are in all. */
    fun parseProgress(body: String): Pair<List<Game>, Int> {
        val json = try { JSONObject(body) } catch (_: Exception) { return emptyList<Game>() to 0 }
        val results = json.optJSONArray("Results") ?: JSONArray()
        val games = (0 until results.length()).mapNotNull { results.optJSONObject(it) }.map {
            Game(it.optInt("GameID"), it.optString("Title"), it.optInt("ConsoleID"), it.optInt("NumAwarded"),
                it.optInt("MaxPossible"), if (it.isNull("HighestAwardKind")) "" else it.optString("HighestAwardKind"))
        }
        return games to json.optInt("Total", games.size)
    }

    /** The copy kept in ra-profile.json: the totals profile.rs shows, and
     *  each game's progress for LAUNCH WITH. Never the key. */
    fun encode(snapshot: Snapshot): String {
        val recent = JSONArray()
        for (unlock in snapshot.recent) {
            recent.put(JSONObject().put("title", unlock.title).put("game", unlock.game)
                .put("points", unlock.points).put("date", unlock.date))
        }
        val progress = JSONArray()
        for (game in snapshot.progress) {
            progress.put(JSONObject().put("id", game.id).put("title", game.title).put("console", game.console)
                .put("earned", game.earned).put("total", game.total).put("award", game.award))
        }
        return JSONObject().put("user", snapshot.user).put("points", snapshot.points)
            .put("softcore", snapshot.softcore).put("rank", snapshot.rank)
            .put("mastered", snapshot.mastered).put("beaten", snapshot.beaten)
            .put("games", snapshot.games).put("earned", snapshot.earned)
            .put("fetched", snapshot.fetched).put("recent", recent).put("progress", progress).toString()
    }

    fun decode(text: String): Snapshot? {
        val json = try { JSONObject(text) } catch (_: Exception) { return null }
        val user = json.optString("user")
        if (user.isBlank()) return null
        val recent = json.optJSONArray("recent") ?: JSONArray()
        val progress = json.optJSONArray("progress") ?: JSONArray()
        return Snapshot(user, json.optLong("points"), json.optLong("softcore"), json.optLong("rank"),
            (0 until recent.length()).mapNotNull { recent.optJSONObject(it) }.map {
                Unlock(it.optString("title"), it.optString("game"), it.optInt("points"), it.optString("date"))
            },
            (0 until progress.length()).mapNotNull { progress.optJSONObject(it) }.map {
                Game(it.optInt("id"), it.optString("title"), it.optInt("console"), it.optInt("earned"),
                    it.optInt("total"), it.optString("award"))
            }, json.optLong("fetched"))
    }

    /** A title as two lists may both write it: no region or revision in
     *  brackets, no "~Hack~" mark, "Zelda, The" as "The Zelda", letters and
     *  digits only. */
    fun normal(title: String): String {
        var text = title.replace(Regex("~[^~]*~"), " ").replace(Regex("\\([^)]*\\)|\\[[^\\]]*]"), " ")
            .lowercase(Locale.ROOT).replace("&", " and ").trim()
        Regex("^(.*), (the|a|an)(\\b.*)$").find(text)?.let { m ->
            text = "${m.groupValues[2]} ${m.groupValues[1]}${m.groupValues[3]}"
        }
        return text.replace(Regex("[^a-z0-9]+"), "")
    }

    /** The account's progress in a game of the library, by RetroAchievements'
     *  console and the title: the same name, or else the only game of that
     *  console whose name starts as this one does (Pokemon Emerald for
     *  Pokemon Emerald Version). Null when the account has nothing in it. */
    fun progressFor(snapshot: Snapshot, console: Int?, title: String): Game? {
        if (console == null) return null
        return pick(snapshot.progress.filter { it.console == console }, title) { it.title }
    }

    /** The one of `games` that `title` names, by the rule above. */
    fun <T> pick(games: List<T>, title: String, titleOf: (T) -> String): T? {
        val want = normal(title)
        if (want.length < 3) return null
        // A set's title may name its games side by side: "A | B".
        fun names(game: T) = titleOf(game).split('|').map { normal(it) }.filter { it.isNotEmpty() }
        games.firstOrNull { want in names(it) }?.let { return it }
        if (want.length < 6) return null
        val near = games.filter { game -> names(game).any { it.startsWith(want) || (it.length >= 6 && want.startsWith(it)) } }
        return near.singleOrNull()
    }

    // -----------------------------------------------------------------
    // One game's achievements, for the tracker beside a game (GuideActivity).

    data class Achievement(val id: Int, val title: String, val description: String, val points: Int,
                           val order: Int, val earned: Boolean, val hardcore: Boolean)

    data class GameProgress(val id: Int, val title: String, val achievements: List<Achievement>) {
        val earned get() = achievements.count { it.earned }
        val points get() = achievements.filter { it.earned }.sumOf { it.points }
        val allPoints get() = achievements.sumOf { it.points }
        /** What is left first, each part in the set's own order. */
        val listed get() = achievements.sortedWith(compareBy({ it.earned }, { it.order }, { it.id }))
    }

    /** API_GetGameInfoAndUserProgress's reply; null when it isn't a game's. */
    fun parseGame(body: String): GameProgress? {
        val json = try { JSONObject(body) } catch (_: Exception) { return null }
        if (!json.has("ID") || json.optInt("ID") <= 0) return null
        val list = ArrayList<Achievement>()
        // By achievement id; an empty set comes as an empty array.
        val byId = json.optJSONObject("Achievements")
        if (byId != null) for (id in byId.keys()) {
            val one = byId.optJSONObject(id) ?: continue
            fun date(name: String) = if (one.isNull(name)) "" else one.optString(name)
            val hardcore = date("DateEarnedHardcore").isNotBlank()
            list.add(Achievement(one.optInt("ID"), one.optString("Title"), one.optString("Description"),
                one.optInt("Points"), one.optInt("DisplayOrder"), hardcore || date("DateEarned").isNotBlank(), hardcore))
        }
        return GameProgress(json.optInt("ID"), json.optString("Title"), list)
    }

    /** API_GetGameList's reply: each game with achievements, id to title. */
    fun parseGameList(body: String): List<Pair<Int, String>> {
        val json = try { JSONArray(body) } catch (_: Exception) { return emptyList() }
        return (0 until json.length()).mapNotNull { json.optJSONObject(it) }
            .filter { it.optInt("ID") > 0 && it.optInt("NumAchievements", 1) > 0 }
            .map { it.optInt("ID") to it.optString("Title") }
    }

    fun encodeGameList(games: List<Pair<Int, String>>, fetched: Long): String {
        val list = JSONArray()
        for ((id, title) in games) list.put(JSONObject().put("id", id).put("title", title))
        return JSONObject().put("fetched", fetched).put("games", list).toString()
    }

    fun decodeGameList(text: String): Pair<Long, List<Pair<Int, String>>>? {
        val json = try { JSONObject(text) } catch (_: Exception) { return null }
        val list = json.optJSONArray("games") ?: return null
        return json.optLong("fetched") to (0 until list.length()).mapNotNull { list.optJSONObject(it) }
            .map { it.optInt("id") to it.optString("title") }
    }

    /** "12 of 45 unlocked · 120 of 400 points". */
    fun summary(game: GameProgress): String =
        if (game.achievements.isEmpty()) "No achievements for this game yet."
        else "${game.earned} of ${game.achievements.size} unlocked \u00b7 ${game.points} of ${game.allPoints} points"

    /** "Achievements: 12 of 45", with its award when there is one. */
    fun line(game: Game): String {
        val award = when {
            game.award == "mastered" || game.award == "completed" -> " (mastered)"
            game.award.startsWith("beaten") -> " (beaten)"
            else -> ""
        }
        return if (game.total <= 0) "Achievements: none for this game yet"
        else "Achievements: ${game.earned} of ${game.total}$award"
    }

    // -----------------------------------------------------------------
    // The network: never on the UI thread, and the key never logged.

    sealed class Answer {
        data class Ok(val snapshot: Snapshot) : Answer()
        data class Refused(val why: String) : Answer()
    }

    private fun get(endpoint: String, user: String, key: String, more: String): Pair<Int, String> {
        fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
        val connection = URL("$BASE$endpoint?u=${enc(user)}&y=${enc(key)}$more").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 12_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", "D-Slot")
            val code = connection.responseCode
            code to (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        } finally {
            connection.disconnect()
        }
    }

    /** Asks the site about the account: its points and rank, its latest
     *  unlocks, and every game it has progress in. */
    fun fetch(user: String, key: String, now: Long): Answer = try {
        val (code, body) = get("API_GetUserSummary.php", user, key, "&g=5&a=10")
        val summary = if (code == 200) parseSummary(body) else null
        when {
            code == 401 || code == 403 -> Answer.Refused("Wrong username or web API key.")
            code == 429 -> Answer.Refused("RetroAchievements is busy. Try again in a minute.")
            code != 200 -> Answer.Refused("RetroAchievements answered HTTP $code.")
            summary == null -> Answer.Refused("Wrong username or web API key.")
            else -> {
                val games = ArrayList<Game>()
                for (page in 0 until MAX_PAGES) {
                    val (pageCode, pageBody) = get("API_GetUserCompletionProgress.php", user, key,
                        "&c=$PAGE&o=${page * PAGE}")
                    if (pageCode != 200) break
                    val (some, total) = parseProgress(pageBody)
                    games.addAll(some)
                    if (some.isEmpty() || games.size >= total) break
                }
                Answer.Ok(summary.copy(progress = games, fetched = now))
            }
        }
    } catch (_: Exception) {
        Answer.Refused("Couldn't reach RetroAchievements.")
    }

    /** What the tracker shows for a game. */
    sealed class Tracked {
        object NoAccount : Tracked()
        /** RetroAchievements has no set under this game's name and system. */
        object NoGame : Tracked()
        data class Failed(val why: String) : Tracked()
        data class Ok(val game: GameProgress) : Tracked()
    }

    /** RetroAchievements' id of a library game: from the account's own
     *  progress when it has played it, else from the system's list of games
     *  with achievements (kept a week in ra-games-<console>.json). */
    private fun gameId(dir: File, user: String, key: String, console: Int, title: String, now: Long): Int? {
        cached(dir)?.let { progressFor(it, console, title) }?.let { return it.id }
        val file = File(dir, "ra-games-$console.json")
        val kept = try { if (file.isFile) decodeGameList(file.readText(Charsets.UTF_8)) else null } catch (_: Exception) { null }
        val games = if (kept != null && now - kept.first in 0..GAME_LIST_MS) kept.second else {
            val (code, body) = get("API_GetGameList.php", user, key, "&i=$console&f=1")
            if (code != 200) throw java.io.IOException("HTTP $code")
            parseGameList(body).also { list ->
                if (list.isNotEmpty()) try {
                    val temp = File(dir, "${file.name}.tmp")
                    temp.writeText(encodeGameList(list, now), Charsets.UTF_8)
                    if (!temp.renameTo(file)) temp.delete()
                } catch (_: Exception) { }
            }
        }
        return pick(games, title) { it.second }?.first
    }

    /** The game's achievements and which the account has (network: never
     *  on the UI thread). */
    fun track(context: Context, platform: String, title: String): Tracked {
        val (user, key) = login(context) ?: return Tracked.NoAccount
        val console = Systems.retroAchievementsId(platform) ?: return Tracked.NoGame
        return try {
            val id = gameId(context.filesDir, user, key, console, title, System.currentTimeMillis())
                ?: return Tracked.NoGame
            val (code, body) = get("API_GetGameInfoAndUserProgress.php", user, key, "&g=$id")
            val game = if (code == 200) parseGame(body) else null
            when {
                code == 401 || code == 403 -> Tracked.Failed("RetroAchievements refused the account. Check it in Edit Profile.")
                code == 429 -> Tracked.Failed("RetroAchievements is busy. Trying again shortly.")
                game == null -> Tracked.Failed("RetroAchievements answered HTTP $code.")
                else -> Tracked.Ok(game)
            }
        } catch (_: Exception) {
            Tracked.Failed("Couldn't reach RetroAchievements.")
        }
    }

    // -----------------------------------------------------------------
    // The kept copy.

    private val lock = Any()
    private var cache: Pair<File, Snapshot?>? = null
    @Volatile private var asking = false

    /** The last answer kept, or null without an account (reads a file). */
    fun cached(dir: File): Snapshot? = synchronized(lock) {
        val file = File(dir, FILE)
        cache?.takeIf { it.first == file }?.let { return it.second }
        val snapshot = try { if (file.isFile) decode(file.readText(Charsets.UTF_8)) else null } catch (_: Exception) { null }
        cache = file to snapshot
        snapshot
    }

    private fun keep(dir: File, snapshot: Snapshot) = synchronized(lock) {
        try {
            dir.mkdirs()
            val file = File(dir, FILE)
            val temp = File(dir, "$FILE.tmp")
            temp.writeText(encode(snapshot), Charsets.UTF_8)
            if (!temp.renameTo(file)) temp.delete()
        } catch (_: Exception) { }
        cache = File(dir, FILE) to snapshot
    }

    /** Asks again in the background when there is an account and the kept
     *  copy is old (or `force`); the PROFILE tab reads the file when it
     *  changes. `done` hears the answer on that worker thread. */
    fun refresh(context: Context, force: Boolean = false, done: ((Answer) -> Unit)? = null) {
        val (user, key) = login(context) ?: return
        val dir = context.filesDir
        if (asking) return
        asking = true
        Thread({
            try {
                val now = System.currentTimeMillis()
                val old = cached(dir)
                if (force || old == null || now - old.fetched > STALE_MS || now < old.fetched) {
                    val result = fetch(user, key, now)
                    if (result is Answer.Ok) keep(dir, result.snapshot)
                    done?.invoke(result)
                }
            } finally {
                asking = false
            }
        }, "slot-retroachievements").start()
    }

    /** The game's line for LAUNCH WITH, or null (no account, no progress). */
    fun lineFor(dir: File, platform: String, title: String): String? {
        val snapshot = cached(dir) ?: return null
        return progressFor(snapshot, Systems.retroAchievementsId(platform), title)?.let { line(it) }
    }

    /** EDIT PROFILE > RetroAchievements: sign in, refresh, or sign out. */
    fun openWindow(activity: Activity, onClose: () -> Unit) {
        val saved = login(activity)
        val dialog = DSlotModalDialog(activity, "RA ACCOUNT",
            "Shows your RetroAchievements points and progress. Your web API key is on " +
                "retroachievements.org under Settings > Keys. Saved on this handheld only.",
            onDismiss = onClose)
        val userField = dialog.addInput("USERNAME", "retroachievements.org username")
        val keyField = dialog.addInput("WEB API KEY", "web API key", password = true)
        userField.setText(saved?.first.orEmpty())
        keyField.setText(saved?.second.orEmpty())
        dialog.addButton(if (saved == null) "SIGN IN" else "SAVE AND REFRESH") {
            val user = userField.text.toString().trim()
            val key = keyField.text.toString().trim()
            if (user.isBlank() || key.isBlank()) {
                dialog.setError("Enter your username and web API key.")
                return@addButton
            }
            dialog.setBusy(true)
            Thread({
                val result = fetch(user, key, System.currentTimeMillis())
                if (result is Answer.Ok) {
                    save(activity, user, key)
                    keep(activity.filesDir, result.snapshot)
                }
                activity.runOnUiThread {
                    dialog.setBusy(false)
                    when (result) {
                        is Answer.Ok -> dialog.setMessage("Signed in as ${result.snapshot.user}: " +
                            "${result.snapshot.points.coerceAtLeast(result.snapshot.softcore)} points, " +
                            "${result.snapshot.earned} achievements in ${result.snapshot.games} games.")
                        is Answer.Refused -> dialog.setError(result.why)
                    }
                }
            }, "slot-retroachievements-test").start()
        }
        if (saved != null) {
            dialog.addButton("SIGN OUT") {
                clear(activity)
                dialog.dismiss()
            }
        }
        dialog.addButton("DONE") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }
}
