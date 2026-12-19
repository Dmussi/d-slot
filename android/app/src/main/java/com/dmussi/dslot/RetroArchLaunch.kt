package com.dmussi.dslot

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import java.util.Locale

/**
 * Apps > Emulators (Dmussi fork): a system can be played by slot.'s own
 * cores, as before, or handed to the player's own RetroArch, which runs the
 * cart with its own retroarch.cfg: its shaders, overlays, core options,
 * hotkeys, and the save folders the player keeps in sync with Syncthing.
 *
 * The shelf, labels, Cart Studio and RomM downloads stay slot.'s; the game
 * itself, its saves and its states are RetroArch's while it plays.
 */
internal object RetroArchLaunch {
    private const val PREFS = "dslot_retroarch_launch"
    private const val KEY_PACKAGE = "package"
    private fun keyFor(platform: String) = "system_$platform"

    /** RetroArch's builds on Android, the 64-bit one first. */
    val PACKAGES = listOf("com.retroarch.aarch64", "com.retroarch", "com.retroarch.ra32")
    private const val ACTIVITY = "com.retroarch.browser.retroactivity.RetroActivityFuture"

    /** Systems the window lists, by their shelf names. */
    val SYSTEM_NAMES: List<Pair<String, String>> = listOf(
        Systems.GBA to "Game Boy Advance",
        Systems.GB to "Game Boy",
        Systems.GBC to "Game Boy Color",
        Systems.NES to "NES",
        Systems.SNES to "Super Nintendo",
        Systems.MD to "Mega Drive",
        Systems.SMS to "Master System",
        Systems.GG to "Game Gear",
        Systems.NGP to "Neo Geo Pocket",
        Systems.WS to "WonderSwan",
        Systems.LYNX to "Atari Lynx",
        Systems.POKEMINI to "Pokemon mini",
        Systems.NEOGEO to "Neo Geo",
        Systems.PCE to "PC Engine",
        Systems.PICO8 to "PICO-8",
        Systems.NDS to "Nintendo DS",
        Systems.N3DS to "Nintendo 3DS",
        Systems.PSX to "PlayStation",
        Systems.N64 to "Nintendo 64",
        Systems.PSP to "PSP",
        Systems.DC to "Dreamcast",
        Systems.GC to "GameCube",
        Systems.SWITCH to "Nintendo Switch",
        Systems.PS2 to "PlayStation 2",
        Systems.WII to "Wii",
    )

    /** Each system's emulator: RetroArch, or a standalone app's id. RetroArch
     *  with a core of the player's choosing is "retroarch:<core>". slot.'s
     *  own cores ("builtin") are no choice in D-Slot: one stored by an older
     *  build is passed over. */
    private const val LEGACY_BUILT_IN = "builtin"
    const val RETROARCH = "retroarch"
    private const val RETROARCH_CORE = "retroarch:"
    private fun choiceKey(platform: String) = "emulator_$platform"

    /**
     * RetroArch's cores each system can be played with, by their libretro
     * names (cores/<name>_libretro_android.so, as RetroArch's own downloader
     * names them), and the names RetroArch shows. A core the player hasn't
     * downloaded in RetroArch can't be seen from here: RetroArch says so.
     */
    val RETROARCH_CORES: Map<String, List<Pair<String, String>>> = mapOf(
        Systems.GBA to listOf("mgba" to "mGBA", "gpsp" to "gpSP", "vbam" to "VBA-M", "vba_next" to "VBA Next"),
        Systems.GB to listOf("gambatte" to "Gambatte", "mgba" to "mGBA", "sameboy" to "SameBoy",
            "gearboy" to "Gearboy", "tgbdual" to "TGB Dual"),
        Systems.GBC to listOf("gambatte" to "Gambatte", "mgba" to "mGBA", "sameboy" to "SameBoy",
            "gearboy" to "Gearboy", "tgbdual" to "TGB Dual"),
        Systems.NES to listOf("fceumm" to "FCEUmm", "nestopia" to "Nestopia", "mesen" to "Mesen",
            "quicknes" to "QuickNES"),
        Systems.SNES to listOf("snes9x" to "Snes9x", "snes9x2010" to "Snes9x 2010", "bsnes" to "bsnes",
            "mesen-s" to "Mesen-S"),
        Systems.MD to listOf("genesis_plus_gx" to "Genesis Plus GX", "genesis_plus_gx_wide" to "Genesis Plus GX Wide",
            "picodrive" to "PicoDrive"),
        Systems.SMS to listOf("genesis_plus_gx" to "Genesis Plus GX", "gearsystem" to "Gearsystem",
            "picodrive" to "PicoDrive", "smsplus" to "SMS Plus GX"),
        Systems.GG to listOf("genesis_plus_gx" to "Genesis Plus GX", "gearsystem" to "Gearsystem",
            "smsplus" to "SMS Plus GX"),
        Systems.NGP to listOf("mednafen_ngp" to "Beetle NeoPop", "race" to "RACE"),
        Systems.WS to listOf("mednafen_wswan" to "Beetle Cygne"),
        Systems.LYNX to listOf("handy" to "Handy", "mednafen_lynx" to "Beetle Lynx"),
        Systems.POKEMINI to listOf("pokemini" to "PokeMini"),
        Systems.NEOGEO to listOf("fbneo" to "FinalBurn Neo", "geolith" to "Geolith"),
        Systems.PCE to listOf("mednafen_pce_fast" to "Beetle PCE Fast", "mednafen_pce" to "Beetle PCE",
            "mednafen_supergrafx" to "Beetle SuperGrafx"),
        Systems.PICO8 to listOf("fake08" to "fake-08", "retro8" to "Retro8"),
        Systems.NDS to listOf("melonds" to "melonDS", "melondsds" to "melonDS DS", "desmume" to "DeSmuME",
            "desmume2015" to "DeSmuME 2015"),
        Systems.N3DS to listOf("citra" to "Citra"),
        Systems.PSX to listOf("swanstation" to "SwanStation", "pcsx_rearmed" to "PCSX ReARMed",
            "mednafen_psx_hw" to "Beetle PSX HW", "mednafen_psx" to "Beetle PSX"),
        Systems.N64 to listOf("mupen64plus_next_gles3" to "Mupen64Plus-Next", "parallel_n64" to "ParaLLEl N64"),
        Systems.PSP to listOf("ppsspp" to "PPSSPP"),
        Systems.DC to listOf("flycast" to "Flycast"),
        Systems.GC to listOf("dolphin" to "Dolphin"),
        // LRPS2 and Play! are in few Android builds of RetroArch yet.
        Systems.PS2 to listOf("pcsx2" to "LRPS2", "play" to "Play!"),
        Systems.WII to listOf("dolphin" to "Dolphin"),
    )

