package com.dmussi.dslot

import java.time.OffsetDateTime
import java.util.Locale

/**
 * The pure rules of Sync Saves with RomM for games played in another
 * emulator (RommExternalSaves): which file in the player's save folder is a
 * game's save, which copy is newer, and which backups to keep. No Android
 * here, so the JVM tests cover it all.
 */
internal object ExternalSaveRules {
    /** A battery save's extensions as RetroArch writes them: .srm, and
     *  .sav for some cores. A core's own kind (Systems.saveExtension) first. */
    val SAVE_EXTENSIONS = listOf("srm", "sav")

    /** How many backups a game keeps in D-Slot's files. */
    const val BACKUPS_PER_GAME = 5

    /** The ROM's name as RetroArch names its save: the file name without
     *  its last extension (`Game (USA).zip` saves as `Game (USA).srm`). */
    fun romStem(fileName: String): String {
        val base = fileName.substringAfterLast('/')
        val dot = base.lastIndexOf('.')
        return if (dot > 0) base.substring(0, dot) else base
    }

    /** The save extensions to look for, the core's own kind first. */
    fun extensions(primary: String?): List<String> =
        (listOfNotNull(primary?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() }) + SAVE_EXTENSIONS).distinct()

    /** A file in the save folder is this game's save. */
    fun matches(fileName: String, stem: String, extensions: List<String>): Boolean {
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0) return false
        val ext = fileName.substring(dot + 1).lowercase(Locale.ROOT)
        if (ext !in extensions) return false
        return fileName.substring(0, dot).equals(stem, ignoreCase = true)
    }

    /** A file the save folder holds: [folder] is "" at its top, else the
     *  name of the subfolder one level down. */
    data class Entry(val folder: String, val name: String, val modified: Long, val size: Long)

    /**
     * The game's save among the folder's files (its top and one level of
     * subfolders, for RetroArch's "sort saves by core name / content
     * directory"): the most recently written match, an empty file never;
     * on equal times the folder listed first in [preferredFolders], then
     * the top. Null when there is none.
     */
    fun pick(entries: List<Entry>, stem: String, extensions: List<String>,
             preferredFolders: List<String>): Entry? {
        val found = entries.filter { it.size > 0 && matches(it.name, stem, extensions) }
        if (found.isEmpty()) return null
        fun rank(entry: Entry): Int {
            val at = preferredFolders.indexOfFirst { it.equals(entry.folder, ignoreCase = true) }
            return when {
                at >= 0 -> at
                entry.folder.isEmpty() -> preferredFolders.size
                else -> preferredFolders.size + 1
            }
        }
        val extRank = { entry: Entry -> extensions.indexOf(entry.name.substringAfterLast('.').lowercase(Locale.ROOT)) }
        return found.sortedWith(compareByDescending<Entry> { it.modified }.thenBy { rank(it) }.thenBy { extRank(it) })
            .first()
    }

    /**
     * Where a save brought in from RomM goes when the folder has none for
     * this game yet: the first preferred subfolder that exists (the core's
     * folder when RetroArch sorts saves by core), else the folder's top.
     */
    fun folderForNew(subfolders: List<String>, preferredFolders: List<String>): String =
        preferredFolders.firstOrNull { wanted -> subfolders.any { it.equals(wanted, ignoreCase = true) } }
            ?.let { wanted -> subfolders.first { it.equals(wanted, ignoreCase = true) } } ?: ""

    /** Before a game starts, about the server's save. */
    enum class Before {
        /** Nothing to do: no save on the server, or unchanged since the last exchange. */
        NOTHING,
        /** The same bytes on both sides: only remember the server's date. */
        SAME,
        /** Bring the server's save in (this device's, if any, backed up first). */
        DOWNLOAD,
        /** Both changed and this device's is newer: it stays, the server's is backed up. */
        KEEP_LOCAL,
    }

    /**
     * What to do before a launch. [keptStamp]/[keptSha]: the server's date
     * and the save's fingerprint at the last exchange (null: none yet);
     * [localSha] null when this device has no save; [serverSha] the
     * server's newest save's fingerprint (null: not downloaded, only when
     * its date is unchanged). [localModified] and [serverStamp] decide when
     * both sides changed: the newer one wins, never silently the older.
     */
    fun before(keptStamp: String?, keptSha: String?, localSha: String?, localModified: Long,
               serverStamp: String?, serverSha: String?): Before {
        if (serverStamp == null) return Before.NOTHING
        if (keptStamp != null && keptStamp == serverStamp) return Before.NOTHING
        if (serverSha == null) return Before.NOTHING
        if (serverSha == localSha) return Before.SAME
        if (localSha == null) return Before.DOWNLOAD
        val handheldChanged = keptSha == null || keptSha != localSha
        if (!handheldChanged) return Before.DOWNLOAD
        return if (serverIsNewer(serverStamp, localModified)) Before.DOWNLOAD else Before.KEEP_LOCAL
    }

    /** The server's date is later than the local file's time (milliseconds
     *  since 1970). A date that can't be read is never "newer". */
    fun serverIsNewer(serverStamp: String, localModified: Long): Boolean {
        val server = stampMillis(serverStamp) ?: return false
        return server > localModified
    }

    /** RomM's ISO date in milliseconds since 1970, or null. */
    fun stampMillis(stamp: String): Long? = try {
        OffsetDateTime.parse(stamp.trim().replace(" ", "T")).toInstant().toEpochMilli()
    } catch (_: Exception) {
        try {
            // A date without its zone: RomM's are UTC.
            java.time.LocalDateTime.parse(stamp.trim().replace(" ", "T"))
                .toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        } catch (_: Exception) { null }
    }

    /** After the game: the save goes up when it differs from what was last
     *  exchanged (changed in the game, or not sent before). */
    fun shouldUpload(keptSha: String?, localSha: String?): Boolean =
        localSha != null && localSha != keptSha

    /** A backup's file name: when, whose copy, and the save's own name,
     *  sortable by time. */
    fun backupName(atMillis: Long, whose: String, saveName: String): String {
        val time = java.time.Instant.ofEpochMilli(atMillis).atZone(java.time.ZoneOffset.UTC)
        val stamp = String.format(Locale.ROOT, "%04d%02d%02d-%02d%02d%02d-%03d",
            time.year, time.monthValue, time.dayOfMonth, time.hour, time.minute, time.second,
            time.nano / 1_000_000)
        val safe = saveName.map { if (it.code < 32 || it in "/\\:*?\"<>|") '_' else it }.joinToString("")
        return "$stamp-$whose-$safe"
    }

    /** The backups to delete so that [keep] stay: the oldest by name
     *  (backupName sorts by time). */
    fun backupsToDelete(names: List<String>, keep: Int = BACKUPS_PER_GAME): List<String> {
        if (names.size <= keep) return emptyList()
        return names.sorted().take(names.size - keep)
    }
}
