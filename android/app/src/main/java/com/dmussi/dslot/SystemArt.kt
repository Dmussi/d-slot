package com.dmussi.dslot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The second screen's picture of a system on the shelves page (D-Slot): the
 * console itself, from the Colorful Pop ES-DE theme by RobZombie9043 (after
 * viking's Colorful). D-Slot ships none of that art: each picture is fetched
 * from the theme's own repository the first time its system is shown, as
 * ES-DE's theme downloader would, and kept in the app's files.
 */
internal object SystemArt {
    private const val BASE =
        "https://raw.githubusercontent.com/RobZombie9043/colorful-pop-es-de/main/_inc/systems/images/"
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val RETRY_MS = 10 * 60 * 1000L
    private val missed = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** The system's picture, from the files kept or the network (never on
     *  the UI thread), or null: its caller then shows the controller. */
    fun picture(context: Context, platform: String): ByteArray? {
        val name = EsdeMedia.systemNames(platform).firstOrNull() ?: return null
        val file = File(File(context.filesDir, "SystemArt"), "$name.webp")
        try {
            if (file.isFile && file.length() in 1..MAX_BYTES.toLong()) return file.readBytes()
        } catch (_: Exception) { }
        val now = android.os.SystemClock.elapsedRealtime()
        missed[name]?.let { if (now - it < RETRY_MS) return null }
        val bytes = fetch(BASE + name + ".webp")
        if (bytes == null || !decodes(bytes)) {
            missed[name] = now
            return null
        }
        try {
            file.parentFile?.mkdirs()
            val temp = File(file.path + ".part")
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) temp.delete()
        } catch (_: Exception) { }
        return bytes
    }

    private fun decodes(bytes: ByteArray): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return bounds.outWidth in 32..4096 && bounds.outHeight in 32..4096
    }

    private fun fetch(url: String): ByteArray? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "D-Slot")
            }
            if (connection.responseCode != 200) return null
            connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > MAX_BYTES) return null
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    /** The picture without its empty margins (the theme's are a small
     *  scene in the middle of a large clear square). */
    fun trimmed(bitmap: Bitmap): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val row = IntArray(w)
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) if ((row[x] ushr 24) > 16) {
                if (x < x0) x0 = x
                if (x > x1) x1 = x
                if (y < y0) y0 = y
                if (y > y1) y1 = y
            }
        }
        if (x1 <= x0 || y1 <= y0 || (x0 == 0 && y0 == 0 && x1 == w - 1 && y1 == h - 1)) return bitmap
        return try { Bitmap.createBitmap(bitmap, x0, y0, x1 - x0 + 1, y1 - y0 + 1) } catch (_: Exception) { bitmap }
    }
}
