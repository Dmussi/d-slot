package com.dmussi.dslot

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * The pictures and facts the second screen pages through (Dmussi fork):
 * box art, screenshot, title screen, logo and game info.
 *
 * ScreenScraper answers first when this build has its developer keys and
 * the player signed in (one request a game gives every page); libretro's
 * thumbnail library (no account, matched by the file's name) fills the
 * pictures it lacks. Everything is kept on the device for good: a game is
 * never asked about twice.
 */
internal object SecondScreenArt {
    enum class Kind(val libretro: String?, val screenScraper: List<String>) {
        /** The box in 3D when ScreenScraper has it, else its front. */
        BOX("Named_Boxarts", listOf("box-3D", "box-2D")),
        SCREENSHOT("Named_Snaps", listOf("ss")),
        LOGO("Named_Logos", listOf("wheel-hd", "wheel")),
        TITLE("Named_Titles", listOf("sstitle")),
    }

    /** What ScreenScraper says of a game, for the info page. */
    data class Info(
        val name: String, val year: String, val developer: String, val publisher: String,
        val genre: String, val players: String, val synopsis: String,
    ) {
        fun isEmpty() = listOf(name, year, developer, publisher, genre, players, synopsis).all { it.isBlank() }
    }

    private const val THUMBS = "https://thumbnails.libretro.com/"
    private const val API = "https://api.screenscraper.fr/api2/jeuInfos.php"
    private const val MAX_IMAGE = 6 * 1024 * 1024
    private const val MAX_JSON = 2 * 1024 * 1024
    /** A miss is asked again after a week (the libraries grow). */
    private const val MISS_MS = 7L * 24 * 60 * 60 * 1000
    @Volatile private var closedUntil = 0L

    /** libretro's playlist names, by shelf. */
    private val LIBRETRO = mapOf(
        Systems.GBA to listOf("Nintendo - Game Boy Advance"),
        Systems.GB to listOf("Nintendo - Game Boy"),
        Systems.GBC to listOf("Nintendo - Game Boy Color"),
        Systems.NES to listOf("Nintendo - Nintendo Entertainment System"),
        Systems.SNES to listOf("Nintendo - Super Nintendo Entertainment System"),
        Systems.MD to listOf("Sega - Mega Drive - Genesis"),
        Systems.SMS to listOf("Sega - Master System - Mark III"),
        Systems.GG to listOf("Sega - Game Gear"),
        Systems.NGP to listOf("SNK - Neo Geo Pocket Color", "SNK - Neo Geo Pocket"),
        Systems.WS to listOf("Bandai - WonderSwan Color", "Bandai - WonderSwan"),
        Systems.LYNX to listOf("Atari - Lynx"),
        Systems.POKEMINI to listOf("Nintendo - Pokemon Mini"),
        Systems.NEOGEO to listOf("SNK - Neo Geo"),
        Systems.PCE to listOf("NEC - PC Engine - TurboGrafx 16", "NEC - PC Engine SuperGrafx"),
        Systems.NDS to listOf("Nintendo - Nintendo DS"),
        Systems.N3DS to listOf("Nintendo - Nintendo 3DS"),
        Systems.GC to listOf("Nintendo - GameCube"),
        Systems.SWITCH to listOf("Nintendo - Nintendo Switch"),
        Systems.PS2 to listOf("Sony - PlayStation 2"),
        Systems.WII to listOf("Nintendo - Wii"),
        Systems.DC to listOf("Sega - Dreamcast"),
        Systems.PSP to listOf("Sony - PlayStation Portable"),
        Systems.N64 to listOf("Nintendo - Nintendo 64"),
        Systems.PSX to listOf("Sony - PlayStation"),
    )

    /** The cart's file name without its extension, from its document URI. */
    fun gameName(uri: String): String = fileName(uri).let { file ->
        if (file.lowercase(Locale.ROOT).endsWith(".p8.png")) file.dropLast(7)
        else file.substringBeforeLast('.', file)
    }.trim()

    /** A document URI's file name: its last segment, decoded, after the
     *  storage's "primary:" and the folders. */
    fun fileName(uri: String): String {
        val raw = uri.substringAfterLast('/')
        val decoded = try {
            java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) { raw }
        return decoded.substringAfterLast('/').substringAfterLast(':')
    }

    /** libretro's file name for a game: & * / : ` < > ? \ | and quotes become underscores. */
    fun libretroFile(game: String): String = game.replace(Regex("""[&*/:`<>?\\|"]"""), "_")

    fun libretroUrl(system: String, kind: Kind, game: String): String? {
        val folder = kind.libretro ?: return null
        fun enc(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
        return "$THUMBS${enc(system)}/$folder/${enc(libretroFile(game))}.png"
    }

    internal fun dir(context: Context) = File(context.filesDir, "SecondScreen").apply { mkdirs() }
    private fun key(platform: String, game: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest("$platform/${game.lowercase(Locale.ROOT)}".toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }
    private fun pictureFile(context: Context, kind: Kind, platform: String, game: String) =
        File(dir(context), "${stem(kind)}-${key(platform, game)}.png")

    /** A kind's file name; the box's changed when it became the 3D box, so
     *  the flat covers kept before are fetched again as 3D ones. */
    private fun stem(kind: Kind): String =
        if (kind == Kind.BOX) "box3d" else kind.name.lowercase(Locale.ROOT)
    private fun infoFile(context: Context, platform: String, game: String) =
        File(dir(context), "info-${key(platform, game)}.json")
    private fun missFile(file: File) = File(file.path + ".miss")

    private fun freshMiss(file: File) = missFile(file).let { it.isFile && System.currentTimeMillis() - it.lastModified() < MISS_MS }

    /** Explicit matches use separate cache keys, preserving the original artwork. */
    private fun alias(context: Context, uri: String) =
        ArtworkOptions.prefs(context).getString("match:$uri", null)

    fun candidates(name: String, region: String, release: String? = null): List<String> {
        val base = name.replace(Regex("""\s*\((USA|Europe|Japan|World|Australia|Canada|En,|Rev )[^)]*\)"""), "").trim()
        val preferred = listOf("USA", "Europe", "Japan").firstOrNull { name.contains("($it", true) } ?: region
        return listOfNotNull(name, release, "$base ($preferred)", "$base (World)", base)
            .filter { it.isNotBlank() }.distinct()
    }

    private fun catalog(context: Context, platform: String, name: String, online: Boolean, crc: String?) =
        LIBRETRO[platform]?.firstOrNull()?.let { ArtworkCatalog.lookup(context, platform, it, name, crc, online) }

    fun picture(context: Context, kind: Kind, platform: String, uri: String,
                manual: Boolean = false, crc: String? = null, override: String? = null): File? {
        val custom = override ?: alias(context, uri)
        val game = gameName(uri)
        val name = custom ?: game
        val file = pictureFile(context, kind, platform, if (custom == null) game else "$game|$name")
        if (file.isFile && file.length() > 0) return file
        if (!ArtworkOptions.enabled(context, kind.name)) return null
        if (custom == null) EsdeMedia.picture(context, kind, platform, game)?.let { write(file, it); return file }
        if ((!manual && freshMiss(file)) || !ArtworkOptions.network(context, manual)) return null
        if (custom == null && ArtworkOptions.enabled(context, "ss")) screenScraper(context, platform, uri)
        if (file.isFile && file.length() > 0) return file
        val prefs = ArtworkOptions.prefs(context)
        val region = prefs.getString("region", "USA") ?: "USA"
        if (kind == Kind.BOX && custom == null && ArtworkOptions.enabled(context, "tdb")) {
            val id = ArtworkCatalog.tdbId(context, platform, uri)
            if (id != null) {
                val code = when (id[3]) { 'E' -> "US"; 'J' -> "JA"; else -> "EN" }
                for (type in if (ArtworkOptions.enabled(context, "3d")) listOf("cover3D", "cover") else listOf("cover")) {
                    for (country in listOf(code, "EN").distinct()) {
                        get("https://art.gametdb.com/wii/$type/$country/$id.png", MAX_IMAGE)?.let {
                            write(file, it); return file
                        }
                    }
                }
            }
        }
        if (!ArtworkOptions.enabled(context, "libretro")) return null
        for (system in LIBRETRO[platform].orEmpty()) {
            fun tryName(title: String): File? {
                val url = libretroUrl(system, kind, title) ?: return null
                val path = url.removePrefix(THUMBS).substringAfter('/')
                val repo = system.replace(" ", "_")
                val bytes = get("https://raw.githubusercontent.com/libretro-thumbnails/$repo/master/$path", MAX_IMAGE)
                    ?: return null
                write(file, bytes)
                return file
            }
            if (crc == null || custom != null) tryName(name)?.let { return it }
            val release = catalog(context, platform, name, true, if (custom == null) crc else null)?.release
            val order = candidates(name, region, release)
            val retries = if (crc != null && custom == null) (listOfNotNull(release) + order).distinct()
                else order.drop(1)
            for (candidate in retries) {
                if (!ArtworkOptions.network(context, manual)) return null
                tryName(candidate)?.let { return it }
            }
        }
        write(missFile(file), ByteArray(0))
        return null
    }

    fun info(context: Context, platform: String, uri: String, manual: Boolean = false,
             crc: String? = null, override: String? = null): Info? {
        val game = gameName(uri)
        val custom = override ?: alias(context, uri)
        val online = ArtworkOptions.network(context, manual)
        val prefs = ArtworkOptions.prefs(context)
        val local = if (custom == null) EsdeMedia.info(context, platform, game)?.takeUnless { it.isEmpty() } else null
        val file = infoFile(context, platform, game)
        if (custom == null && !file.isFile && local == null && online && ArtworkOptions.enabled(context, "ss"))
            screenScraper(context, platform, uri)
        val primary = local ?: if (custom == null && file.isFile) runCatching {
            parseInfo(JSONObject(file.readText()), prefs.getString("language", "en") ?: "en")
        }.getOrNull() else null
        if (primary != null && primary.year.isNotBlank() && primary.genre.isNotBlank() &&
            primary.developer.isNotBlank() && primary.publisher.isNotBlank() && primary.players.isNotBlank() &&
            primary.synopsis.isNotBlank()) return primary
        if (custom == null && ArtworkOptions.enabled(context, "tdb")) {
            ArtworkCatalog.tdbId(context, platform, uri)?.let { id ->
                GameTdb.info(context, id, online)?.let { return ArtworkCatalog.merge(primary, it) }
            }
        }
        val match = catalog(context, platform, custom ?: game, online, if (custom == null) crc else null)
        return (match?.info?.let { ArtworkCatalog.merge(primary, it) } ?: primary)?.takeUnless { it.isEmpty() }
    }

    fun hasPicture(context: Context, platform: String, uri: String): Boolean {
        val game = gameName(uri)
        val name = alias(context, uri)?.let { "$game|$it" } ?: game
        return Kind.values().any { pictureFile(context, it, platform, name).length() > 0 }
    }

    /** One jeuInfos request a game: its facts and every page's picture. */
    private fun screenScraper(context: Context, platform: String, uri: String) {
        val game = gameName(uri)
        val info = infoFile(context, platform, game)
        if (freshMiss(info)) return
        if (info.isFile) {
            // Already asked: a page's picture not kept yet (the 3D box,
            // since it replaced the flat one) comes from the same answer.
            try {
                val medias = JSONObject(info.readText()).optJSONArray("medias") ?: return
                for (kind in Kind.values()) {
                    val target = pictureFile(context, kind, platform, game)
                    if (target.isFile || freshMiss(target) || !ArtworkOptions.enabled(context, kind.name)) continue
                    val media = preferredMedia(context, medias, kind) ?: continue
                    get(media, MAX_IMAGE)?.let { write(target, it) }
                }
            } catch (_: Exception) { }
            return
        }
        val dev = HomeCartLabels.developer() ?: return
        val login = ScreenScraperAccount.login(context) ?: return
        val system = Systems.screenScraperId(platform) ?: return
        if (android.os.SystemClock.elapsedRealtime() < closedUntil) return
        fun enc(text: String) = URLEncoder.encode(text, "UTF-8")
        val file = fileName(uri).ifBlank { game }
        val url = "$API?devid=${enc(dev.first)}&devpassword=${enc(dev.second)}&softname=${enc(dev.third)}" +
            ScreenScraperAccount.query(login) +
            "&output=json&romtype=rom&systemeid=$system&romnom=${enc(file)}"
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 12_000
            connection.readTimeout = 20_000
            when (connection.responseCode) {
                200 -> {
                    val body = connection.inputStream.use { readLimited(it, MAX_JSON) } ?: return
                    val jeu = JSONObject(String(body, Charsets.UTF_8))
                        .optJSONObject("response")?.optJSONObject("jeu") ?: return
                    write(info, jeu.toString().toByteArray())
                    val medias = jeu.optJSONArray("medias") ?: JSONArray()
                    for (kind in Kind.values()) {
                        val target = pictureFile(context, kind, platform, game)
                        if (target.isFile || !ArtworkOptions.enabled(context, kind.name)) continue
                        val media = preferredMedia(context, medias, kind) ?: continue
                        get(media, MAX_IMAGE)?.let { write(target, it) }
                    }
                }
                404 -> write(missFile(info), ByteArray(0))
                430 -> closedUntil = android.os.SystemClock.elapsedRealtime() + 6 * 3_600_000L
                else -> closedUntil = android.os.SystemClock.elapsedRealtime() + 3_600_000L
            }
        } catch (_: Exception) {
            // Offline or a slow reply: libretro's pictures still come.
        } finally {
            connection.disconnect()
        }
    }

    /** Scrape This Game: the game the player picked (ScreenScraper's
     *  "jeu") becomes this game's info and pages' pictures, over whatever
     *  was kept. Network: off the UI thread. */
    fun applyChosen(context: Context, platform: String, uri: String, jeu: JSONObject) {
        ArtworkOptions.prefs(context).edit().remove("match:$uri").apply()
        val game = gameName(uri)
        val info = infoFile(context, platform, game)
        write(info, jeu.toString().toByteArray())
        missFile(info).delete()
        val medias = jeu.optJSONArray("medias") ?: JSONArray()
        for (kind in Kind.values()) {
            val target = pictureFile(context, kind, platform, game)
            val media = pickMedia(medias, kind) ?: continue
            get(media, MAX_IMAGE)?.let {
                write(target, it)
                missFile(target).delete()
            }
        }
    }

    /** The first of a page's media types ScreenScraper has, the world's or
     *  the USA's or Europe's picture first. */
    private fun preferredMedia(context: Context, medias: JSONArray, kind: Kind): String? {
        val region = when (ArtworkOptions.prefs(context).getString("region", "USA")) {
            "Europe" -> "eu"
            "Japan" -> "jp"
            else -> "us"
        }
        return pickMedia(medias, kind, region, ArtworkOptions.enabled(context, "3d"))
    }

    internal fun pickMedia(medias: JSONArray, kind: Kind, region: String = "wor", threeD: Boolean = true): String? {
        val order = listOf(region, "wor", "us", "eu", "ss", "jp", "")
        for (type in if (threeD) kind.screenScraper else kind.screenScraper.filterNot { it == "box-3D" }) {
            val all = (0 until medias.length()).mapNotNull { medias.optJSONObject(it) }
                .filter { it.optString("type") == type && it.optString("url").startsWith("https://") }
            val best = order.firstNotNullOfOrNull { region -> all.firstOrNull { it.optString("region") == region } }
                ?: all.firstOrNull()
            if (best != null) return best.optString("url")
        }
        return null
    }

    /** The facts of jeuInfos' "jeu", English first. */
    internal fun parseInfo(jeu: JSONObject, language: String = "en"): Info {
        fun localized(array: JSONArray?, field: String, langField: String = "langue"): String {
            if (array == null) return ""
            val items = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            return (items.firstOrNull { it.optString(langField) == language }
                ?: items.firstOrNull { it.optString(langField) == "en" }
                ?: items.firstOrNull { it.optString("region") in setOf("wor", "us", "ss") }
                ?: items.firstOrNull())?.optString(field).orEmpty()
        }
        val genres = jeu.optJSONArray("genres")?.let { array ->
            (0 until array.length()).mapNotNull { array.optJSONObject(it) }
                .map { localized(it.optJSONArray("noms"), "text") }.filter { it.isNotBlank() }
                .take(2).joinToString(", ")
        }.orEmpty()
        return Info(
            name = localized(jeu.optJSONArray("noms"), "text", "region"),
            year = localized(jeu.optJSONArray("dates"), "text", "region").take(4),
            developer = jeu.optJSONObject("developpeur")?.optString("text").orEmpty(),
            publisher = jeu.optJSONObject("editeur")?.optString("text").orEmpty(),
            genre = genres,
            players = jeu.optJSONObject("joueurs")?.optString("text").orEmpty(),
            synopsis = localized(jeu.optJSONArray("synopsis"), "text").trim(),
        )
    }

    private fun get(url: String, limit: Int): ByteArray? {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = true
            if (connection.responseCode != 200) null
            else connection.inputStream.use { readLimited(it, limit) }
                ?.takeIf { it.size > 8 && it[1] == 'P'.code.toByte() || it.size > 3 && it[0] == 0xFF.toByte() }
        } catch (_: Exception) { null } finally { connection.disconnect() }
    }

    private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > limit) return null
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    @Synchronized private fun write(file: File, bytes: ByteArray) {
        try {
            val temp = File(file.path + ".part")
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) { file.writeBytes(bytes); temp.delete() }
        } catch (_: Exception) { }
    }
}