    /** RetroArch's cores for a system, (libretro name, shown name). */
    fun retroArchCores(platform: String): List<Pair<String, String>> = RETROARCH_CORES[platform].orEmpty()

    /** The id of RetroArch with one core. */
    fun retroArchWith(core: String): String = RETROARCH_CORE + core

    /** The core an id names ("retroarch:mgba" names mgba), else null. */
    fun coreOf(id: String?): String? =
        id?.takeIf { it.startsWith(RETROARCH_CORE) }?.substring(RETROARCH_CORE.length)?.takeIf { it.isNotEmpty() }

    fun isRetroArch(id: String?): Boolean = id == RETROARCH || coreOf(id) != null

    /** The name of a core in RetroArch's list, else the libretro name. */
    fun coreName(platform: String, core: String): String =
        retroArchCores(platform).firstOrNull { it.first == core }?.second
            ?: RETROARCH_CORES.values.flatten().firstOrNull { it.first == core }?.second ?: core

    /**
     * What an id is called in the windows: "RetroArch: mGBA" for RetroArch
     * with a core, the app's name for a standalone.
     */
    fun nameOf(platform: String, id: String): String = when {
        isRetroArch(id) && platform in Systems.NO_RETROARCH -> "No emulator yet"
        id == RETROARCH -> if (retroArchCores(platform).size > 1)
            "RetroArch: " + coreName(platform, retroArchCore("", platform)) else "RetroArch"
        coreOf(id) != null -> "RetroArch: " + coreName(platform, coreOf(id)!!)
        else -> Standalones.byId(id)?.name ?: id
    }

    /** As [nameOf], with an app of the player's by its own name. */
    fun nameOf(context: Context, platform: String, id: String): String =
        customPackage(id)?.let { appLabel(context, it) } ?: nameOf(platform, id)

    // ------------------------------------------ an app of the player's ---
    //
    // Any installed app can be a system's or a game's emulator: "app:" and
    // its package. D-Slot knows nothing of how it wants a game, so it gets
    // one the way a file manager hands a file over (open this document).

    private const val CUSTOM = "app:"
    fun customId(packageName: String): String = CUSTOM + packageName
    fun customPackage(id: String?): String? = id?.takeIf { it.startsWith(CUSTOM) }?.removePrefix(CUSTOM)

    private fun installedApp(context: Context, packageName: String): Boolean = try {
        context.packageManager.getPackageInfo(packageName, 0); true
    } catch (_: PackageManager.NameNotFoundException) { false }

    fun appLabel(context: Context, packageName: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString().ifBlank { packageName }
    } catch (_: Exception) { packageName }

    /** The apps the player chose for a system so far, offered for all of
     *  its games from then on. */
    private fun customKey(platform: String) = "custom_apps_$platform"
    private fun customApps(context: Context, platform: String): List<String> =
        prefs(context).getStringSet(customKey(platform), emptySet()).orEmpty().sorted()
    private fun rememberCustom(context: Context, platform: String, packageName: String) {
        val all = prefs(context).getStringSet(customKey(platform), emptySet()).orEmpty() + packageName
        prefs(context).edit().putStringSet(customKey(platform), all).apply()
    }

