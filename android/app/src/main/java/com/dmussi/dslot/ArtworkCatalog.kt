package com.dmussi.dslot

import android.content.Context
import android.net.Uri
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Per-system files, fetched once and reused offline. Never upload ROM data. */
internal object ArtworkCatalog {
    private val gameDB = mapOf("GBA" to "GBA", "GB" to "GB", "GBC" to "GBC", "NES" to "NES",
        "SNES" to "SNES", "MD" to "Genesis", "SMS" to "SMS", "GG" to "GameGear",
        "N64" to "N64", "PSX" to "PSX", "PS2" to "PS2", "PSP" to "PSP", "GC" to "GC",
        "WII" to "Wii", "DC" to "Dreamcast", "NGP" to "NGP")
    data class Match(val release: String, val info: SecondScreenArt.Info, val crc: String = "")
    private val tags = Regex("""\s*(?:\((?:USA|Europe|Japan|World|Australia|Canada|France|Germany|Spain|Italy|Korea|Brazil|Rev |En[,)]|Disc |v\d)[^)]*\)|\[[A-Z0-9]{6}])""", RegexOption.IGNORE_CASE)
    fun clean(name: String) = LibrarySearch.words(name.replace(tags, " ")).joinToString(" ")
    private val idPattern = Regex("""(?:^|[\[( ])([A-Z0-9]{6})(?:$|[\]) ])""")
    fun discId(name: String): String? = idPattern.find(name)?.groupValues?.get(1)
        ?.takeIf { it[3] in "EPJDFISKXW" && it.takeLast(2).any(Char::isDigit) }

    fun tdbId(context: Context, platform: String, uri: String): String? {
        if (platform != Systems.GC && platform != Systems.WII) return null
        discId(SecondScreenArt.gameName(uri))?.let { return it }
        if (SecondScreenArt.fileName(uri).substringAfterLast('.').lowercase() !in listOf("iso","gcm","wbfs")) return null
        return runCatching {
            context.contentResolver.openInputStream(Uri.parse(uri))?.use { input ->
                val data = ByteArray(518)
                val count = if (SecondScreenArt.fileName(uri).endsWith(".wbfs", true)) 518 else 6
                java.io.DataInputStream(input).readFully(data, 0, count)
                String(data, count - 6, 6, Charsets.US_ASCII).takeIf { it.matches(Regex("[A-Z0-9]{6}")) }
            }
        }.getOrNull()
    }

    fun parseTsv(lines: Sequence<String>, add: (Match) -> Unit) {
        val iter = lines.iterator()
        if (!iter.hasNext()) return
        val header = iter.next().trimStart('\uFEFF').split('\t').withIndex().associate { it.value to it.index }
        for (line in iter) {
            val values = line.split('\t')
            fun col(k: String) = values.getOrNull(header[k] ?: -1)?.trim()?.takeUnless { it == "N/A" }.orEmpty()
            val name = col("title")
            if (name.isBlank()) continue
            add(Match(col("release_name").ifBlank { name },
                SecondScreenArt.Info(name, col("release_date").take(4), col("developer"),
                    col("publisher"), col("genre"), "", ""), col("crc32").removePrefix("0x").uppercase()))
        }
    }

    private val attr = Regex("""^\s*(comment|name|developer|publisher|genre|users|releaseyear)\s+"?([^"]+)"?\s*$""")
    private val crcLine = Regex("""\bcrc\s+([a-fA-F0-9]{8})\b""")
    fun parseDat(lines: Sequence<String>, add: (Match) -> Unit) {
        var row: MutableMap<String, String>? = null
        for (line in lines) {
            val s = line.trim()
            if (s.startsWith("game (")) { row = mutableMapOf(); continue }
            val r = row ?: continue
            if (s == ")") {
                val name = r["comment"] ?: r["name"].orEmpty()
                if (name.isNotBlank()) add(Match(name, SecondScreenArt.Info("", r["releaseyear"].orEmpty(),
                    r["developer"].orEmpty(), r["publisher"].orEmpty(), r["genre"].orEmpty(),
                    r["users"].orEmpty(), ""), r["crc"].orEmpty()))
                row = null
            } else if (s.startsWith("rom ")) {
                crcLine.find(s)?.let { r["crc"] = it.groupValues[1].uppercase() }
            } else attr.matchEntire(s)?.let { r[it.groupValues[1]] = it.groupValues[2].trim() }
        }
    }

