package com.dmussi.dslot

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.Locale

/**
 * Pictures and facts an ES-DE install already scraped (Dmussi fork), as
 * NeoStation and Cocoon read them: the player picks ES-DE's folder once
 * (the one holding downloaded_media and gamelists), and slot. reads from it
 * before asking any website.
 *
 *   downloaded_media/<system>/physicalmedia/<game>.png  cart labels
 *   downloaded_media/<system>/covers | screenshots | titlescreens | marquees
 *   gamelists/<system>/gamelist.xml                      name, year, genre…
 *
 * <game> is the ROM's file name without its extension, as ES-DE names it.
 */
internal object EsdeMedia {
    const val REQUEST = 7341
    private const val PREFS = "dslot_esde_media"
    private const val KEY_TREE = "tree"
    /** ES-DE labels copied whole were cut out again (LabelBox). */
    private const val KEY_LABELS_CUT = "labels_cut_v1"
    private const val LIBRARY = "rom-library-cache-v1.json"
    private val EXTENSIONS = listOf("png", "jpg", "jpeg", "webp")

    /** ES-DE's system folders, by shelf (both Neo Geo Pockets, both WonderSwans). */
    private val SYSTEMS = mapOf(
        Systems.GBA to listOf("gba"),
        Systems.GB to listOf("gb"),
        Systems.GBC to listOf("gbc"),
        Systems.NES to listOf("nes", "famicom"),
        Systems.SNES to listOf("snes", "sfc", "snesna"),
        Systems.MD to listOf("megadrive", "genesis", "megadrivejp"),
        Systems.SMS to listOf("mastersystem"),
        Systems.GG to listOf("gamegear"),
        Systems.NGP to listOf("ngpc", "ngp"),
        Systems.WS to listOf("wonderswancolor", "wonderswan"),
        Systems.LYNX to listOf("atarilynx", "lynx"),
        Systems.POKEMINI to listOf("pokemini"),
        Systems.PICO8 to listOf("pico8"),
        Systems.NEOGEO to listOf("neogeo"),
        Systems.PCE to listOf("pcengine", "tg16", "supergrafx"),
        Systems.NDS to listOf("nds"),
        Systems.N3DS to listOf("n3ds", "3ds"),
        Systems.GC to listOf("gc"),
        Systems.SWITCH to listOf("switch"),
        Systems.PS2 to listOf("ps2"),
        Systems.WII to listOf("wii"),
        Systems.DC to listOf("dreamcast"),
        Systems.PSP to listOf("psp"),
        Systems.N64 to listOf("n64"),
        Systems.PSX to listOf("psx"),
    )

    /** ES-DE's media folders for each kind of picture. */
    private val FOLDERS = mapOf(
        SecondScreenArt.Kind.BOX to listOf("3dboxes", "covers"),
        SecondScreenArt.Kind.SCREENSHOT to listOf("screenshots"),
        SecondScreenArt.Kind.TITLE to listOf("titlescreens"),
        SecondScreenArt.Kind.LOGO to listOf("marquees"),
    )