    private fun customIntent(context: Context, packageName: String, rom: Uri): Intent? {
        for (type in listOf("application/octet-stream", "*/*")) {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(rom, type)
                setPackage(packageName)
                if (rom.scheme == "content") {
                    clipData = android.content.ClipData.newRawUri("rom", rom)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            if (context.packageManager.resolveActivity(intent, 0) != null) return intent
        }
        return null
    }

    /** CHOOSE AN APP: every app with an icon on this handheld. `title` is
     *  the window it was opened from. */
    private fun pickApp(activity: Activity, title: String, what: String,
                        onClose: () -> Unit, onPicked: (String) -> Unit) {
        val pm = activity.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .mapNotNull { it.activityInfo?.packageName }.distinct()
            .filter { it != activity.packageName }
            .map { it to appLabel(activity, it) }
            .sortedBy { it.second.lowercase(Locale.ROOT) }
        val dialog = DSlotModalDialog(activity, title, "The app that opens $what. It is sent the game as a " +
            "file to open: most emulators take that, some only open games from their own list.",
            onDismiss = onClose)
        for ((packageName, label) in apps) {
            dialog.addRow(label) {
                onPicked(packageName)
                dialog.dismiss()
            }
        }
        dialog.addButton("BACK") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }

    /** The window's entries for RetroArch: one per core where a system has
     *  several, else RetroArch with the system's core. */
    fun retroArchOptions(platform: String): List<Pair<String, String>> {
        val cores = retroArchCores(platform)
        if (cores.size <= 1) return listOf(RETROARCH to "RetroArch")
        return cores.map { (core, name) -> retroArchWith(core) to "RetroArch: $name" }
    }

    /** The window's entry for a stored id: plain RetroArch (before cores
     *  could be chosen) is RetroArch with the system's own core. */
    fun optionIndex(options: List<Pair<String, String>>, platform: String, id: String): Int {
        val exact = options.indexOfFirst { it.first == id }
        if (exact >= 0) return exact
        if (id == RETROARCH) {
            val core = options.indexOfFirst { it.first == retroArchWith(retroArchCore("", platform)) }
            if (core >= 0) return core
            return options.indexOfFirst { isRetroArch(it.first) }
        }
        return -1
    }

    /**
     * The emulator a system's carts open in. Before the picker a system was
     * RetroArch or not (a boolean); a system defaults to its first installed
     * standalone, else RetroArch.
     */
    fun choice(context: Context, platform: String?): String {
        if (platform == null) return RETROARCH
        val stored = prefs(context).getString(choiceKey(platform), null)
            ?: if (prefs(context).getBoolean(keyFor(platform), false)) RETROARCH else null
        if (stored != null && stored != LEGACY_BUILT_IN) return stored
        return Standalones.forPlatform(platform)
            .firstOrNull { Standalones.installedPackage(context, it) != null }?.id ?: RETROARCH
    }

    /** Whether the player chose this system's emulator (the setup wizard
     *  shows that choice first, else its own suggestion). */
    fun hasChoice(context: Context, platform: String): Boolean {
        val stored = prefs(context).getString(choiceKey(platform), null)
        return (stored != null && stored != LEGACY_BUILT_IN) || prefs(context).getBoolean(keyFor(platform), false)
    }

    fun setChoice(context: Context, platform: String, id: String) {
        prefs(context).edit().putString(choiceKey(platform), id).remove(keyFor(platform)).apply()
    }

    /** What the window offers a system: (id, name), installed apps only. */
    fun options(context: Context, platform: String): List<Pair<String, String>> = buildList {
        if (platform !in Systems.NO_RETROARCH) addAll(retroArchOptions(platform))
        for (emulator in Standalones.forPlatform(platform)) {
            if (Standalones.installedPackage(context, emulator) != null) add(emulator.id to emulator.name)
        }
        for (packageName in customApps(context, platform)) {
            if (installedApp(context, packageName)) add(customId(packageName) to appLabel(context, packageName))
        }
    }

    /** LAUNCH WITH: one game's own emulator, by its portable key
     *  (GameKeys.key, as labels and Cart Studio shells are kept). */
    private const val GAME_PREFS = "dslot_launch_with"
    private fun gameKey(key: String) = "game_$key"

    fun gameChoice(context: Context, key: String): String? =
        context.getSharedPreferences(GAME_PREFS, Context.MODE_PRIVATE).getString(gameKey(key), null)

    /** Null puts the game back on its system's emulator. */
    fun setGameChoice(context: Context, key: String, id: String?) {
        val edit = context.getSharedPreferences(GAME_PREFS, Context.MODE_PRIVATE).edit()
        if (id == null) edit.remove(gameKey(key)) else edit.putString(gameKey(key), id)
        edit.apply()
    }

    /** A game's own choice still plays here: RetroArch (it says itself
     *  when it's missing) or an installed app. */
    private fun playable(context: Context, id: String): Boolean = when {
        id == LEGACY_BUILT_IN -> false
        isRetroArch(id) -> true
        customPackage(id) != null -> installedApp(context, customPackage(id)!!)
        else -> Standalones.byId(id)?.let { Standalones.installedPackage(context, it) != null } == true
    }

    /** The emulator a game opens in: its own (LAUNCH WITH), else its system's. */
    fun choiceFor(context: Context, platform: String?, key: String?): String {
        if (platform == null) return RETROARCH
        val own = key?.let { gameChoice(context, it) }
        if (own != null && playable(context, own)) return own
        return choice(context, platform)
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The system's emulator draws a game on both screens (DS, 3DS, or a
     *  standalone app made for two), leaving none for a guide. */
    fun drawsBothScreens(context: Context, platform: String, key: String? = null): Boolean =
        platform in Systems.DUAL_SCREEN || Standalones.byId(choiceFor(context, platform, key))?.dualScreen == true

    /** The game (or its system) opens in RetroArch, not a standalone app. */
    fun usesRetroArch(context: Context, platform: String, key: String? = null): Boolean =
        platform !in Systems.NO_RETROARCH &&
            choiceFor(context, platform, key).let { Standalones.byId(it) == null && customPackage(it) == null } &&
            chosenPackage(context) != null

    /** RetroArch builds installed on this handheld, in [PACKAGES] order. */
    fun installed(context: Context): List<String> = PACKAGES.filter { name ->
        try {
            context.packageManager.getPackageInfo(name, 0); true
        } catch (_: PackageManager.NameNotFoundException) { false }
    }

    /** The build the player chose, else the first installed one. */
    fun chosenPackage(context: Context): String? {
        val present = installed(context)
        val saved = prefs(context).getString(KEY_PACKAGE, null)
        return saved?.takeIf { it in present } ?: present.firstOrNull()
    }

    fun setPackage(context: Context, name: String) {
        prefs(context).edit().putString(KEY_PACKAGE, name).apply()
    }

    /**
     * RetroArch's core for slot.'s libretro key. They are the same names,
     * except slot.'s own chips: PokeDaisy falls back to the board's first
     * core, and the player's real PICO-8 to fake-08.
     */
    fun retroArchCore(core: String, platform: String?): String {
        val key = core.lowercase(Locale.ROOT)
        return when (key) {
            "pokedaisy" -> if (platform == Systems.GBA) "mgba" else "gambatte"
            "pico8" -> "fake08"
            // The Wii's socket is Dolphin, as the GameCube's.
            "dolphin_wii" -> "dolphin"
            "" -> Systems.row(platform)?.cores?.firstOrNull()?.let { retroArchCore(it, platform) } ?: "mgba"
            else -> key
        }
    }

    /**
     * The shelf of a cart, from the cartridge extension slot. already read
     * (inside a .zip too): a Neo Geo set is its own, a .gb the Game Boy's.
     */
    fun platformForExt(ext: String): String? = when (ext.lowercase(Locale.ROOT)) {
        Systems.NEOGEO_SET -> Systems.NEOGEO
        else -> Systems.platformFor(ext)
    }

    /**
     * A document's real path, which RetroArch opens itself: the external
     * storage provider's ids read "primary:ROMs/gba/game.gba" for internal
     * storage and "1234-ABCD:ROMs/..." for an SD card. Null for any other
     * provider, which RetroArch cannot read.
     */
    /**
     * The file path of a document of Android's storage, as RetroArch and the
     * emulators read games: internal storage ("primary:"), its Documents
     * ("home:"), an SD card or USB drive by its volume (the usual "1A2B-3C4D",
     * or any other name `volumes` finds, e.g. a card formatted as ext4 or
     * f2fs, whose name is a long UUID), and the Downloads provider's
     * "raw:/storage/..." documents.
     */
    fun pathForDocumentId(documentId: String, primaryRoot: String,
                          volumes: (String) -> String? = { null }): String? {
        if (documentId.startsWith("raw:")) {
            val raw = documentId.removePrefix("raw:")
            return raw.takeIf { it.startsWith("/storage/") && it.split('/').none { part -> part == ".." } }
        }
        val colon = documentId.indexOf(':')
        if (colon <= 0) return null
        val volume = documentId.substring(0, colon)
        val rest = documentId.substring(colon + 1).trimStart('/')
        if (rest.isEmpty() || rest.split('/').any { it == ".." }) return null
        val top = volumeRoot(volume, primaryRoot, volumes) ?: return null
        return "$top/$rest"
    }

    /** Where a storage volume's files are, or null for a volume that isn't storage. */
    fun volumeRoot(volume: String, primaryRoot: String, volumes: (String) -> String? = { null }): String? = when {
        volume.equals("primary", ignoreCase = true) -> primaryRoot
        volume.equals("home", ignoreCase = true) -> "$primaryRoot/Documents"
        volume.matches(Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) -> "/storage/$volume"
        else -> volumes(volume)?.trimEnd('/')
    }

    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    private const val DOWNLOADS_AUTHORITY = "com.android.providers.downloads.documents"

    /** Android's own name for a volume D-Slot doesn't know by its shape:
     *  the mounted SD card or USB drive with that UUID, else the folder of
     *  that name under /storage. */
    private fun storageVolume(context: Context?, volume: String): String? {
        if (context != null && android.os.Build.VERSION.SDK_INT >= 30) {
            try {
                val manager = context.getSystemService(android.os.storage.StorageManager::class.java)
                manager?.storageVolumes?.firstOrNull { it.uuid.equals(volume, ignoreCase = true) }
                    ?.directory?.absolutePath?.let { return it }
            } catch (_: Exception) {
            }
        }
        return java.io.File("/storage/$volume").takeIf { it.isDirectory }?.absolutePath
    }

    fun pathFor(uri: Uri, context: Context? = null): String? {
        if (uri.scheme == "file") return uri.path
        if (uri.authority != EXTERNAL_STORAGE_AUTHORITY && uri.authority != DOWNLOADS_AUTHORITY) return null
        val id = try { DocumentsContract.getDocumentId(uri) } catch (_: Exception) { return null }
        @Suppress("DEPRECATION")
        val primary = Environment.getExternalStorageDirectory().absolutePath
        if (uri.authority == DOWNLOADS_AUTHORITY && !id.startsWith("raw:")) return null
        val path = pathForDocumentId(id, primary) { storageVolume(context, it) }
        if (path == null) DSlotLog.i("RetroArchLaunch", "No file path for document $id")
        return path
    }

    // ------------------------------------- Network Commands, turned on ---

    private const val KEY_REMOTE_FIX = "remote_fix"

    /** The player asked D-Slot to turn RetroArch's Network Commands on
     *  itself (the in-game Controls tab). */
    fun remoteFix(context: Context): Boolean = prefs(context).getBoolean(KEY_REMOTE_FIX, false)
    fun setRemoteFix(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean(KEY_REMOTE_FIX, on).remove(KEY_REMOTE_LAST).apply()

    /** How the last game's start went, for the Controls tab to say: the
     *  path of the file RetroArch was handed, or "!" and why there was none;
     *  null when no game has started since the fix was turned on. */
    private const val KEY_REMOTE_LAST = "remote_last"
    fun remoteLast(context: Context): String? = prefs(context).getString(KEY_REMOTE_LAST, null)

    private fun remoteConfig(context: Context, rom: Uri, packageName: String): String? {
        val result = try {
            makeRemoteConfig(context, rom, packageName)
        } catch (error: Exception) {
            DSlotLog.e("RetroArchLaunch", "No config for the Controls tab", error)
            "!" + (error.message ?: error.javaClass.simpleName)
        }
        prefs(context).edit().putString(KEY_REMOTE_LAST, result).apply()
        DSlotLog.i("RetroArchLaunch", "Controls config: $result")
        return result.takeIf { !it.startsWith("!") }
    }

    /**
     * The path of D-Slot's config for RetroArch (RetroArchRemote), kept at
     * the top of the folder the game is in and made or put right when it
     * isn't as it should be; null when it can't be, and RetroArch then
     * starts with its own retroarch.cfg as before.
     */
    private fun makeRemoteConfig(context: Context, rom: Uri, packageName: String): String {
        @Suppress("DEPRECATION")
        val primary = Environment.getExternalStorageDirectory().absolutePath
        val main = "$primary/Android/data/$packageName/files/retroarch.cfg"
        val name = RetroArchRemote.CONFIG_NAME
        if (rom.authority != EXTERNAL_STORAGE_AUTHORITY || !DocumentsContract.isTreeUri(rom))
            return "!the game isn't in a ROM folder on internal storage or an SD card"
        val root = DocumentsContract.getTreeDocumentId(rom)
        val folder = (if (root.endsWith(":")) {
            volumeRoot(root.dropLast(1), primary) { storageVolume(context, it) }
        } else pathForDocumentId(root, primary) { storageVolume(context, it) }) ?: return "!the ROM folder has no path RetroArch can read ($root)"
        val resolver = context.contentResolver
        val file = DocumentsContract.buildDocumentUriUsingTree(rom,
            if (root.endsWith(":")) root + name else "$root/$name")
        val old = try {
            resolver.openInputStream(file)?.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (_: Exception) { null }
        if (old != null && RetroArchRemote.configValid(old, main)) return "$folder/$name"
        val target = (if (old != null) file else DocumentsContract.createDocument(resolver,
            DocumentsContract.buildDocumentUriUsingTree(rom, root), "application/octet-stream", name))
            ?: return "!Android wouldn't make $name in the ROM folder"
        val text = RetroArchRemote.repairedConfig(old.orEmpty(), main)
        resolver.openOutputStream(target, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            ?: return "!$name can't be written in the ROM folder"
        // Android may have named the new file differently.
        val named = DocumentsContract.getDocumentId(target).substringAfterLast('/').substringAfterLast(':')
        return if (named == name) "$folder/$name" else "!Android named the file $named"
    }

    /** RetroArch's launch, as Argosy and ES-DE send it. */
    fun intent(packageName: String, romPath: String, core: String, config: String? = null): Intent {
        @Suppress("DEPRECATION")
        val sdcard = Environment.getExternalStorageDirectory().absolutePath
        val dataDir = "/data/data/$packageName"
        val external = "$sdcard/Android/data/$packageName/files"
        return Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName(packageName, ACTIVITY)
            putExtra("ROM", romPath)
            putExtra("LIBRETRO", "$dataDir/cores/${core}_libretro_android.so")
            putExtra("CONFIGFILE", config ?: "$external/retroarch.cfg")
            putExtra("IME", "com.android.inputmethod.latin/.LatinIME")
            putExtra("DATADIR", dataDir)
            putExtra("SDCARD", sdcard)
            putExtra("EXTERNAL", external)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or
                Intent.FLAG_ACTIVITY_NO_HISTORY)
        }
    }

    /** Why a cart can't leave for its emulator, or null once it has been sent. */
    fun launch(activity: Activity, uri: Uri, fileName: String, platform: String, core: String,
               key: String? = null): String? {
        // A game Peanuts Native built opens in it, whatever the Switch's
        // emulator; Peanuts Native opens nothing else (Diego 2026-12-10).
        val native = Standalones.nativeGame(fileName)
        val picked = choiceFor(activity, platform, key)
        val chosen = when {
            native -> Standalones.PEANUTS
            picked == Standalones.PEANUTS -> Standalones.forPlatform(platform)
                .firstOrNull { it.id != Standalones.PEANUTS && Standalones.installedPackage(activity, it) != null }?.id
                ?: return "Peanuts Native opens only the games it built (.nup). Install Eden for this game."
            else -> picked
        }
        if (native && Standalones.byId(Standalones.PEANUTS)?.let { Standalones.installedPackage(activity, it) } == null)
            return "Install Peanuts Native to play the games it built."
        val custom = customPackage(chosen)
        if (custom != null) {
            val name = appLabel(activity, custom)
            if (!installedApp(activity, custom))
                return "$name isn't installed. Choose another emulator in Apps > Emulators."
            // A fork of an emulator D-Slot knows (Azahar's, melonDS's) is
            // started the way that emulator is; any other app is handed
            // the game as a document to open.
            val like = Standalones.forPlatform(platform).firstOrNull { Standalones.hasActivity(activity, it, custom) }
            val intent = like?.let { Standalones.intent(it, custom, uri, pathFor(uri, activity)) }
                ?: customIntent(activity, custom, uri)
                ?: return "$name doesn't open games sent to it. Choose another emulator for this game."
            return send(activity, intent, "Sending $fileName to $custom", name)
        }
        val standalone = Standalones.byId(chosen)
        if (standalone != null) {
            val pkg = Standalones.installedPackage(activity, standalone)
                ?: return "Install ${standalone.name}, or choose another emulator in Apps > Emulators."
            val intent = Standalones.intent(standalone, pkg, uri, pathFor(uri, activity))
                ?: return "${standalone.name} can't open games from this folder. Choose your ROM folder on internal storage or an SD card."
            return send(activity, intent, "Sending $fileName to ${standalone.name}", standalone.name)
        }
        if (platform in Systems.NO_RETROARCH)
            return "Install an emulator in Apps > Get Apps, or press START and choose Launch With."
        val pkg = chosenPackage(activity)
            ?: return "Install an emulator for this system, then choose it in Apps > Emulators."
        val path = pathFor(uri, activity)
            ?: return "RetroArch can't open games from this folder. Choose your ROM folder on internal storage or an SD card."
        val raCore = coreOf(chosen) ?: retroArchCore(core, platform)
        val config = if (remoteFix(activity)) remoteConfig(activity, uri, pkg) else null
        return send(activity, intent(pkg, path, raCore, config),
            "Sending $fileName to $pkg with $raCore" + if (config != null) " and $config" else "", "RetroArch")
    }

    private fun send(activity: Activity, intent: Intent, log: String, name: String): String? = try {
        DSlotLog.i("RetroArchLaunch", log)
        activity.startActivity(intent)
        null
    } catch (error: Exception) {
        DSlotLog.e("RetroArchLaunch", "Cannot start $name", error)
        "Couldn't open $name."
    }

    /** Apps > Emulators: the RetroArch build, then one row per system and
     *  its emulator. Artwork and the second screen are in Settings > Artwork. */
    fun openWindow(activity: Activity, onClosed: () -> Unit) {
        // The bottom screen shows the highlighted system while Emulators is up.
        val onClose = { SecondScreen.windowCard = null; onClosed() }
        fun systemCard(name: String, playing: String, choices: Int) = SecondScreen.Card(name, "Emulators",
            "Plays with $playing." + if (choices > 1) " Left and right choose another of the $choices installed." else "")
        val present = installed(activity)
        val message = if (present.isEmpty()) {
            "Showing installed apps. Get Apps adds more emulators."
        } else {
            "Choose a default for each system. Download cores in RetroArch."
        }
        var replaced = false
        val dialog = DSlotModalDialog(activity, "EMULATORS", message, onDismiss = { if (!replaced) onClose() })
        if (present.size > 1) {
            val current = present.indexOf(chosenPackage(activity)).coerceAtLeast(0)
            dialog.addChoice("RETROARCH", present, current) { setPackage(activity, present[it]) }
        }
        val missing = mutableListOf<String>()
        var first = true
        for ((platform, name) in SYSTEM_NAMES.filter { Systems.row(it.first) != null }) {
            val options = options(activity, platform).filter { present.isNotEmpty() || !isRetroArch(it.first) }
            if (options.isEmpty()) {
                missing.add(name)
                continue
            }
            if (first) {
                dialog.addSection("SYSTEM DEFAULTS")
                first = false
            }
            val original = choice(activity, platform)
            val current = optionIndex(options, platform, original)
            val labels = options.map { it.second }
            val offset = if (current < 0) 1 else 0
            val shownLabels = if (current < 0) listOf("Unavailable") + labels else labels
            val row = dialog.addChoice(name.uppercase(Locale.ROOT), shownLabels, current + offset) {
                setChoice(activity, platform, if (it < offset) original else options[it - offset].first)
                SecondScreen.windowCard = systemCard(name, shownLabels[it], labels.size)
            }
            dialog.onFocus(row) {
                val now = optionIndex(options, platform, choice(activity, platform))
                SecondScreen.windowCard = systemCard(name, if (now < 0) "nothing installed yet" else labels[now], labels.size)
            }
        }
        if (missing.isNotEmpty()) {
            dialog.addSection("NO EMULATOR INSTALLED")
            dialog.addText(missing.joinToString(", "))
        }
        val getApps = dialog.addRow("GET APPS") {
            replaced = true
            dialog.dismiss()
            AppStore.openWindow(activity) { openWindow(activity, onClose) }
        }
        dialog.onFocus(getApps) {
            SecondScreen.windowCard = SecondScreen.Card("Get Apps", "Emulators",
                "Install and update emulators and other apps from Obtainium lists.")
        }
        dialog.setLegend("LEFT RIGHT" to "CHANGE", "A" to "SELECT", "B" to "BACK")
        // Any other app, for a system: the system, then the app.
        val another = dialog.addRow("USE ANOTHER APP") {
            replaced = true
            dialog.dismiss()
            pickSystem(activity) { openWindow(activity, onClose) }
        }
        dialog.onFocus(another) {
            SecondScreen.windowCard = SecondScreen.Card("Use Another App", "Emulators",
                "Play a system with any installed app, even one D-Slot doesn't list.")
        }
        dialog.addButton("DONE") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }

    private fun pickSystem(activity: Activity, back: () -> Unit) {
        var replaced = false
        val dialog = DSlotModalDialog(activity, "EMULATORS", "The system to play with an app of your choosing.",
            onDismiss = { if (!replaced) back() })
        for ((platform, name) in SYSTEM_NAMES.filter { Systems.row(it.first) != null }) {
            dialog.addRow(name) {
                replaced = true
                dialog.dismiss()
                pickApp(activity, "EMULATORS", "$name games", back) { packageName ->
                    rememberCustom(activity, platform, packageName)
                    setChoice(activity, platform, customId(packageName))
                }
            }
        }
        dialog.addButton("BACK") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }

    /**
     * LAUNCH WITH (START on the shelf): how one game opens. System default
     * follows Apps > Emulators; any other row is this game's own, kept
     * by its portable key, so it survives rescans and other handhelds.
     */
    fun openLaunchWith(activity: Activity, platform: String, title: String, key: String,
                       gameName: String? = null, note: String? = null, discs: List<Int> = emptyList(),
                       onScrape: (() -> Unit)? = null, onClose: () -> Unit) {
        val system = SYSTEM_NAMES.firstOrNull { it.first == platform }?.second ?: platform
        val own = gameChoice(activity, key)
        val emulator = nameOf(activity, platform, own ?: choice(activity, platform))
        var replaced = false
        val dialog = DSlotModalDialog(activity, "GAME OPTIONS",
            "$title\n$system" + note?.let { "\n$it" }.orEmpty(),
            onDismiss = { if (!replaced) onClose() })
        dialog.addSection("PLAY")
        dialog.addRow("Launch with  ·  $emulator") {
            replaced = true
            dialog.dismiss()
            chooseGameEmulator(activity, platform, title, key) {
                if (!activity.isFinishing && !activity.isDestroyed)
                    openLaunchWith(activity, platform, title, key, gameName, note, discs, onScrape, onClose)
                else onClose()
            }
        }
        // A game on several discs is one cart: the disc it starts (Discs).
        if (discs.size > 1) {
            val at = discs.indexOf(Discs.chosen(activity, key)).coerceAtLeast(0)
            dialog.addChoice("DISC", discs.map { "Disc $it" }, at) { chosen ->
                // The first disc is the cart's own: no choice kept for it.
                Discs.setChosen(activity, key, if (chosen == 0) 0 else discs[chosen])
            }
        }
        if (gameName != null || onScrape != null) dialog.addSection("LIBRARY")
        // Where the game stands for its player (Backlog), counted on the
        // systems page's PROFILE tab; kept by its portable name.
        if (gameName != null) {
            val dir = activity.filesDir
            dialog.addChoice("STATUS", Backlog.STATUSES.map { it.second },
                Backlog.index(Backlog.get(dir, gameName))) { chosen ->
                val status = Backlog.STATUSES[chosen].first
                Thread({ Backlog.set(dir, gameName, status) }, "slot-backlog").start()
            }
        }
        // The player's own collections it is in (Collections).
        if (gameName != null) {
            dialog.addRow("COLLECTIONS") {
                replaced = true
                dialog.dismiss()
                Collections.forGame(activity, title, gameName, onClose)
            }
        }
        // The screenshots taken while this game played (ScreenshotGallery).
        if (gameName != null) {
            dialog.addRow("SCREENSHOTS") {
                if (!ScreenshotGallery.allowed(activity)) {
                    activity.requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE),
                        ScreenshotGallery.REQUEST)
                    DSlotToast.makeText(activity, "Allow D-Slot to see your pictures, then press SCREENSHOTS again.",
                        android.widget.Toast.LENGTH_LONG).show()
                    return@addRow
                }
                Thread({
                    val shots = try { ScreenshotGallery.find(activity, gameName) } catch (_: Exception) { emptyList() }
                    activity.runOnUiThread {
                        if (activity.isFinishing) return@runOnUiThread
                        if (shots.isEmpty()) {
                            DSlotToast.makeText(activity, "No screenshots of this game yet. Ones taken while it " +
                                "plays from D-Slot gather here.", android.widget.Toast.LENGTH_LONG).show()
                        } else {
                            replaced = true
                            dialog.dismiss()
                            ScreenshotGallery.open(activity, title, shots, onClose)
                        }
                    }
                }, "slot-screenshots-find").start()
            }
        }
        if (onScrape != null) {
            dialog.addRow("SCRAPE THIS GAME") {
                replaced = true
                dialog.dismiss()
                onScrape()
            }
        }
        dialog.addButton("DONE") { dialog.dismiss() }
        if (gameName != null || discs.size > 1)
            dialog.setLegend("LEFT RIGHT" to "CHANGE", "A" to "SELECT", "B" to "BACK")
        dialog.show()
    }

