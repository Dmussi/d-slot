package com.dmussi.dslot

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Scrape This Game (from LAUNCH WITH, START on the shelf): the player
 * searches ScreenScraper by name, picks the right game, and its label, the
 * second screen's pictures and its info replace what the cart has. For a
 * game the automatic lookup got wrong or never found.
 */
internal object GameScrape {
    private const val SEARCH = "https://api.screenscraper.fr/api2/jeuRecherche.php"
    private const val INFOS = "https://api.screenscraper.fr/api2/jeuInfos.php"
    private const val MAX_JSON = 4 * 1024 * 1024

    private fun enc(text: String) = URLEncoder.encode(text, "UTF-8")

    /** Who asks: D-Slot's developer keys and the player's own sign-in. */
    private fun asker(context: Context): String? {
        val dev = HomeCartLabels.developer() ?: return null
        val login = ScreenScraperAccount.login(context) ?: return null
        return "devid=${enc(dev.first)}&devpassword=${enc(dev.second)}&softname=${enc(dev.third)}" +
            ScreenScraperAccount.query(login) + "&output=json"
    }

    /** The reply's text, or its HTTP status as a negative number. */
    private fun get(url: String): Pair<Int, String> {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", "D-Slot")
        }
        try {
            val code = connection.responseCode
            if (code != 200) return code to ""
            val out = java.io.ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > MAX_JSON) return 413 to ""
                    out.write(buffer, 0, n)
                }
            }
            return 200 to out.toString("UTF-8")
        } finally {
            connection.disconnect()
        }
    }

    private fun why(code: Int): String = when (code) {
        401, 403 -> "ScreenScraper refused the sign-in. Check it in Settings > Artwork."
        404 -> "No game found. Try fewer words."
        423, 426 -> "ScreenScraper is closed to apps right now. Try later."
        429, 430, 431 -> "ScreenScraper's limit for today is reached. Try later."
        else -> "ScreenScraper didn't answer ($code). Try again."
    }

    fun open(activity: Activity, uri: String, platform: String, title: String,
             onLabel: (String) -> Unit, onClose: () -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val app = activity.applicationContext
        val rows = ArrayList<TextView>()
        val prompt = "Search by game title. Without a ScreenScraper account, try a Libretro filename including the region."
        val dialog = DSlotModalDialog(activity, "SCRAPE GAME", "$title\n$prompt", onDismiss = {
            main.removeCallbacksAndMessages(null)
            onClose()
        })
        val field = dialog.addInput("NAME", "Game name")
        field.setText(GameScrapeResults.query(title))
        var busy = false

        fun choose(result: GameScrapeResults.Result) {
            if (busy) return
            busy = true
            dialog.setBusy(true)
            dialog.setMessage("Getting ${result.name}…")
            Thread({
                var label = false
                var failed: String? = null
                try {
                    // The search's own record, or the game's full one when
                    // the search left its pictures out.
                    var jeu = result.jeu
                    if ((jeu.optJSONArray("medias")?.length() ?: 0) == 0) {
                        val who = asker(app)
                        if (who != null) {
                            val (code, body) = get("$INFOS?$who&gameid=${enc(result.id)}")
                            if (code == 200) {
                                JSONObject(body).optJSONObject("response")?.optJSONObject("jeu")?.let { jeu = it }
                            } else failed = why(code)
                        }
                    }
                    if (failed == null) {
                        SecondScreenArt.applyChosen(app, platform, uri, jeu)
                        label = HomeCartLabels.applyChosen(app, uri, platform, title, jeu)
                    }
                } catch (error: Exception) {
                    DSlotLog.w("GameScrape", "Game not scraped", error)
                    failed = "Couldn't get the game. Check the connection and try again."
                }
                main.post {
                    busy = false
                    if (!dialog.isShowing()) return@post
                    dialog.setBusy(false)
                    val problem = failed
                    if (problem != null) {
                        dialog.setError(problem)
                        return@post
                    }
                    if (label) onLabel(uri)
                    DSlotToast.makeText(activity,
                        if (label) "${result.name}: label, pictures and info updated."
                        else "${result.name}: pictures and info updated. It has no label picture.",
                        Toast.LENGTH_LONG).show()
                    dialog.dismiss()
                }
            }, "dslot-scrape-game").start()
        }

        fun search() {
            if (busy) return
            val text = field.text?.toString().orEmpty().trim()
            if (text.length < 2) {
                dialog.setError("Type at least two letters.")
                return
            }
            if (!ArtworkOptions.network(app, true)) {
                dialog.setError("Check your connection and Wi-Fi settings.")
                return
            }
            val who = if (ArtworkOptions.enabled(app, "ss")) asker(app) else null
            if (who == null) {
                busy = true
                dialog.setBusy(true)
                dialog.setMessage("Checking artwork for $text…")
                Thread({
                    val matched = runCatching {
                        SecondScreenArt.Kind.values().any {
                            SecondScreenArt.picture(app, it, platform, uri, manual = true, override = text) != null
                        }
                    }.getOrDefault(false)
                    main.post {
                        if (!dialog.isShowing()) return@post
                        busy = false
                        dialog.setBusy(false)
                        if (matched) {
                            ArtworkOptions.prefs(app).edit().putString("match:$uri", text).apply()
                            dialog.dismiss()
                        } else dialog.setMessage("No images found. Try the full release name, including (USA) or (Europe).")
                    }
                }, "artwork-match").start()
                return
            }
            (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(field.windowToken, 0)
            busy = true
            dialog.setBusy(true)
            dialog.setMessage("Searching for \"$text\"…")
            val system = Systems.screenScraperId(platform)?.let { "&systemeid=$it" }.orEmpty()
            Thread({
                val answer = try { get("$SEARCH?$who$system&recherche=${enc(text)}") }
                    catch (error: Exception) { -1 to "" }
                val found = if (answer.first == 200) {
                    try { GameScrapeResults.parse(answer.second) } catch (_: Exception) { emptyList() }
                } else emptyList()
                main.post {
                    busy = false
                    if (!dialog.isShowing()) return@post
                    dialog.setBusy(false)
                    for (row in rows) dialog.removeRow(row)
                    rows.clear()
                    when {
                        answer.first == -1 -> dialog.setError("No connection to ScreenScraper.")
                        answer.first != 200 -> dialog.setError(why(answer.first))
                        found.isEmpty() -> dialog.setMessage("No game found for \"$text\". Try fewer words.")
                        else -> {
                            dialog.setMessage(if (found.size == 1) "1 game found. Pick it to use it."
                                else "${found.size} games found. Pick the right one.")
                            for (result in found) rows.add(dialog.addRow(result.row()) { choose(result) })
                            rows.firstOrNull()?.let { row -> row.post { row.requestFocus() } }
                        }
                    }
                }
            }, "dslot-scrape-search").start()
        }

        field.setOnEditorActionListener { _, _, _ -> search(); true }
        if (ArtworkOptions.prefs(app).contains("match:$uri")) {
            dialog.addRow("RESTORE ORIGINAL MATCH") {
                ArtworkOptions.prefs(app).edit().remove("match:$uri").apply()
                dialog.dismiss()
            }
        }
        dialog.addButton("SEARCH") { search() }
        dialog.addButton("CANCEL") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }
}
