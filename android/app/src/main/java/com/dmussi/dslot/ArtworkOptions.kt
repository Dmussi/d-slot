package com.dmussi.dslot

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.util.concurrent.atomic.AtomicBoolean

internal object ArtworkOptions {
    fun prefs(c: Context) = c.getSharedPreferences("artwork_sources", Context.MODE_PRIVATE)
    fun enabled(c: Context, key: String) = prefs(c).getBoolean(key, true)
    fun network(c: Context, manual: Boolean = false): Boolean {
        if (!manual && !enabled(c, "auto")) return false
        val manager = c.getSystemService(ConnectivityManager::class.java) ?: return false
        val net = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return net.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (!prefs(c).getBoolean("wifi", false) || net.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
    }

    fun controls(a: Activity, d: DSlotModalDialog, simple: Boolean = false) {
        val p = prefs(a)
        fun toggle(key: String, label: String, default: Boolean = true) {
            d.addChoice(label, listOf("Off", "On"), if (p.getBoolean(key, default)) 1 else 0) {
                p.edit().putBoolean(key, it == 1).apply()
            }
        }
        fun select(key: String, label: String, values: List<String>) {
            d.addChoice(label, values, values.indexOf(p.getString(key, values.first())).coerceAtLeast(0)) {
                p.edit().putString(key, values[it]).apply()
            }
        }
        toggle("auto", "AUTOMATIC SCRAPING")
        toggle("wifi", "WI-FI ONLY", false)
        if (simple) return
        select("region", "PREFERRED REGION", listOf("USA", "Europe", "Japan"))
        select("language", "INFO LANGUAGE", listOf("en", "es", "pt", "fr", "de", "it", "ja"))
        d.addSection("SOURCES")
        toggle("ss", "SCREENSCRAPER")
        toggle("libretro", "LIBRETRO IMAGES")
        toggle("tdb", "GAMETDB")
        toggle("gamedb", "NIEMA’S GAMEDB")
        toggle("database", "LIBRETRO DATABASE")
        d.addSection("DOWNLOAD MEDIA")
        toggle("labels", "CARTRIDGE LABELS")
        val fallback = java.io.File(a.filesDir, "FallbackLabels")
        d.addChoice("MISSING LABELS", listOf("Handwriting", "Use covers"),
            if (p.getBoolean("coversAsLabels", false)) 1 else 0) { index ->
            p.edit().putBoolean("coversAsLabels", index == 1).apply()
            val marker = java.io.File(fallback, ".enabled")
            runCatching {
                if (index == 1) { fallback.mkdirs(); marker.createNewFile() } else marker.delete()
            }
            d.setMessage("Run Scrape Missing Artwork to prepare covers. Existing labels always take priority. Restart to refresh cached carts.")
        }
        toggle("BOX", "BOX ART")
        toggle("3d", "PREFER 3D BOXES")
        toggle("LOGO", "GAME LOGOS")
        toggle("SCREENSHOT", "SCREENSHOTS")
        toggle("TITLE", "TITLE SCREENS")
    }

    private val running = AtomicBoolean()
    fun scan(a: Activity, d: DSlotModalDialog, review: Boolean) {
        if (!review && !network(a, true)) {
            d.setError("Connect to the internet and check Wi-Fi only in Artwork.")
            return
        }
        if (!running.compareAndSet(false, true)) { d.setError("An artwork scan is already running."); return }
        val stop = AtomicBoolean()
        val window = DSlotModalDialog(a, "ARTWORK", "Reading the library…", onDismiss = { stop.set(true) })
        window.addButton("BACK") { window.dismiss() }
        window.show()
        if (!review && enabled(a, "labels")) (a as? MainActivity)?.requestArtworkRefresh()
        Thread({
            try {
                val games = CartStudioCatalog.games(a, true).sortedBy { it.platform }
                val missing = mutableListOf<CartStudioCatalog.Rom>()
                var found = 0
                for ((i, rom) in games.withIndex()) {
                    if (stop.get() || a.isDestroyed) return@Thread
                    if (!review) {
                        if (!network(a, true)) error("Network unavailable. Check Wi-Fi settings.")
                        a.runOnUiThread { if (!stop.get()) window.setMessage("${i+1} of ${games.size}  ·  ${rom.title}\nBack stops the scan.") }
                        val crc = CartStudioCatalog.cached(a, rom)?.hex
                        for (kind in SecondScreenArt.Kind.values()) {
                            if (stop.get()) return@Thread
                            val image = SecondScreenArt.picture(a, kind, rom.platform, rom.uri, true, crc)
                            if (kind == SecondScreenArt.Kind.BOX && image != null &&
                                prefs(a).getBoolean("coversAsLabels", false) &&
                                !CartLabelPaths.file(a.filesDir, rom.uri).exists()) {
                                val fallback = java.io.File(a.filesDir, "FallbackLabels").apply { mkdirs() }
                                val target = java.io.File(fallback, GameKeys.key(rom.uri) + ".png")
                                runCatching {
                                    val temp = java.io.File(fallback, target.name + ".part")
                                    image.copyTo(temp, overwrite = true)
                                    if (temp.renameTo(target)) a.runOnUiThread {
                                        if (!a.isDestroyed) (a as? MainActivity)?.nativeReloadCartLabel(rom.uri)
                                    }
                                }
                            }
                        }
                        SecondScreenArt.info(a, rom.platform, rom.uri, true, crc)
                    }
                    if (SecondScreenArt.hasPicture(a, rom.platform, rom.uri)) found++ else missing.add(rom)
                }
                a.runOnUiThread {
                    if (stop.get()) return@runOnUiThread
                    window.setMessage("$found of ${games.size} games have cached pictures. ${missing.size} without pictures.")
                    if (missing.isNotEmpty()) {
                        var page = 0
                        val rows = mutableListOf<android.widget.TextView>()
                        fun show() {
                            rows.forEach { window.removeRow(it) }
                            rows.clear()
                            for (rom in missing.drop(page * 30).take(30)) {
                                rows.add(window.addRow("${rom.title}  ·  ${rom.platform}") {
                                    GameScrape.open(a, rom.uri, rom.platform, rom.title,
                                        { (a as? MainActivity)?.nativeReloadCartLabel(it) }, {})
                                })
                            }
                            if (page > 0) rows.add(window.addRow("PREVIOUS") { page--; show() })
                            if ((page + 1) * 30 < missing.size) rows.add(window.addRow("NEXT") { page++; show() })
                            rows.firstOrNull()?.requestFocus()
                        }
                        show()
                    }
                }
            } catch (e: Exception) {
                a.runOnUiThread { if (!stop.get()) window.setError(e.message ?: "Could not read the library.") }
            } finally { running.set(false) }
        }, "artwork-scan").start()
    }

    fun manage(a: Activity) {
        val dir = SecondScreenArt.dir(a)
        val d = DSlotModalDialog(a, "ARTWORK", "Checking downloaded files…", onDismiss = {})
        d.addButton("BACK") { d.dismiss() }
        d.addButton("CLEAR FAILED LOOKUPS") {
            Thread({
                dir.listFiles()?.filter { it.name.endsWith(".miss") }?.forEach { it.delete() }
                a.runOnUiThread { if (d.isShowing()) d.setMessage("Missing pictures can be checked again.") }
            }).start()
        }
        d.show()
        Thread({
            val files = listOf(dir, java.io.File(a.filesDir, "ArtworkCatalog"), java.io.File(a.filesDir, "FallbackLabels"))
                .flatMap { it.listFiles().orEmpty().asList() }
                .filter { it.isFile && !it.name.endsWith(".miss") && !it.name.startsWith(".") }
            val size = files.sumOf { it.length() } / 1048576
            a.runOnUiThread { if (d.isShowing()) d.setMessage("${files.size} cached files  ·  $size MB\nClearing failed lookups keeps downloaded art and custom labels.") }
        }).start()
    }
}
