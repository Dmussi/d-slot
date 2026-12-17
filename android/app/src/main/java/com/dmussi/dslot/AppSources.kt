package com.dmussi.dslot

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.util.Locale

/** An Obtainium HTML source's intermediate page: which link leads on. */
internal data class StoreLink(val filter: String, val byText: Boolean, val lastSegment: Boolean,
                    val reverse: Boolean, val skipSort: Boolean)

/** One app of an Obtainium list, with the settings Get Apps follows. */
internal data class StoreApp(
    val id: String,
    val name: String,
    val author: String,
    val url: String,
    val kind: String,
    val categories: List<String>,
    val about: String,
    val apkFilter: String,
    val invertFilter: Boolean,
    val prereleases: Boolean,
    val titleFilter: String,
    val trackOnly: Boolean,
    val allowIdChange: Boolean,
    val versionPattern: String,
    val matchGroup: String,
    val versionFromPage: Boolean,
    val linkFilter: String,
    val linksOutsideTags: Boolean,
    val lastSegment: Boolean,
    val reverseSort: Boolean,
    val skipSort: Boolean,
    val intermediate: List<StoreLink>,
    val headers: List<Pair<String, String>>,
    val apkIndex: Int,
)

/** An app's newest release: its version, APK (none: only tracked) and page. */
internal data class StoreRelease(val version: String, val apk: String?, val page: String)

/** Get Apps' parts that need no Android: lists, APK choice, versions. */
internal object AppSources {
    /** A list's address: GitHub's page of a file becomes its raw file. */
    fun listUrl(raw: String): String? {
        val url = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
        if (!url.startsWith("https://")) return null
        val m = Regex("""^https://github\.com/([^/]+)/([^/]+)/blob/(.+)$""").find(url)
        val fixed = if (m != null) {
            "https://raw.githubusercontent.com/${m.groupValues[1]}/${m.groupValues[2]}/${m.groupValues[3]}"
        } else url
        return fixed.takeIf { Regex("""^https://[\w.-]+\.[a-z]{2,}(/\S*)?$""", RegexOption.IGNORE_CASE).matches(it) }
    }

    /**
     * Apps Get Apps always offers, whatever lists are followed. RetroArch's
     * nightly build: the Android releases up to 1.22.2 are made without the
     * command interface the in-game Controls tab talks to, and the nightly
     * has it. Its dated files give the version; the newest sorts last.
     */
    const val NIGHTLY_PAGE = "https://buildbot.libretro.com/nightly/android/"
    const val NIGHTLY_APK = NIGHTLY_PAGE + "RetroArch_aarch64.apk"
    val BUILT_IN: String = JSONArray().put(JSONObject()
        .put("id", "com.retroarch.aarch64")
        .put("url", NIGHTLY_PAGE)
        .put("author", "buildbot.libretro.com")
        .put("name", "RetroArch Nightly (AArch64)")
        .put("overrideSource", "HTML")
        .put("categories", JSONArray().put("Emulator"))
        .put("additionalSettings", JSONObject()
            .put("about", "RetroArch's daily build. It has the Network Commands the in-game " +
                "Controls tab needs, which the 1.22.2 release leaves out. Installs over a RetroArch " +
                "from retroarch.com and keeps its settings")
            .put("customLinkFilterRegex", """/\d{4}-\d{2}-\d{2}-RetroArch_aarch64\.apk$""")
            .put("versionExtractionRegEx", """(\d{4}-\d{2}-\d{2})-RetroArch""")
            .put("matchGroupToUse", "$1")
            .put("sortByLastLinkSegment", true).toString())).toString()

    /** The category of the apps the player added by their address. */
    const val MY_APPS = "My apps"

