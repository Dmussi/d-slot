package com.dmussi.dslot

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground-only: never schedules JobScheduler/alarms, wakes the device, or
 * interrupts libretro. Release notes, update check and installer are explicit
 * controller actions; discovery is due only once in 24 hours.
 */
internal class DSlotUpdater(private val context: Context, private val notify: (Int, String) -> Unit) {
    companion object {
        const val CURRENT = 0
        const val AVAILABLE = 1
        const val CHECKING = 2
        const val DOWNLOADING = 3
        const val FAILED = 4
        const val READY = 5
        private const val TAG = "DSlotUpdater"

        // D-Slot: its own releases (the fork APK workflow publishes one a build).
        private const val API = "https://api.github.com/repos/Dmussi/d-slot/releases?per_page=20"
        private const val RELEASES = "https://github.com/Dmussi/d-slot/releases/"
        private const val MAX_APK = 150L * 1024 * 1024
        private val worker = Executors.newSingleThreadExecutor { task ->
            Thread(task, "dslot-updater").apply { priority = Thread.MIN_PRIORITY }
        }

        private fun allowedAsset(raw: String): Boolean {
            val u = runCatching { URL(raw) }.getOrNull() ?: return false
            return u.protocol == "https" &&
                u.host.equals("github.com", true) &&
                DSlotUpdatePolicy.assetPath(u.path) &&
                !u.path.contains("..") && u.query == null && u.ref == null
        }

        private fun bytes(url: String, limit: Int): ByteArray {
            val allowed = url == API || allowedAsset(url)
            require(allowed) { "Unexpected release URL" }
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 12_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "dslot-update")
            }
            return try {
                val status = connection.responseCode
                if (status != 200) {
                    // Retry only transient service/rate-limit failures;
                    // permanent errors must not hammer the GitHub API.
                    if (status == 429 || status in 500..599) {
                        throw IOException("GitHub HTTP $status")
                    }
                    error("GitHub HTTP $status")
                }
                connection.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        require(out.size() + read <= limit) { "Release metadata too large" }
                        out.write(buffer, 0, read)
                    }
                    out.toByteArray()
                }
            } finally { connection.disconnect() }
        }
    }

    /** [notes]: what's new in it and every release since this one, newest first. */
    private data class Release(val version: String, val page: String, val apk: String, val sha: String,
                               val notes: String = "")
    private val prefs = context.getSharedPreferences("dslot-updater-v1", Context.MODE_PRIVATE)
    /** The download's progress, 0 to 100, on the main thread (Siham
     *  2026-11-15: 45 MB with only "DOWNLOADING..." felt stuck). */
    var onProgress: (Int) -> Unit = {}
    private val running = AtomicBoolean(false)
    private var latest: Release? = null

    private fun version() = context.packageManager.getPackageInfo(
        context.packageName, 0).versionName.orEmpty()

    fun enabled(): Boolean = prefs.getBoolean("enabled", true)
    fun toggle(): Boolean {
        val value = !enabled()
        prefs.edit().putBoolean("enabled", value).apply()
        return value
    }

    private fun publish(status: Int, text: String = "") {
        Handler(Looper.getMainLooper()).post { notify(status, text.take(48)) }
    }

    private fun network(): Boolean = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val caps = manager.getNetworkCapabilities(manager.activeNetwork)
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(false)

    fun onForeground() {
        // Cached metadata must be tied to the installed version that fetched it.
        if (prefs.getString("installed", "") == version()) {
            val name = prefs.getString("latest", "").orEmpty()
            val page = prefs.getString("page", "").orEmpty()
            val apk = prefs.getString("apk", "").orEmpty()
            val sha = prefs.getString("sha", "").orEmpty()
            if (DSlotUpdatePolicy.newer(name, version()) &&
                DSlotUpdatePolicy.releasePage(page) && allowedAsset(apk) &&
                sha.matches(Regex("[0-9a-fA-F]{64}"))) {
                latest = Release(name, page, apk, sha, prefs.getString("notes", "").orEmpty())
            }
        }
        publish(if (latest == null) CURRENT else AVAILABLE, latest?.version ?: version())
        check(false)
    }

    fun refreshVisibleStatus() {
        publish(if (latest == null) CURRENT else AVAILABLE, latest?.version ?: version())
    }

    /**
     * A manual button press is never failed just because Android has not yet
     * marked a freshly-connected Wi-Fi as VALIDATED. Do the brief readiness
     * wait/retries on the existing low-priority worker, never on the UI thread.
     */
    private fun findReleaseWithRetry(): Release? {
        for (attempt in 1..3) {
            if (!network()) {
                if (attempt == 3) throw IOException("Android Internet network not yet validated")
                Log.i(TAG, "Network not yet validated, waiting before GitHub check (attempt $attempt)")
                Thread.sleep(attempt * 650L)
                continue
            }
            try {
                return findRelease()
            } catch (error: IOException) {
                if (attempt == 3) throw error
                Log.w(TAG, "Transient GitHub update check failure; retry $attempt/2", error)
                Thread.sleep(attempt * 650L)
            }
        }
        throw IOException("Unable to check GitHub release metadata")
    }

    fun check(manual: Boolean) {
        if (!manual && !enabled()) return
        // Automatic checks wait for a validated network; explicit checks may
        // start during Android's brief network-validation window.
        if (!manual && !network()) return
        val now = System.currentTimeMillis()
        if (!manual && !DSlotUpdatePolicy.due(now, prefs.getLong("success", 0L),
                prefs.getLong("failure", 0L))) return
        if (!running.compareAndSet(false, true)) return
        publish(CHECKING)
        worker.execute {
            try {
                val found = findReleaseWithRetry()
                prefs.edit().putLong("success", System.currentTimeMillis())
                    .remove("failure").apply()
                latest = found
                if (found != null) {
                    prefs.edit().putString("installed", version())
                        .putString("latest", found.version).putString("page", found.page)
                        .putString("apk", found.apk).putString("sha", found.sha)
                        .putString("notes", found.notes).apply()
                    publish(AVAILABLE, found.version)
                } else {
                    prefs.edit().remove("latest").remove("page").remove("apk")
                        .remove("sha").remove("notes").apply()
                    publish(CURRENT, version())
                }
            } catch (error: Exception) {
                Log.w(TAG, "Update check failed after readiness/retry checks", error)
                prefs.edit().putLong("failure", System.currentTimeMillis()).apply()
                val cached = latest
                publish(if (cached == null) FAILED else AVAILABLE, cached?.version.orEmpty())
            } finally { running.set(false) }
        }
    }

    private fun findRelease(): Release? {
        val all = JSONArray(String(bytes(API, 768 * 1024)))
        var best: Release? = null
        // What's new in every release newer than this build, for the update window.
        val notes = ArrayList<Pair<String, String>>()
        for (i in 0 until all.length()) {
            val release = all.optJSONObject(i) ?: continue
            if (release.optBoolean("draft")) continue
            val tag = release.optString("tag_name")
            val next = DSlotUpdatePolicy.tagVersion(tag) ?: continue
            if (!DSlotUpdatePolicy.eligible(version(), next,
                    release.optBoolean("prerelease"))) continue
            notes += next to release.optString("body").take(8_000)
            if (best != null && !DSlotUpdatePolicy.newer(next, best.version)) continue
            val page = release.optString("html_url")
            if (!DSlotUpdatePolicy.releasePage(page)) continue
            val assets = release.optJSONArray("assets") ?: continue
            var apk = ""
            var checksumUrl = ""
            var digest = ""
            var rank = 0
            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                val name = asset.optString("name")
                val uri = asset.optString("browser_download_url")
                if (!allowedAsset(uri)) continue
                if (name == "SHA256SUMS.txt") checksumUrl = uri
                val r = DSlotUpdatePolicy.apkRank(name, next)
                if (r > rank) {
                    rank = r
                    apk = uri
                    digest = asset.optString("digest").removePrefix("sha256:").lowercase()
                }
            }
            if (apk.isBlank()) continue
            var sha = digest.takeIf { it.matches(Regex("[a-f0-9]{64}")) }
            if (sha == null && checksumUrl.isNotBlank()) {
                val expectedName = apk.substringAfterLast('/')
                val sumText = String(bytes(checksumUrl, 32 * 1024))
                sha = sumText.lineSequence().mapNotNull {
                    val parts = Regex("""^([0-9a-fA-F]{64})\s+\*?(\S+)$""")
                        .matchEntire(it.trim()) ?: return@mapNotNull null
                    parts.groupValues[1].lowercase()
                        .takeIf { _ -> parts.groupValues[2] == expectedName }
                }.firstOrNull()
            }
            if (sha == null) continue
            best = Release(next, page, apk, sha)
        }
        return best?.copy(notes = DSlotUpdatePolicy.changelog(notes))
    }

    /** What's new in the update offered, and in every build since this one. */
    fun notes(): String = latest?.notes.orEmpty()

    fun openNotes() {
        val url = latest?.page ?: RELEASES
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    /** About's update: the release page, in the browser (Diego
     *  2026-12-13). D-Slot no longer downloads or installs its own APK:
     *  Google Play Protect warned "This app can install potentially harmful
     *  apps without your permission" over the install permission that took.
     *  The player downloads the APK from the page and installs it with
     *  Android's own prompts. */
    fun openReleasePage() {
        val url = latest?.page ?: (RELEASES + "latest")
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Log.w(TAG, "No browser for $url", it) }
    }
}
