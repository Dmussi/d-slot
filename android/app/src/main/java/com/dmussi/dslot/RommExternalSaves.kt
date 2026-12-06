package com.dmussi.dslot

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Sync Saves with RomM for games played in RetroArch (D-Slot): the same
 * switch, account and server client as RommSaves, for the saves RetroArch
 * writes in the Save Folder the player chose in Library > Saves & States.
 *
 *  - Before a game leaves for RetroArch, the server's save comes in when it
 *    is the newer one (this device's copy backed up first). The launch waits
 *    for this about 3 s at most; a slow or absent server never holds it up,
 *    and nothing is written once the game has gone.
 *  - When D-Slot is back, a save that changed goes up.
 *  - Both changed since the last exchange: the newer one wins, the other
 *    is kept as a backup in D-Slot's files (a few per game).
 *
 * The save is `<save folder>/[<subfolder>/]<rom name>.srm` (or .sav): the
 * folder's top and one level of subfolders are searched, for RetroArch's
 * "sort saves by core name / content directory". Only through the folder's
 * storage access (SAF), as RetroArchStorage. All work on its own thread.
 */
internal object RommExternalSaves {
    private const val TAG = "DSlotRommExt"
    /** The longest a launch waits on this, from its start. */
    internal const val LAUNCH_WAIT_MS = 3_000L
    /** The server's share of that wait. */
    private const val LAUNCH_NETWORK_MS = 2_600L
    /** A save being written when the wait ends is let finish, this long at most. */
    private const val WRITE_GRACE_MS = 3_000L
    /** After the game: the emulator's last write lands first. */
    private const val AFTER_GAME_DELAY_MS = 1_500L
    private const val AFTER_GAME_NETWORK_MS = 25_000L
    private const val MAX_SAVE = 16 * 1024 * 1024
    private const val MAX_SUBFOLDERS = 64

    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "dslot-romm-external").apply { isDaemon = true }
    }

    /** A game sent to RetroArch, as the sync knows it. */
    class Game(
        val rawUri: String,
        val platform: String,
        /** The ROM's name without its extension, as RetroArch names the save. */
        val stem: String,
        /** RetroArch's core key (mgba, gambatte...): the save's "emulator" on the server. */
        val emulator: String,
        /** The save folder (a SAF tree). */
        val tree: Uri,
        /** Subfolders to try first: the core's folder name, the ROM's folder name. */
        val preferredFolders: List<String>,
        /** The core's own save kind (srm, eeprom...), first. */
        val extensions: List<String>,
    )

    /** The games played in RetroArch: Sync Saves with RomM on, signed in. */
    fun wanted(context: Context): Boolean = RommSaves.enabled(context) && Romm.signedIn(context)

    /**
     * The game, or null when its save isn't synced here: not RetroArch, no
     * save folder, or a name RetroArch couldn't save under.
     */
    fun game(context: Context, rawUri: String, fileName: String, romPath: String?,
             platform: String, nativeCore: String, saveTree: String?): Game? {
        if (!wanted(context)) return null
        // The game's own emulator (LAUNCH WITH), else its system's.
        val chosen = RetroArchLaunch.choiceFor(context, platform, GameKeys.key(rawUri))
        if (!RetroArchLaunch.isRetroArch(chosen)) return null
        val tree = saveTree?.let { try { Uri.parse(it) } catch (_: Exception) { null } } ?: return null
        val stem = ExternalSaveRules.romStem(fileName).trim()
        if (stem.isEmpty() || stem == "." || stem == ".." || stem.any { it == '/' || it == '\\' || it.code < 32 }) return null
        val emulator = RetroArchLaunch.coreOf(chosen) ?: RetroArchLaunch.retroArchCore(nativeCore, platform)
        val coreFolder = Systems.CORE_FOLDERS.firstOrNull { Systems.keyForFolder(it) == emulator }
        val contentDir = romPath?.let { File(it).parentFile?.name }?.takeIf { it.isNotBlank() }
        val primary = coreFolder?.let { Systems.saveExtension(it) }?.takeIf { !it.contains('.') }
        return Game(rawUri, platform, stem, emulator, tree, listOfNotNull(coreFolder, contentDir).distinct(),
            ExternalSaveRules.extensions(primary))
    }

    // ---------------------------------------------------------------------
    // Before the launch.

    private const val OPEN = 0
    private const val WRITING = 1
    private const val CLOSED = 2

    /** A launch's check under way: the launch waits on it (await). */
    class Launch internal constructor(internal val startedAt: Long) {
        internal val gate = AtomicInteger(OPEN)
        internal val done = CountDownLatch(1)
    }

    /** Starts the check of the server's save; [note] gets a short message
     *  for the player (any thread). */
    fun beforeLaunch(context: Context, game: Game, note: (String) -> Unit): Launch {
        val launch = Launch(android.os.SystemClock.elapsedRealtime())
        val app = context.applicationContext
        try {
            worker.execute {
                try {
                    checkBefore(app, game, launch)?.let(note)
                } catch (error: Romm.SignedOut) {
                    note("Signed out of RomM: saves aren't synced.")
                } catch (error: Exception) {
                    if (offline(error)) TaskPill.problem("ROMM OFFLINE")
                    DSlotLog.w(TAG, "RomM save check skipped for ${game.stem}", error)
                } finally {
                    launch.done.countDown()
                }
            }
        } catch (error: Exception) {
            launch.done.countDown()
            DSlotLog.w(TAG, "RomM save check not queued", error)
        }
        return launch
    }

    /**
     * Waits for the check, until [LAUNCH_WAIT_MS] after its start at most
     * (a save being written then is let finish); after that, the check can
     * no longer write anything: the game goes with the save it has.
     * Called on the launch's worker thread, never the UI thread.
     */
    fun await(launch: Launch?) {
        launch ?: return
        val left = LAUNCH_WAIT_MS - (android.os.SystemClock.elapsedRealtime() - launch.startedAt)
        try {
            if (left > 0) launch.done.await(left, TimeUnit.MILLISECONDS)
            if (!launch.gate.compareAndSet(OPEN, CLOSED) && launch.gate.get() == WRITING) {
                launch.done.await(WRITE_GRACE_MS, TimeUnit.MILLISECONDS)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        launch.gate.set(CLOSED)
    }

    private fun checkBefore(context: Context, game: Game, launch: Launch): String? {
        val local = locate(context, game)
        val localBytes = local?.let { read(context, it.uri) }
        val localSha = localBytes?.let(RommSaves::sha1)
        val kept = record(context, game)
        return Romm.within(LAUNCH_NETWORK_MS) {
            val romId = kept?.romId?.takeIf { it > 0 } ?: Romm.romIdFor(context, game.platform, game.stem)
                ?: return@within null
            val server = newest(Romm.saves(context, romId), game)
            if (server == null || (kept != null && kept.serverStamp == server.updatedAt)) {
                if (kept == null || kept.romId != romId) keep(context, game, Record(romId, kept?.saveId ?: 0L,
                    kept?.serverStamp.orEmpty(), kept?.sha1.orEmpty()))
                return@within null
            }
            val bytes = Romm.downloadSave(context, server)
            if (bytes.isEmpty()) return@within null
            val serverSha = RommSaves.sha1(bytes)
            when (ExternalSaveRules.before(kept?.serverStamp, kept?.sha1?.takeIf { it.isNotEmpty() }, localSha,
                local?.modified ?: 0L, server.updatedAt, serverSha)) {
                ExternalSaveRules.Before.NOTHING -> null
                ExternalSaveRules.Before.SAME -> {
                    keep(context, game, Record(romId, server.id, server.updatedAt, serverSha))
                    null
                }
                ExternalSaveRules.Before.KEEP_LOCAL -> {
                    backUp(context, game, "romm", local?.name ?: server.fileName, bytes)
                    // This device's save goes up after the game.
                    keep(context, game, Record(romId, server.id, server.updatedAt, kept?.sha1.orEmpty()))
                    DSlotLog.i(TAG, "RomM: ${game.stem}: both changed, this device's is newer; kept")
                    "Kept this device's newer save. RomM's is backed up."
                }
                ExternalSaveRules.Before.DOWNLOAD -> {
                    // The game may have gone already: then nothing is written,
                    // and the next launch looks again.
                    if (!launch.gate.compareAndSet(OPEN, WRITING)) {
                        DSlotLog.i(TAG, "RomM: ${game.stem}'s save came too late for this launch; not written")
                        return@within null
                    }
                    if (localBytes != null && local != null) backUp(context, game, "device", local.name, localBytes)
                    write(context, game, local, server.fileName, bytes)
                    keep(context, game, Record(romId, server.id, server.updatedAt, serverSha))
                    DSlotLog.i(TAG, "RomM: ${game.stem}'s save brought in from the server")
                    "Save downloaded from RomM."
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // After the game.

    /** D-Slot is back from the game: its save goes up if it changed. */
    fun afterGame(context: Context, game: Game, note: (String) -> Unit) {
        val app = context.applicationContext
        try {
            worker.execute {
                try {
                    Thread.sleep(AFTER_GAME_DELAY_MS)
                    upload(app, game)?.let(note)
                } catch (error: Romm.SignedOut) {
                    note("Signed out of RomM: this save wasn't sent.")
                } catch (error: InterruptedException) {
                    Thread.currentThread().interrupt()
                } catch (error: Exception) {
                    TaskPill.problem("SAVE NOT SENT")
                    DSlotLog.w(TAG, "RomM save upload skipped for ${game.stem}", error)
                }
            }
        } catch (error: Exception) {
            DSlotLog.w(TAG, "RomM save upload not queued", error)
        }
    }

    private fun upload(context: Context, game: Game): String? {
        if (!wanted(context)) return null
        val local = locate(context, game) ?: return null
        val bytes = read(context, local.uri)
        if (bytes.isEmpty()) return null
        val sha = RommSaves.sha1(bytes)
        val kept = record(context, game)
        if (!ExternalSaveRules.shouldUpload(kept?.sha1?.takeIf { it.isNotEmpty() }, sha)) return null
        return Romm.within(AFTER_GAME_NETWORK_MS) {
            val romId = kept?.romId?.takeIf { it > 0 } ?: Romm.romIdFor(context, game.platform, game.stem)
                ?: return@within null
            val server = newest(Romm.saves(context, romId), game)
            var note = "Save uploaded to RomM."
            if (server != null && server.updatedAt != kept?.serverStamp) {
                // The server's changed while this game played (or the launch
                // couldn't check it): the save just played goes up, the
                // server's is kept as a backup first.
                val there = Romm.downloadSave(context, server)
                if (there.isNotEmpty()) {
                    if (RommSaves.sha1(there) == sha) {
                        keep(context, game, Record(romId, server.id, server.updatedAt, sha))
                        return@within null
                    }
                    backUp(context, game, "romm", local.name, there)
                    note = "Save uploaded to RomM. RomM's older one is backed up."
                }
            }
            val sent = Romm.uploadSave(context, romId, game.emulator, local.name, bytes)
            keep(context, game, Record(romId, sent.id, sent.updatedAt, sha))
            DSlotLog.i(TAG, "RomM: ${game.stem}'s save sent")
            TaskPill.confirm("SAVED TO ROMM")
            note
        }
    }

    // ---------------------------------------------------------------------
    // The server's save.

    /** The server's newest battery save of the game: this core's first,
     *  else any .srm / .sav another client sent. */
    private fun newest(saves: List<Romm.ServerSave>, game: Game): Romm.ServerSave? {
        val kind = saves.filter { save ->
            val ext = save.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            ext in game.extensions
        }
        val ours = kind.filter { it.emulator.lowercase(Locale.ROOT) == game.emulator }
        return (ours.ifEmpty { kind }).maxWithOrNull { a, b -> RommStates.compareStamps(a.updatedAt, b.updatedAt) }
    }

    // ---------------------------------------------------------------------
    // What was last exchanged, per game (beside RommSaves' records).

    internal data class Record(val romId: Long, val saveId: Long, val serverStamp: String, val sha1: String)

    private fun recordFile(context: Context, game: Game): File =
        File(File(context.filesDir, "RommSync"), GameKeys.digest(game.rawUri) + ".external.json")

    private fun record(context: Context, game: Game): Record? = try {
        val json = JSONObject(recordFile(context, game).readText(Charsets.UTF_8))
        Record(json.getLong("rom"), json.optLong("save"), json.optString("stamp"), json.optString("sha1"))
    } catch (_: Exception) { null }

    private fun keep(context: Context, game: Game, record: Record) {
        try {
            val file = recordFile(context, game)
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(JSONObject().put("rom", record.romId).put("save", record.saveId)
                .put("stamp", record.serverStamp).put("sha1", record.sha1).toString(), Charsets.UTF_8)
            if (!temp.renameTo(file)) temp.delete()
        } catch (error: Exception) {
            DSlotLog.w(TAG, "RomM record not kept for ${game.stem}", error)
        }
    }

    // ---------------------------------------------------------------------
    // Backups: D-Slot's files, SaveBackups/<game>/, the newest few.

    private fun backUp(context: Context, game: Game, whose: String, saveName: String, bytes: ByteArray) {
        val dir = File(File(context.filesDir, "SaveBackups"), GameKeys.digest(game.rawUri))
        check(dir.isDirectory || dir.mkdirs()) { "Cannot create the save backup folder" }
        val file = File(dir, ExternalSaveRules.backupName(System.currentTimeMillis(), whose, saveName))
        val temp = File(dir, file.name + ".tmp")
        temp.outputStream().use { it.write(bytes); it.fd.sync() }
        check(temp.renameTo(file)) { "Cannot keep the save backup" }
        val names = dir.list()?.filter { !it.endsWith(".tmp") }.orEmpty()
        for (old in ExternalSaveRules.backupsToDelete(names)) File(dir, old).delete()
    }

    // ---------------------------------------------------------------------
    // The save folder, through its storage access.

    private class Found(val uri: Uri, val name: String, val modified: Long, val folder: Uri)

    private class Child(val id: String, val name: String, val dir: Boolean, val modified: Long, val size: Long)

    private fun children(context: Context, tree: Uri, parentId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val out = ArrayList<Child>()
        context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val dir = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                val modified = if (c.isNull(3)) 0L else c.getLong(3)
                val size = if (c.isNull(4)) 0L else c.getLong(4)
                out.add(Child(id, name, dir, modified, size))
            }
        } ?: error("Cannot list the save folder")
        return out
    }

    /** The game's save in the folder (its top and one level down), or null. */
    private fun locate(context: Context, game: Game): Found? {
        val rootId = DocumentsContract.getTreeDocumentId(game.tree)
        val top = children(context, game.tree, rootId)
        val entries = ArrayList<ExternalSaveRules.Entry>()
        val where = HashMap<Pair<String, String>, Pair<Child, String>>()
        fun add(folder: String, folderId: String, child: Child) {
            if (child.dir) return
            if (!ExternalSaveRules.matches(child.name, game.stem, game.extensions)) return
            entries.add(ExternalSaveRules.Entry(folder, child.name, child.modified, child.size))
            where[folder to child.name] = child to folderId
        }
        for (child in top) add("", rootId, child)
        val folders = top.filter { it.dir }
        fun preferred(folder: Child) = game.preferredFolders.any { it.equals(folder.name, ignoreCase = true) }
        // The core's and the ROM's folders first; the other subfolders only
        // when neither they nor the top hold the save (each listing costs).
        for (folder in folders.filter(::preferred)) {
            val inside = try { children(context, game.tree, folder.id) } catch (_: Exception) { continue }
            for (child in inside) add(folder.name, folder.id, child)
        }
        if (entries.isEmpty()) {
            for (folder in folders.filterNot(::preferred).take(MAX_SUBFOLDERS)) {
                val inside = try { children(context, game.tree, folder.id) } catch (_: Exception) { continue }
                for (child in inside) add(folder.name, folder.id, child)
            }
        }
        val pick = ExternalSaveRules.pick(entries, game.stem, game.extensions, game.preferredFolders) ?: return null
        val (child, folderId) = where[pick.folder to pick.name] ?: return null
        return Found(DocumentsContract.buildDocumentUriUsingTree(game.tree, child.id), child.name, child.modified,
            DocumentsContract.buildDocumentUriUsingTree(game.tree, folderId))
    }

    private fun read(context: Context, uri: Uri): ByteArray =
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                require(out.size() <= MAX_SAVE) { "Save exceeds the safety limit" }
            }
            out.toByteArray()
        } ?: error("Cannot read the save")

    /**
     * Writes the server's save over this device's [local] one (already
     * backed up), or as a new file named after this device's ROM in the
     * core's folder (or the folder's top) when there is none. Read back to
     * check it.
     */
    private fun write(context: Context, game: Game, local: Found?, serverName: String, bytes: ByteArray) {
        val resolver = context.contentResolver
        val target = local?.uri ?: run {
            val rootId = DocumentsContract.getTreeDocumentId(game.tree)
            val top = children(context, game.tree, rootId)
            val folderName = ExternalSaveRules.folderForNew(top.filter { it.dir }.map { it.name }, game.preferredFolders)
            val folderId = if (folderName.isEmpty()) rootId else top.first { it.dir && it.name == folderName }.id
            val folder = DocumentsContract.buildDocumentUriUsingTree(game.tree, folderId)
            val ext = serverName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                .takeIf { it in game.extensions } ?: game.extensions.first()
            val name = "${game.stem}.$ext"
            DocumentsContract.createDocument(resolver, folder, "application/octet-stream", name)
                ?: error("Cannot create the save")
        }
        resolver.openOutputStream(target, "wt")?.use { it.write(bytes); it.flush() }
            ?: error("Cannot write the save")
        check(read(context, target).contentEquals(bytes)) { "Save write check failed; the backup is kept" }
    }

    private fun offline(error: Exception): Boolean =
        error is java.net.SocketTimeoutException || error is java.net.ConnectException ||
            error is java.net.UnknownHostException || error is java.net.NoRouteToHostException
}
