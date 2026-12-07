package com.dmussi.dslot

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/**
 * A game on several discs without a playlist (D-Slot, Dmussi 2026-12-06):
 * the shelf shows one cart for it, its first disc (Systems.withoutPlaylistDiscs),
 * and LAUNCH WITH's DISC row says which disc that cart starts. The other
 * discs are found beside the first when they are wanted, by their names
 * (Systems.discOf); the choice is kept by the game's key.
 */
internal object Discs {
    private const val PREFS = "dslot_discs"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The disc the game's cart starts: 0 for its first. */
    fun chosen(context: Context, key: String?): Int =
        if (key == null) 0 else prefs(context).getInt(key, 0)

    fun setChosen(context: Context, key: String, disc: Int) {
        prefs(context).edit().putInt(key, disc).apply()
    }

    /** The discs of `uri`'s game in its folder, by number, each with its
     *  address and file name; empty when it is not a numbered disc, is the
     *  only one, or its folder can't be listed. Reads the folder: never on
     *  the UI thread. */
    fun siblings(context: Context, uri: Uri): List<Triple<Int, Uri, String>> {
        return try {
            val id = DocumentsContract.getDocumentId(uri)
            val name = id.substringAfterLast('/').substringAfterLast(':')
            val set = Systems.discOf(name)?.first ?: return emptyList()
            // The storage provider's ids are paths: the folder's is the file's without its name.
            val parent = if (id.contains('/')) id.substringBeforeLast('/')
                else if (id.contains(':')) id.substringBefore(':') + ":" else return emptyList()
            val tree = DocumentsContract.buildTreeDocumentUri(uri.authority, DocumentsContract.getTreeDocumentId(uri))
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
            val found = ArrayList<Triple<Int, Uri, String>>()
            context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val childName = cursor.getString(1) ?: continue
                    val disc = Systems.discOf(childName) ?: continue
                    if (disc.first != set) continue
                    found.add(Triple(disc.second, DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)),
                        childName))
                }
            }
            if (found.size < 2) emptyList() else found.sortedBy { it.first }.distinctBy { it.first }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** The disc to send to the emulator for the cart at `uri`: the one
     *  chosen in LAUNCH WITH when there is one, else the cart's own. */
    fun toLaunch(context: Context, uri: Uri, name: String, key: String?): Pair<Uri, String> {
        val want = chosen(context, key)
        if (want <= 0) return uri to name
        val disc = siblings(context, uri).firstOrNull { it.first == want } ?: return uri to name
        return disc.second to disc.third
    }
}
