package com.dmussi.dslot

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Get Apps: emulators and other apps installed and updated from inside
 * D-Slot, the way Obtainium does, from JSON lists in Obtainium's export
 * format (the Obtainium Emulation Pack by default). Each app's newest APK
 * is found where its entry says: GitHub or Codeberg/Forgejo releases,
 * F-Droid or IzzyOnDroid, or a web page's links (Obtainium's HTML source,
 * with its link filters, intermediate pages and version patterns).
 */
internal object AppStore {
    const val EMULATION_PACK =
        "https://raw.githubusercontent.com/RJNY/Obtainium-Emulation-Pack/main/obtainium-emulation-pack-latest.json"
    private const val MAX_LIST = 4 * 1024 * 1024
    private const val MAX_PAGE = 3 * 1024 * 1024
    private const val MAX_APK = 1024L * 1024 * 1024
    private const val UA = "Obtainium/1.0 (D-Slot)"
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "dslot-get-apps").apply { priority = Thread.MIN_PRIORITY }
    }
    private val main = Handler(Looper.getMainLooper())

    // ---- Lists ---------------------------------------------------------

    private fun prefs(context: Context) =
        context.getSharedPreferences("get-apps-v1", Context.MODE_PRIVATE)

    fun sources(context: Context): List<String> =
        prefs(context).getString("sources", null)?.split('\n')?.filter { it.isNotBlank() }
            ?: listOf(EMULATION_PACK)

    private fun setSources(context: Context, list: List<String>) {
        prefs(context).edit().putString("sources", list.distinct().joinToString("\n")).apply()
    }

    fun addSource(context: Context, raw: String): Boolean {
        val url = AppSources.listUrl(raw.trim()) ?: return false
        setSources(context, sources(context) + url)
        return true
    }

    fun removeSource(context: Context, url: String) =
        setSources(context, sources(context) - url)

    fun resetSources(context: Context) = prefs(context).edit().remove("sources").apply()

    private fun cache(context: Context, url: String) =
        File(context.filesDir, "get-apps").apply { mkdirs() }
            .resolve(Integer.toHexString(url.hashCode()) + ".json")

    /** What an app goes by here: its package, or its address until an
     *  app added by address has shown which package it is. */
    /** Two entries may be one app from two places (RetroArch's release
     *  and its nightly): each keeps its own newest release. */
    private fun key(app: StoreApp): String = app.id + "|" + app.url

    // ---- My apps: added by their address -------------------------------

    private fun custom(context: Context): JSONArray =
        runCatching { JSONArray(prefs(context).getString("custom", "[]")) }.getOrDefault(JSONArray())

    private fun saveCustom(context: Context, entries: List<JSONObject>) {
        prefs(context).edit().putString("custom", JSONArray(entries).toString()).apply()
    }

    private fun customEntries(context: Context): List<JSONObject> =
        custom(context).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }

    private fun addCustom(context: Context, entry: JSONObject) =
        saveCustom(context, customEntries(context).filter { it.optString("url") != entry.optString("url") } + entry)

    private fun removeCustom(context: Context, url: String) =
        saveCustom(context, customEntries(context).filter { it.optString("url") != url })

    /** An app added by address turned out to be this package. */
    private fun setCustomId(context: Context, url: String, id: String) {
        saveCustom(context, customEntries(context).onEach { if (it.optString("url") == url) it.put("id", id) })
        listed = listed.map { if (it.url == url && it.id.isBlank()) it.copy(id = id) else it }
    }

    /** The apps of the lists kept from last time: no network. */
    fun kept(context: Context): List<StoreApp> = buildList {
        for (url in sources(context)) {
            val file = cache(context, url)
            if (file.isFile) runCatching { addAll(AppSources.parse(file.readText())) }
        }
        runCatching { addAll(AppSources.parse(custom(context).toString())) }
    }

    /**
     * Get Apps' page of the app whose package is one of `packages` (an
     * emulator LAUNCH WITH offers), to install it from there. `back` runs
     * when the page closes, or at once when no list has the app.
     */
    fun openFor(activity: Activity, name: String, packages: List<String>, back: () -> Unit) {
        DSlotToast.makeText(activity, "Looking for $name…", Toast.LENGTH_SHORT).show()
        worker.execute {
            val apps = kept(activity).filter { it.id in packages }.ifEmpty {
                runCatching { load(activity).first }.getOrDefault(emptyList()).filter { it.id in packages }
            }
            // The build the emulator's own list names first.
            val app = packages.firstNotNullOfOrNull { id -> apps.firstOrNull { it.id == id } }
            main.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                if (app != null) showApp(activity, app, back)
                else {
                    DSlotToast.makeText(activity, "$name isn't in your Get Apps lists. Add it in Apps > Get Apps.",
                        Toast.LENGTH_LONG).show()
                    back()
                }
            }
        }
    }

    /** Every source's apps, from the network, else the copy kept last time. */
    fun load(context: Context): Pair<List<StoreApp>, List<String>> {
        val apps = LinkedHashMap<String, StoreApp>()
        val failed = ArrayList<String>()
        for (url in sources(context)) {
            val file = cache(context, url)
            val text = runCatching { fetch(url, MAX_LIST).also { file.writeText(it) } }
                .getOrElse { if (file.isFile) file.readText() else { failed += url; null } }
                ?: continue
            runCatching { AppSources.parse(text) }.getOrElse { failed += url; emptyList() }
                .forEach { apps.putIfAbsent(it.id.ifBlank { it.url }, it) }
        }
        runCatching { AppSources.parse(custom(context).toString()) }.getOrDefault(emptyList())
            .forEach { apps.putIfAbsent(it.id.ifBlank { it.url }, it) }
        AppSources.parse(AppSources.BUILT_IN).forEach { apps.putIfAbsent("built-in:" + it.url, it) }
        return apps.values.sortedBy { it.name.lowercase(Locale.ROOT) } to failed
    }

    // ---- Network -------------------------------------------------------

    private fun open(url: String, headers: List<Pair<String, String>> = emptyList()): HttpURLConnection {
        require(url.startsWith("https://")) { "Only https" }
        var current = URL(url)
        repeat(6) {
            val c = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 20_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = c.responseCode
            if (code in 300..399) {
                val next = c.getHeaderField("Location") ?: error("Redirect without a place")
                c.disconnect()
                current = URL(current, next)
                require(current.protocol == "https") { "Only https" }
            } else {
                if (code != 200) { c.disconnect(); error("HTTP $code") }
                return c
            }
        }
        error("Too many redirects")
    }

    fun fetch(url: String, limit: Int, headers: List<Pair<String, String>> = emptyList()): String {
        val c = open(url, headers)
        try {
            c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    require(out.size() + n <= limit) { "Too large" }
                    out.write(buf, 0, n)
                }
                return out.toString("UTF-8")
            }
        } finally { c.disconnect() }
    }

    // ---- Releases ------------------------------------------------------

    /** The app's newest release and APK. */
    fun latest(app: StoreApp): StoreRelease {
        val u = Uri.parse(app.url)
        val host = u.host?.lowercase(Locale.ROOT).orEmpty()
        val parts = u.pathSegments
        return when {
            app.kind.equals("GitHub", true) || host == "github.com" -> {
                require(parts.size >= 2) { "Not a GitHub repository" }
                forge(app, "https://api.github.com/repos/${parts[0]}/${parts[1]}/releases?per_page=25",
                    "https://github.com/${parts[0]}/${parts[1]}/releases")
            }
            app.kind.equals("Codeberg", true) || app.kind.equals("Forgejo", true) ||
                app.kind.equals("Gitea", true) || host == "codeberg.org" -> {
                require(parts.size >= 2) { "Not a repository" }
                forge(app, "https://$host/api/v1/repos/${parts[0]}/${parts[1]}/releases?limit=25",
                    "https://$host/${parts[0]}/${parts[1]}/releases")
            }
            host == "f-droid.org" || host == "apt.izzysoft.de" -> fdroid(app, host)
            // RetroArch's nightly: its dated file, else the one that is
            // always the newest (the page's list may not be readable).
            app.url == AppSources.NIGHTLY_PAGE -> runCatching { html(app) }.getOrElse {
                StoreRelease("nightly", AppSources.NIGHTLY_APK, app.url)
            }
            else -> html(app)
        }
    }

    private fun forge(app: StoreApp, api: String, page: String): StoreRelease {
        val releases = JSONArray(fetch(api, MAX_PAGE))
        val title = app.titleFilter.takeIf { it.isNotBlank() }?.let { Regex(it) }
        for (i in 0 until releases.length()) {
            val r = releases.getJSONObject(i)
            if (r.optBoolean("draft")) continue
            if (r.optBoolean("prerelease") && !app.prereleases) continue
            val name = r.optString("name")
            if (title != null && !title.containsMatchIn(name)) continue
            val assets = r.optJSONArray("assets") ?: JSONArray()
            val files = (0 until assets.length()).map { assets.getJSONObject(it) }
                .map { it.optString("name") to it.optString("browser_download_url") }
            val apk = AppSources.pickApk(files, app.apkFilter, app.invertFilter, app.apkIndex,
                Build.SUPPORTED_ABIS.toList())
            if (apk == null && !app.trackOnly) continue
            val tag = r.optString("tag_name").ifBlank { name }
            val version = AppSources.version(app, tag) ?: tag
            return StoreRelease(version, apk, r.optString("html_url").ifBlank { page })
        }
        error("No release with an APK")
    }

    private fun fdroid(app: StoreApp, host: String): StoreRelease {
        val id = app.id.ifBlank { Uri.parse(app.url).lastPathSegment.orEmpty() }
        val base = if (host == "f-droid.org") "https://f-droid.org" else "https://apt.izzysoft.de/fdroid"
        val info = JSONObject(fetch("$base/api/v1/packages/$id", MAX_PAGE))
        val code = info.getLong("suggestedVersionCode")
        val packages = info.optJSONArray("packages") ?: JSONArray()
        val name = (0 until packages.length()).map { packages.getJSONObject(it) }
            .firstOrNull { it.optLong("versionCode") == code }?.optString("versionName")
        return StoreRelease(name ?: code.toString(), "$base/repo/${id}_$code.apk", app.url)
    }

    private fun html(app: StoreApp): StoreRelease {
        var page = app.url
        var text = fetch(page, MAX_PAGE, app.headers)
        for (step in app.intermediate) {
            val links = AppSources.links(text, page, step.byText, app.linksOutsideTags)
                .filter { Regex(step.filter).containsMatchIn(if (step.byText) it.second else it.first) }
            val next = AppSources.order(links.map { it.first }, step.lastSegment, step.reverse, step.skipSort)
                .lastOrNull() ?: error("No link to follow")
            page = next
            text = fetch(page, MAX_PAGE, app.headers)
        }
        val filter = app.linkFilter.ifBlank { """\.apk(\?|$)""" }
        fun matching(outsideTags: Boolean) = AppSources.links(text, page, false, outsideTags).map { it.first }
            .filter { Regex(filter).containsMatchIn(it) }
            .let { l -> if (app.apkFilter.isBlank()) l else l.filter {
                Regex(app.apkFilter).containsMatchIn(it) != app.invertFilter } }
        // The page's links; when none fits, any address written on the page
        // (a link its markup hides from the first reading).
        val links = matching(app.linksOutsideTags).ifEmpty { matching(true) }
        val apk = AppSources.order(links, app.lastSegment, app.reverseSort, app.skipSort).lastOrNull()
        if (apk == null && !app.trackOnly) {
            val all = AppSources.links(text, page, false, true).size
            error("No APK link on the page: $all links in ${text.length / 1024} KB from ${java.net.URI(page).host}")
        }
        val version = AppSources.version(app, if (app.versionFromPage) text else apk.orEmpty())
            ?: apk?.substringAfterLast('/') ?: "?"
        return StoreRelease(version, apk, page)
    }

    // ---- This device ---------------------------------------------------

    fun installed(context: Context, id: String): Pair<String, Long>? = runCatching {
        val info = context.packageManager.getPackageInfo(id, 0)
        (info.versionName ?: "") to info.longVersionCode
    }.getOrNull()

    /** The release this app was last installed from by Get Apps. */
    private fun installedFrom(context: Context, id: String): Pair<String, Long>? {
        val p = prefs(context)
        val v = p.getString("from_$id", null) ?: return null
        return v to p.getLong("code_$id", -1)
    }

    fun updateAvailable(context: Context, app: StoreApp, release: StoreRelease): Boolean {
        val (name, code) = installed(context, app.id) ?: return false
        val from = installedFrom(context, app.id)
        if (from != null && from.second == code) return from.first != release.version
        return AppSources.newer(release.version, name)
    }

    // ---- Install -------------------------------------------------------

    private fun download(context: Context, app: StoreApp, release: StoreRelease, progress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, "slot-updates/apps").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = dir.resolve("${app.id.ifBlank { "app" }.replace(Regex("[^\\w.]"), "_")}.apk")
        val c = open(release.apk ?: error("No APK"), app.headers)
        try {
            val total = c.contentLengthLong
            require(total < 0 || total <= MAX_APK) { "Too large" }
            var count = 0L
            var shown = -1
            c.inputStream.use { input ->
                FileOutputStream(file).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        count += n
                        require(count <= MAX_APK) { "Too large" }
                        out.write(buf, 0, n)
                        if (total > 0) {
                            val p = (count * 100 / total).toInt()
                            if (p != shown) { shown = p; main.post { progress(p) } }
                        }
                    }
                    out.fd.sync()
                }
            }
        } finally { c.disconnect() }
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
            ?: run { file.delete(); error("Not an Android app") }
        if (app.id.isNotBlank() && info.packageName != app.id && !app.allowIdChange) {
            file.delete()
            error("The APK is ${info.packageName}, not ${app.id}")
        }
        if (app.id.isBlank()) setCustomId(context, app.url, info.packageName)
        prefs(context).edit().putString("pending_${info.packageName}", release.version)
            .putLong("pendingcode_${info.packageName}", info.longVersionCode).apply()
        return file
    }

    /** Called when D-Slot comes back: an install Get Apps started that
     *  went through remembers its release. */
    fun noteInstalls(context: Context) {
        val p = prefs(context)
        val e = p.edit()
        for (key in p.all.keys.filter { it.startsWith("pending_") }) {
            val id = key.removePrefix("pending_")
            val code = p.getLong("pendingcode_$id", -1)
            if (installed(context, id)?.second == code) {
                e.putString("from_$id", p.getString(key, "")).putLong("code_$id", code)
                e.remove(key).remove("pendingcode_$id")
            }
        }
        e.apply()
    }

    private fun startInstaller(activity: Activity, file: File) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", file)
        activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    private fun mayInstall(activity: Activity): Boolean {
        if (activity.packageManager.canRequestPackageInstalls()) return true
        DSlotToast.makeText(activity, "Allow D-Slot to install apps, then press Install again.",
            Toast.LENGTH_LONG).show()
        runCatching {
            activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")))
        }
        return false
    }

    // ---- Windows -------------------------------------------------------

    private const val ALL = "All"
    private const val INSTALLED = "Installed"
    private const val UPDATES = "Updates"
    private var listed: List<StoreApp> = emptyList()
    /** Written by the worker's update check, read on the UI thread. */
    private val found = java.util.concurrent.ConcurrentHashMap<String, StoreRelease>()

    /** Library > Get Apps. [onClose] when its last window closes. */
    fun openWindow(activity: Activity, onClose: () -> Unit) {
        noteInstalls(activity)
        DSlotToast.makeText(activity, "Loading apps…", Toast.LENGTH_SHORT).show()
        worker.execute {
            val (apps, failed) = load(activity)
            main.post {
                if (activity.isFinishing) return@post onClose()
                listed = apps
                val note = if (failed.isEmpty()) "" else " ${failed.size} list(s) couldn't load."
                showList(activity, ALL, note, onClose)
            }
        }
    }

    private fun categories(): List<String> =
        listOf(ALL, INSTALLED, UPDATES) + listed.flatMap { it.categories }.distinct().sorted()

    private fun showList(activity: Activity, category: String, note: String, onClose: () -> Unit) {
        val shown = when (category) {
            ALL -> listed
            INSTALLED -> listed.filter { installed(activity, it.id) != null }
            UPDATES -> listed.filter { a -> found[key(a)]?.let { updateAvailable(activity, a, it) } == true }
            else -> listed.filter { category in it.categories }
        }
        var replaced = false
        val message = "${category.uppercase(Locale.ROOT)}: ${shown.size} apps from " +
            "${sources(activity).size} list(s).$note"
        val dialog = DSlotModalDialog(activity, "GET APPS", message,
            onDismiss = { if (!replaced) onClose() })
        fun swap(to: String) {
            replaced = true
            dialog.dismiss()
            showList(activity, to, "", onClose)
        }
        val cats = categories()
        val at = cats.indexOf(category).coerceAtLeast(0)
        for (app in shown) {
            val have = installed(activity, app.id)
            val release = found[key(app)]
            val state = when {
                have == null -> ""
                release != null && updateAvailable(activity, app, release) -> "   UPDATE"
                else -> "   INSTALLED"
            }
            dialog.addRow(app.name + state) {
                replaced = true
                dialog.dismiss()
                showApp(activity, app) { showList(activity, category, "", onClose) }
            }
        }
        if (category == INSTALLED || category == UPDATES) {
            dialog.addButton("CHECK FOR UPDATES") {
                dialog.setBusy(true)
                dialog.setMessage("Checking ${listed.count { installed(activity, it.id) != null }} installed apps…")
                worker.execute {
                    for (app in listed.filter { installed(activity, it.id) != null }) {
                        runCatching { latest(app) }.onSuccess { found[key(app)] = it }
                    }
                    main.post { if (dialog.isShowing()) swap(UPDATES) }
                }
            }
        }
        dialog.addButton("ADD AN APP") {
            replaced = true
            dialog.dismiss()
            showAdd(activity, { showList(activity, AppSources.MY_APPS, "", onClose) }) {
                showList(activity, category, "", onClose)
            }
        }
        dialog.addButton("APP LISTS") {
            replaced = true
            dialog.dismiss()
            showSources(activity) { showList(activity, category, "", onClose) }
        }
        dialog.setShoulders(cats[(at - 1 + cats.size) % cats.size].uppercase(Locale.ROOT),
            cats[(at + 1) % cats.size].uppercase(Locale.ROOT),
            { swap(cats[(at - 1 + cats.size) % cats.size]) },
            { swap(cats[(at + 1) % cats.size]) })
        dialog.show()
        dialog.focusFirst()
    }

    private fun showApp(activity: Activity, app: StoreApp, back: () -> Unit) {
        val have = installed(activity, app.id)
        val head = buildString {
            append(app.name)
            if (app.author.isNotBlank()) append(" by ").append(app.author)
            if (app.about.isNotBlank()) append(". ").append(app.about.trim().trimEnd('.')).append('.')
            append(if (have != null) " Installed: ${have.first.ifBlank { "yes" }}." else " Not installed.")
        }
        var replaced = false
        val dialog = DSlotModalDialog(activity, "GET APPS", "$head Looking for the newest release…",
            onDismiss = { if (!replaced) back() })
        var release: StoreRelease? = null
        val action = dialog.addButton(if (have == null) "INSTALL" else "REINSTALL") {
            val r = release ?: return@addButton
            if (r.apk == null) {
                runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.page))) }
                return@addButton
            }
            if (!mayInstall(activity)) return@addButton
            dialog.setBusy(true)
            dialog.setMessage("$head Downloading ${r.version}…")
            worker.execute {
                val result = runCatching {
                    download(activity, app, r) { p -> dialog.setMessage("$head Downloading ${r.version}: $p%") }
                }
                main.post {
                    dialog.setBusy(false)
                    result.onSuccess {
                        dialog.setMessage("$head ${r.version} downloaded.")
                        startInstaller(activity, it)
                    }.onFailure { dialog.setError(it.message ?: "Download failed") }
                }
            }
        }
        action.isEnabled = false
        if (have != null) {
            activity.packageManager.getLaunchIntentForPackage(app.id)?.let { launch ->
                dialog.addButton("OPEN") {
                    runCatching { activity.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
        }
        dialog.addButton("PROJECT PAGE") {
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(app.url))) }
        }
        if (AppSources.MY_APPS in app.categories) {
            // Only leaves the list: an installed app stays installed.
            dialog.addButton("REMOVE FROM MY APPS") {
                removeCustom(activity, app.url)
                listed = listed.filter { it !== app && it.url != app.url }
                dialog.dismiss()
            }
        }
        dialog.addButton("BACK") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
        worker.execute {
            val result = runCatching { latest(app) }
            main.post {
                if (!dialog.isShowing()) return@post
                result.onSuccess { r ->
                    release = r
                    found[key(app)] = r
                    val update = have != null && updateAvailable(activity, app, r)
                    action.text = when {
                        r.apk == null -> "OPEN RELEASE PAGE"
                        have == null -> "INSTALL ${r.version}"
                        update -> "UPDATE TO ${r.version}"
                        else -> "REINSTALL ${r.version}"
                    }
                    action.isEnabled = true
                    action.alpha = 1f
                    dialog.setMessage("$head Newest: ${r.version}." +
                        if (app.trackOnly) " This one is only tracked: get it from its page." else "")
                    if (update || have == null) action.requestFocus()
                }.onFailure {
                    action.text = "OPEN RELEASE PAGE"
                    release = StoreRelease("?", null, app.url)
                    action.isEnabled = true
                    dialog.setMessage("$head Couldn't find its newest release (${it.message}).")
                }
            }
        }
    }

    /** ADD AN APP: an app of the player's own, by its address. It is
     *  looked up before it is kept, so a wrong address says so at once. */
    private fun showAdd(activity: Activity, added: () -> Unit, back: () -> Unit) {
        var done = false
        val dialog = DSlotModalDialog(activity, "ADD APP",
            "Type the app's address: a GitHub or Codeberg project (github.com/owner/app), an F-Droid page, " +
                "or a page with a link to its APK. It joins My apps and is checked for updates like the rest.",
            onDismiss = { if (done) added() else back() })
        val field = dialog.addInput("ADDRESS", "github.com/owner/app")
        dialog.addButton("ADD") {
            val entry = AppSources.customEntry(field.text?.toString().orEmpty())
            val app = entry?.let { e -> runCatching { AppSources.parse("[$e]").firstOrNull() }.getOrNull() }
            if (entry == null || app == null) {
                dialog.setError("That isn't an app's address. Try github.com/owner/app.")
                return@addButton
            }
            if (listed.any { it.url == app.url }) {
                dialog.setError("${app.name} is already in the list.")
                return@addButton
            }
            dialog.setBusy(true)
            dialog.setMessage("Looking for ${app.name}'s newest release…")
            worker.execute {
                val result = runCatching { latest(app) }
                main.post {
                    if (!dialog.isShowing()) return@post
                    dialog.setBusy(false)
                    result.onSuccess { release ->
                        if (release.apk == null) {
                            dialog.setError("No APK found there. Check the address.")
                            return@onSuccess
                        }
                        addCustom(activity, entry)
                        found[key(app)] = release
                        listed = (listed + app).sortedBy { it.name.lowercase(Locale.ROOT) }
                        done = true
                        dialog.dismiss()
                    }.onFailure {
                        dialog.setError("Couldn't find an app there (${it.message}). Check the address.")
                    }
                }
            }
        }
        dialog.addButton("CANCEL") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }

    private fun showSources(activity: Activity, back: () -> Unit) {
        val list = sources(activity)
        var replaced = false
        val dialog = DSlotModalDialog(activity, "APP LISTS",
            "Obtainium JSON lists Get Apps reads. A removes one; add another by its address " +
                "(a GitHub page of a .json file works too).",
            onDismiss = { if (!replaced) back() })
        fun again() { replaced = true; dialog.dismiss(); showSources(activity, back) }
        for (url in list) {
            dialog.addRow("REMOVE  " + url.removePrefix("https://")) {
                removeSource(activity, url)
                again()
            }
        }
        val field = dialog.addInput("ADD A LIST", "https://…/apps.json")
        dialog.addButton("ADD LIST") {
            if (addSource(activity, field.text.toString())) again()
            else dialog.setError("That isn't a web address of a JSON list.")
        }
        if (EMULATION_PACK !in list) {
            dialog.addButton("ADD OBTAINIUM EMULATION PACK") {
                setSources(activity, list + EMULATION_PACK)
                again()
            }
        }
        dialog.addButton("DONE") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }
}