    fun merge(a: SecondScreenArt.Info?, b: SecondScreenArt.Info): SecondScreenArt.Info {
        if (a == null) return b
        return SecondScreenArt.Info(a.name.ifBlank { b.name }, a.year.ifBlank { b.year },
            a.developer.ifBlank { b.developer }, a.publisher.ifBlank { b.publisher },
            a.genre.ifBlank { b.genre }, a.players.ifBlank { b.players }, a.synopsis.ifBlank { b.synopsis })
    }

    private class Index {
        val names = HashMap<String, MutableList<Match>>()
        val checksums = HashMap<String, Match>()
        fun add(m: Match) {
            val list = names.getOrPut(clean(m.release)) { ArrayList() }
            val previous = list.indexOfFirst { it.release == m.release || (m.crc.isNotEmpty() && m.crc == it.crc) }
            val entry = if (previous < 0) m else list.removeAt(previous).let {
                Match(it.release, merge(it.info, m.info), it.crc.ifBlank { m.crc })
            }
            list.add(entry)
            if (entry.crc.isNotBlank()) {
                val old = checksums[entry.crc]
                checksums[entry.crc] = if (old == null) entry else old.copy(info = merge(old.info, entry.info))
            }
        }
    }

    private var active = ""
    private var index = Index()
    private var expires = 0L
    @Synchronized fun lookup(context: Context, platform: String, system: String, game: String,
                             crc: String? = null, online: Boolean = true): Match? {
        val prefs = ArtworkOptions.prefs(context)
        val db = prefs.getBoolean("gamedb", true)
        val dat = prefs.getBoolean("database", true)
        if (!db && !dat) return null
        val key = "$platform|$db|$dat|$online"
        if (active != key || expires < System.currentTimeMillis()) {
            val fresh = Index()
            fun read(name: String, url: String, tsv: Boolean) {
                val dir = File(context.filesDir, "ArtworkCatalog").apply { mkdirs() }
                val file = File(dir, "$platform-$name")
                if (online && (!file.exists() || System.currentTimeMillis() - file.lastModified() > 30L * 86400000)) {
                    runCatching { download(url, file) }
                }
                if (file.isFile) runCatching {
                    file.useLines { if (tsv) parseTsv(it, fresh::add) else parseDat(it, fresh::add) }
                }
            }
            if (db) gameDB[platform]?.let { id ->
                read("tsv", "https://github.com/niemasd/GameDB-$id/releases/latest/download/$id.data.tsv", true)
            }
            if (dat && system.isNotEmpty()) {
                val file = URLEncoder.encode(system, "UTF-8").replace("+", "%20")
                for (field in listOf("genre","releaseyear","developer","publisher","maxusers")) {
                    read(field, "https://raw.githubusercontent.com/libretro/libretro-database/master/metadat/$field/$file.dat", false)
                }
            }
            index = fresh
            active = key
            expires = System.currentTimeMillis() + 3600000
        }
        if (crc != null) index.checksums[crc]?.let { return it }
        val list = index.names[clean(game)] ?: return null
        val region = listOf("USA", "Europe", "Japan").firstOrNull { game.contains("($it", true) }
            ?: prefs.getString("region", "USA").orEmpty()
        return list.firstOrNull { it.release.equals(game, true) }
            ?: list.firstOrNull { it.release.contains("($region", true) && !it.release.contains("Virtual Console") }
            ?: list.firstOrNull { it.release.contains("(World", true) } ?: list.singleOrNull()
    }

    internal fun download(url: String, dest: File) {
        val c = URL(url).openConnection() as HttpURLConnection
        val temp = File(dest.path + ".part")
        try {
            c.connectTimeout = 4500
            c.readTimeout = 8000
            if (c.responseCode != 200) return
            c.inputStream.use { input ->
                temp.outputStream().buffered().use { output ->
                    val buf = ByteArray(32768)
                    var count = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        count += n
                        require(count <= 12 * 1024 * 1024)
                        output.write(buf, 0, n)
                    }
                }
            }
            if (temp.length() > 0) temp.renameTo(dest)
        } finally { c.disconnect(); temp.delete() }
    }
}