    /** An app the player adds by its address, as an entry of Obtainium's
     *  format: a GitHub or Codeberg project, an F-Droid or IzzyOnDroid
     *  page, or any page with a link to the APK. Null for no address. */
    fun customEntry(raw: String): JSONObject? {
        val text = raw.trim()
        val url = if (text.startsWith("http://") || text.startsWith("https://")) text else "https://$text"
        if (!url.startsWith("https://") || url.any { it.isWhitespace() }) return null
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: return null
        if (!Regex("""[\w-]+(\.[\w-]+)+""").matches(host)) return null
        val parts = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        val entry = JSONObject().put("id", "").put("author", "")
            .put("categories", JSONArray().put(MY_APPS)).put("additionalSettings", "{}")
        when (host) {
            "github.com", "codeberg.org" -> {
                if (parts.size < 2) return null
                entry.put("url", "https://$host/${parts[0]}/${parts[1]}").put("name", parts[1])
                    .put("author", parts[0]).put("overrideSource", if (host == "github.com") "GitHub" else "Codeberg")
            }
            "f-droid.org", "apt.izzysoft.de" -> {
                val id = parts.lastOrNull { Regex("""[A-Za-z][\w]*(\.[\w]+)+""").matches(it) } ?: return null
                entry.put("url", url).put("name", id).put("id", id)
            }
            else -> entry.put("url", url).put("name", host).put("overrideSource", "HTML")
        }
        return entry
    }

    /** Obtainium's export ({"apps": [...]}) or a bare array of its apps. */
    fun parse(text: String): List<StoreApp> {
        val trimmed = text.trim()
        val array = if (trimmed.startsWith("[")) JSONArray(trimmed)
            else JSONObject(trimmed).getJSONArray("apps")
        return (0 until array.length()).mapNotNull { i -> runCatching { app(array.getJSONObject(i)) }.getOrNull() }
    }

    private fun settings(o: JSONObject): JSONObject = when (val s = o.opt("additionalSettings")) {
        is JSONObject -> s
        is String -> runCatching { JSONObject(s) }.getOrDefault(JSONObject())
        else -> JSONObject()
    }