    private fun chooseGameEmulator(activity: Activity, platform: String, title: String,
                                   key: String, onClose: () -> Unit) {
        val retroArch = chosenPackage(activity)
        val options = options(activity, platform).filter { retroArch != null || !isRetroArch(it.first) }
        val own = gameChoice(activity, key)
        val current = own?.let { optionIndex(options, platform, it) }?.takeIf { it >= 0 }
        var replaced = false
        val dialog = DSlotModalDialog(activity, "LAUNCH WITH",
            "$title\nChoose an emulator for this game only.",
            onDismiss = { if (!replaced) onClose() })
        if (own != null && current == null) dialog.addText("Saved emulator unavailable. Choose a replacement.")
        dialog.addSection("EMULATOR")
        fun mark(chosen: Boolean) = if (chosen) "  (chosen)" else ""
        val rows = ArrayList<android.widget.TextView>()
        rows.add(dialog.addRow("System default: ${nameOf(activity, platform, choice(activity, platform))}" + mark(own == null)) {
            setGameChoice(activity, key, null)
            dialog.dismiss()
        })
        options.forEachIndexed { i, (id, name) ->
            rows.add(dialog.addRow(name + mark(current == i)) {
                setGameChoice(activity, key, id)
                dialog.dismiss()
            })
        }
        dialog.addRow("Another app…") {
            replaced = true
            dialog.dismiss()
            pickApp(activity, "LAUNCH WITH", title, onClose) { packageName ->
                rememberCustom(activity, platform, packageName)
                setGameChoice(activity, key, customId(packageName))
            }
        }
        // Emulators not installed yet, when Get Apps can fetch them: the
        // ones its lists name, or every one while no list has been loaded.
        val kept = AppStore.kept(activity).map { it.id }.toSet()
        var downloadsShown = false
        fun get(name: String, packages: List<String>) {
            if (kept.isNotEmpty() && packages.none { it in kept }) return
            if (!downloadsShown) {
                dialog.addSection("GET APPS")
                downloadsShown = true
            }
            dialog.addRow("Get $name") {
                replaced = true
                dialog.dismiss()
                AppStore.openFor(activity, name, packages, onClose)
            }
        }
        if (retroArch == null && platform !in Systems.NO_RETROARCH) get("RetroArch", PACKAGES)
        for (emulator in Standalones.forPlatform(platform)) {
            if (Standalones.installedPackage(activity, emulator) == null) get(emulator.name, emulator.packages)
        }
        // A core is RetroArch's own to fetch: its folder is closed to
        // every other app, so the window can only take the player there.
        if (retroArch != null && retroArchOptions(platform).isNotEmpty()) {
            dialog.addRow("DOWNLOAD CORES IN RETROARCH") {
                val open = activity.packageManager.getLaunchIntentForPackage(retroArch)
                if (open != null) {
                    DSlotToast.makeText(activity, "In RetroArch: Online Updater > Core Downloader " +
                        "(or Load Core > Download a Core).", android.widget.Toast.LENGTH_LONG).show()
                    runCatching { activity.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
        }
        dialog.show()
        // The game's present choice is the row focused first.
        rows.getOrNull(if (current == null) 0 else current + 1)?.let { row -> row.post { row.requestFocus() } }
    }
}