    fun tree(context: Context): Uri? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TREE, null)?.let(Uri::parse)

    fun folderName(context: Context): String =
        tree(context)?.let { DocumentsContract.getTreeDocumentId(it).substringAfterLast(':') } ?: ""

    fun pick(activity: Activity) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQUEST)
        } catch (error: Exception) {
            DSlotLog.e("EsdeMedia", "No folder picker", error)
        }
    }

    /** The folder picker's answer: kept, then the labels it holds are copied. */
    fun picked(activity: Activity, resultCode: Int, data: Intent?, onLabel: (String) -> Unit) {
        val uri = data?.data ?: return
        if (resultCode != Activity.RESULT_OK) return
        try {
            activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) { }
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TREE, uri.toString()).apply()
        roots = null
        gamelists.clear()
        val app = activity.applicationContext
        Thread({ fillLabels(app, onLabel) }, "dslot-esde-labels").start()
    }

    fun forget(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        roots = null
        gamelists.clear()
    }

    // ------------------------------------------------------------ files ---

    /** The media root's and the gamelists root's document ids. */
    @Volatile private var roots: Pair<String, String>? = null

    private fun roots(context: Context, tree: Uri): Pair<String, String> {
        roots?.let { return it }
        val top = DocumentsContract.getTreeDocumentId(tree)
        // The ES-DE folder itself, or its downloaded_media picked directly.
        val media = if (exists(context, tree, "$top/downloaded_media")) "$top/downloaded_media" else top
        val lists = when {
            exists(context, tree, "$top/gamelists") -> "$top/gamelists"
            media != top -> "$top/gamelists"
            else -> "${top.substringBeforeLast('/')}/gamelists"
        }
        return (media to lists).also { roots = it }
    }

    private fun documentUri(tree: Uri, id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    private fun exists(context: Context, tree: Uri, id: String): Boolean = try {
        context.contentResolver.query(documentUri(tree, id),
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
            ?.use { it.moveToFirst() } == true
    } catch (_: Exception) { false }

    private fun read(context: Context, tree: Uri, id: String, limit: Int): ByteArray? = try {
        context.contentResolver.openInputStream(documentUri(tree, id))?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > limit) return null
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
    } catch (_: Exception) { null }

    /** The first of a game's pictures in these media folders. */
    private fun picture(context: Context, platform: String, game: String, folders: List<String>): ByteArray? {
        val tree = tree(context) ?: return null
        val (media, _) = roots(context, tree)
        for (system in SYSTEMS[platform].orEmpty()) for (folder in folders) for (ext in EXTENSIONS) {
            read(context, tree, "$media/$system/$folder/$game.$ext", 8 * 1024 * 1024)?.let { return it }
        }
        return null
    }

    /** A page's picture from ES-DE's media, saved where SecondScreenArt keeps it. */
    fun picture(context: Context, kind: SecondScreenArt.Kind, platform: String, game: String): ByteArray? =
        picture(context, platform, game, FOLDERS[kind].orEmpty())

    // -------------------------------------------------------- gamelists ---

    private val gamelists = java.util.concurrent.ConcurrentHashMap<String, Map<String, SecondScreenArt.Info>>()

    /** A game's facts from ES-DE's gamelist.xml, by the ROM's file name. */
    fun info(context: Context, platform: String, game: String): SecondScreenArt.Info? {
        val tree = tree(context) ?: return null
        val key = game.lowercase(Locale.ROOT)
        for (system in SYSTEMS[platform].orEmpty()) {
            val list = gamelists.getOrPut(system) {
                val (_, lists) = roots(context, tree)
                read(context, tree, "$lists/$system/gamelist.xml", 16 * 1024 * 1024)
                    ?.let { parseGamelist(it.inputStream()) } ?: emptyMap()
            }
            list[key]?.let { return it }
        }
        return null
    }

    /** ES-DE's gamelist.xml: <game><path>./Name.ext</path><name>… by the
     *  file's name without its folder and extension, lower case. */
    internal fun parseGamelist(input: java.io.InputStream): Map<String, SecondScreenArt.Info> {
        val out = HashMap<String, SecondScreenArt.Info>()
        val parser: XmlPullParser = Xml.newPullParser()
        parser.setInput(input, null)
        var fields: MutableMap<String, String>? = null
        var tag = ""
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    tag = parser.name
                    if (tag == "game") fields = HashMap()
                }
                XmlPullParser.TEXT -> fields?.let { f ->
                    if (tag.isNotEmpty() && parser.text.isNotBlank()) f[tag] = (f[tag].orEmpty() + parser.text).trim()
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "game") {
                        val f = fields
                        val path = f?.get("path")
                        if (f != null && path != null) {
                            val name = path.substringAfterLast('/').let { it.substringBeforeLast('.', it) }
                            out[name.lowercase(Locale.ROOT)] = SecondScreenArt.Info(
                                name = f["name"].orEmpty(),
                                year = f["releasedate"].orEmpty().take(4),
                                developer = f["developer"].orEmpty(),
                                publisher = f["publisher"].orEmpty(),
                                genre = f["genre"].orEmpty(),
                                players = f["players"].orEmpty(),
                                synopsis = f["desc"].orEmpty(),
                            )
                        }
                        fields = null
                    }
                    tag = ""
                }
            }
        }
        return out
    }

    // ----------------------------------------------------------- labels ---

    /**
     * Copies ES-DE's physical media to the carts that have no label yet;
     * [onLabel] tells the shelf to show each one. ES-DE's "physicalmedia"
     * is often a picture of the whole cartridge (ScreenScraper's
     * support-2D), not its label: the label is cut out of it (LabelBox),
     * else a cart was drawn inside the cart's label well (Diego
     * 2026-12-15). Labels copied whole before that are cut out again, once.
     */
    fun fillLabels(context: Context, onLabel: (String) -> Unit) {
        tree(context) ?: return
        val file = File(context.filesDir, LIBRARY)
        if (!file.isFile) return
        val games = try { JSONObject(file.readText()).optJSONArray("games") } catch (_: Exception) { null } ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val recut = !prefs.getBoolean(KEY_LABELS_CUT, false)
        var copied = 0
        var redone = 0
        for (i in 0 until games.length().coerceAtMost(RomLibrary.MAX_ROMS)) {
            val row = games.optJSONObject(i) ?: continue
            val uri = row.optString("uri")
            val platform = row.optString("platform")
            if (!uri.startsWith("content://") || platform !in SYSTEMS) continue
            val target = CartLabelPaths.file(context.filesDir, uri)
            if (target.exists() && !recut) continue
            val game = SecondScreenArt.gameName(uri)
            val scan = picture(context, platform, game, listOf("physicalmedia")) ?: continue
            val existed = target.exists()
            try {
                if (existed) {
                    // Only a label this copied whole before (the same bytes
                    // it wrote then): the player's own and others stay.
                    if (!target.readBytes().contentEquals(wholePng(scan) ?: continue)) continue
                }
                val bytes = labelFrom(scan, platform) ?: continue
                target.parentFile?.mkdirs()
                val temp = File(target.path + ".part")
                temp.writeBytes(bytes)
                if (!temp.renameTo(target)) { target.writeBytes(bytes); temp.delete() }
                if (existed) redone++ else copied++
                onLabel(uri)
            } catch (_: Exception) { }
        }
        if (recut) prefs.edit().putBoolean(KEY_LABELS_CUT, true).apply()
        DSlotLog.i("EsdeMedia", "Labels from ES-DE's media: $copied new, $redone cut out again")
    }

    /** The picture as it was copied before: decoded and saved as a PNG. */
    private fun wholePng(scan: ByteArray): ByteArray? {
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(scan, 0, scan.size) ?: return null
        return try { png(bitmap) } finally { bitmap.recycle() }
    }

    private fun png(bitmap: android.graphics.Bitmap): ByteArray =
        java.io.ByteArrayOutputStream().use { out ->
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }

    /** The label out of ES-DE's picture: cut from a whole cartridge's
     *  picture, as it is when it is a label already; fitted to the label
     *  well for the Game Boys. */
    internal fun labelFrom(scan: ByteArray, platform: String): ByteArray? {
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(scan, 0, scan.size) ?: return null
        try {
            val w = bitmap.width
            val h = bitmap.height
            if (w.toLong() * h > 16_000_000L) return null
            val px = IntArray(w * h)
            bitmap.getPixels(px, 0, w, 0, 0, w, h)
            val box = LabelBox.find(px, w, h)
            val bytes = if (box == null) png(bitmap) else {
                val cut = android.graphics.Bitmap.createBitmap(bitmap, box[0], box[1], box[2] - box[0], box[3] - box[1])
                try { png(cut) } finally { if (cut !== bitmap) cut.recycle() }
            }
            return if (platform in setOf(Systems.GB, Systems.GBC, Systems.GBA))
                AutoCartLabels.cropPhysicalCartLabel(bytes, platform) ?: bytes else bytes
        } finally {
            bitmap.recycle()
        }
    }
}