    private fun app(o: JSONObject): StoreApp {
        val s = settings(o)
        val raw = o.getString("url")
        val stable = raw.trimEnd('/') == "https://buildbot.libretro.com/stable" &&
            s.optString("customLinkFilterRegex").contains("RetroArch_aarch64")
        val url = if (stable) raw.trimEnd('/') + "/" else raw
        val cats = o.optJSONArray("categories")?.let { a -> (0 until a.length()).map { a.getString(it) } }
            .orEmpty()
        val steps = s.optJSONArray("intermediateLink")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map {
                StoreLink(it.optString("customLinkFilterRegex"), it.optBoolean("filterByLinkText"),
                    it.optBoolean("sortByLastLinkSegment"), it.optBoolean("reverseSort"),
                    it.optBoolean("skipSort"))
            }
        }.orEmpty()
        val headers = s.optJSONArray("requestHeader")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("requestHeader") }
                .mapNotNull { h -> h.split(':', limit = 2).takeIf { it.size == 2 }
                    ?.let { it[0].trim() to it[1].trim() } }
                .filter { it.first.isNotBlank() }
        }.orEmpty()
        return StoreApp(
            id = if (stable) "com.retroarch.aarch64" else o.optString("id"),
            name = o.optString("name").ifBlank { s.optString("appName") }.ifBlank { url }.trim(),
            author = o.optString("author").ifBlank { s.optString("appAuthor") }.trim(),
            url = url,
            kind = o.optString("overrideSource").let { if (it == "null") "" else it },
            categories = cats,
            about = s.optString("about"),
            apkFilter = s.optString("apkFilterRegEx"),
            invertFilter = s.optBoolean("invertAPKFilter"),
            prereleases = s.optBoolean("includePrereleases"),
            titleFilter = s.optString("filterReleaseTitlesByRegEx"),
            trackOnly = s.optBoolean("trackOnly"),
            allowIdChange = o.optBoolean("allowIdChange"),
            versionPattern = s.optString("versionExtractionRegEx"),
            matchGroup = s.optString("matchGroupToUse"),
            versionFromPage = s.optBoolean("versionExtractWholePage"),
            linkFilter = s.optString("customLinkFilterRegex"),
            linksOutsideTags = s.optBoolean("matchLinksOutsideATags"),
            lastSegment = s.optBoolean("sortByLastLinkSegment"),
            reverseSort = s.optBoolean("reverseSort"),
            skipSort = s.optBoolean("skipSort"),
            intermediate = steps,
            headers = headers,
            apkIndex = o.optInt("preferredApkIndex", 0),
        )
    }

    private val ABI_WORDS = mapOf(
        "arm64-v8a" to listOf("arm64", "aarch64", "v8a", "armv8"),
        "armeabi-v7a" to listOf("armeabi", "v7a", "armv7", "arm32"),
        "x86_64" to listOf("x86_64", "x64", "amd64"),
        "x86" to listOf("x86"),
    )

    private fun abiOf(name: String): String? {
        val n = name.lowercase(Locale.ROOT)
        return ABI_WORDS.entries.firstOrNull { (_, words) -> words.any { it in n } }?.key
    }

    /** The APK among a release's files: Obtainium's filter, then this
     *  device's ABI (or a universal one), then the list's preferred index. */
    fun pickApk(files: List<Pair<String, String>>, filter: String, invert: Boolean,
                index: Int, abis: List<String>): String? {
        var apks = files.filter { it.first.lowercase(Locale.ROOT).endsWith(".apk") }
        if (filter.isNotBlank()) {
            val r = Regex(filter)
            apks = apks.filter { r.containsMatchIn(it.first) != invert }
        }
        if (apks.isNotEmpty() && abis.isNotEmpty()) {
            val fits = apks.filter { abiOf(it.first) == null || abiOf(it.first) in abis }
            val best = abis.firstNotNullOfOrNull { abi -> fits.filter { abiOf(it.first) == abi }.ifEmpty { null } }
            apks = best ?: fits.filter { abiOf(it.first) == null }
        }
        return (apks.getOrNull(index) ?: apks.firstOrNull())?.second
    }

    /** The version a pattern pulls out, with Obtainium's "$1.$2" groups. */
    fun version(app: StoreApp, text: String): String? {
        if (app.versionPattern.isBlank()) return null
        val m = runCatching { Regex(app.versionPattern).find(text) }.getOrNull() ?: return null
        val template = app.matchGroup.ifBlank { "$0" }
        return Regex("""\$(\d+)""").replace(template) { g ->
            m.groupValues.getOrNull(g.groupValues[1].toInt()).orEmpty()
        }.trim().ifBlank { null }
    }

    /** A page's links, absolute, with their text. */
    fun links(html: String, base: String, withText: Boolean, outsideTags: Boolean): List<Pair<String, String>> {
        val found = ArrayList<Pair<String, String>>()
        Regex("""<a\s[^>]*?href\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(html).forEach {
            found += it.groupValues[1] to it.groupValues[2].replace(Regex("<[^>]+>"), "").trim()
        }
        if (outsideTags) {
            // Also addresses with escaped slashes, as scripts and JSON write them.
            Regex("""https?:(?:\\?/){2}[^\s"'<>\\]+(?:\\/[^\s"'<>\\]+)*""").findAll(html)
                .forEach { found += it.value.replace("\\/", "/") to "" }
        }
        val root = URL(base)
        return found.mapNotNull { (href, text) ->
            runCatching { URL(root, href.replace("&amp;", "&")).toString() to text }.getOrNull()
        }.filter { it.first.startsWith("https://") }.distinctBy { it.first }
    }

    /** Obtainium's link order: newest last. */
    fun order(links: List<String>, lastSegment: Boolean, reverse: Boolean, skip: Boolean): List<String> {
        if (skip) return if (reverse) links.reversed() else links
        val key = { s: String -> if (lastSegment) s.trimEnd('/').substringAfterLast('/') else s }
        val sorted = links.sortedWith { a, b -> natural(key(a), key(b)) }
        return if (reverse) sorted.reversed() else sorted
    }

    private fun natural(a: String, b: String): Int {
        val split = Regex("""\d+|\D+""")
        val x = split.findAll(a).map { it.value }.toList()
        val y = split.findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val p = x[i]; val q = y[i]
            val c = if (p[0].isDigit() && q[0].isDigit()) {
                p.trimStart('0').length.compareTo(q.trimStart('0').length)
                    .takeIf { it != 0 } ?: p.trimStart('0').compareTo(q.trimStart('0'))
            } else p.compareTo(q)
            if (c != 0) return c
        }
        return x.size.compareTo(y.size)
    }

    /** Whether a release's version is past the installed one's: their
     *  numbers compared in turn ("v2.1" against "2.0.3-abc"). */
    fun newer(release: String, installed: String): Boolean {
        val a = Regex("""\d+""").findAll(release).map { it.value.toBigInteger() }.toList()
        val b = Regex("""\d+""").findAll(installed).map { it.value.toBigInteger() }.toList()
        if (a.isEmpty() || b.isEmpty()) return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrNull(i) ?: return false
            val y = b.getOrNull(i) ?: return true
            if (x != y) return x > y
        }
        return false
    }
}
