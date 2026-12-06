package fyi.slot.konkr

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
 * Library > Emulators (Dmussi fork): a system can be played by slot.'s own
 * cores, as before, or handed to the player's own RetroArch, which runs the
 * cart with its own retroarch.cfg: its shaders, overlays, core options,
 * hotkeys, and the save folders the player keeps in sync with Syncthing.
 *
 * The shelf, labels, Cart Studio and RomM downloads stay slot.'s; the game
 * itself, its saves and its states are RetroArch's while it plays.
 */
internal object RetroArchLaunch {
    private const val PREFS = "slot_retroarch_launch"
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
    )

    /** Each system's emulator: slot.'s own cores, RetroArch, or a standalone app's id. */
    const val BUILT_IN = "builtin"
    const val RETROARCH = "retroarch"
    private fun choiceKey(platform: String) = "emulator_$platform"

    /**
     * slot. plays the system itself: it has cores (not the Nintendo DS or
     * 3DS) and this APK carries them (the fork's APK carries none, like
     * ES-DE every system leaves for an emulator).
     */
    fun hasBuiltIn(context: Context, platform: String): Boolean {
        val core = Systems.row(platform)?.cores?.firstOrNull() ?: return false
        val dir = context.applicationInfo.nativeLibraryDir ?: return false
        return java.io.File(dir, "lib${core}_libretro.so").isFile
    }

    /**
     * The emulator a system's carts open in. Before the picker a system was
     * RetroArch or not (a boolean); systems with no built-in cores default to
     * their first installed standalone, else RetroArch.
     */
    fun choice(context: Context, platform: String?): String {
        if (platform == null) return BUILT_IN
        val stored = prefs(context).getString(choiceKey(platform), null)
            ?: if (prefs(context).getBoolean(keyFor(platform), false)) RETROARCH else null
        if (stored != null && (stored != BUILT_IN || hasBuiltIn(context, platform))) return stored
        if (hasBuiltIn(context, platform)) return BUILT_IN
        return Standalones.forPlatform(platform)
            .firstOrNull { Standalones.installedPackage(context, it) != null }?.id ?: RETROARCH
    }

    fun setChoice(context: Context, platform: String, id: String) {
        prefs(context).edit().putString(choiceKey(platform), id).remove(keyFor(platform)).apply()
    }

    /** What the window offers a system: (id, name), installed apps only. */
    fun options(context: Context, platform: String): List<Pair<String, String>> = buildList {
        if (hasBuiltIn(context, platform)) add(BUILT_IN to "Built-in")
        add(RETROARCH to "RetroArch")
        for (emulator in Standalones.forPlatform(platform)) {
            if (Standalones.installedPackage(context, emulator) != null) add(emulator.id to emulator.name)
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The system's emulator draws a game on both screens (DS, 3DS, or a
     *  standalone app made for two), leaving none for a guide. */
    fun drawsBothScreens(context: Context, platform: String): Boolean =
        platform in Systems.EXTERNAL_ONLY || Standalones.byId(choice(context, platform))?.dualScreen == true

    fun leavesSlot(context: Context, platform: String?): Boolean =
        platform != null && choice(context, platform) != BUILT_IN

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
            "" -> Systems.row(platform)?.cores?.firstOrNull() ?: "mgba"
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
    fun pathForDocumentId(documentId: String, primaryRoot: String): String? {
        val colon = documentId.indexOf(':')
        if (colon <= 0) return null
        val volume = documentId.substring(0, colon)
        val rest = documentId.substring(colon + 1).trimStart('/')
        if (rest.isEmpty() || rest.split('/').any { it == ".." }) return null
        return when {
            volume.equals("primary", ignoreCase = true) -> "$primaryRoot/$rest"
            volume.matches(Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) -> "/storage/$volume/$rest"
            else -> null
        }
    }

    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    fun pathFor(uri: Uri): String? {
        if (uri.scheme == "file") return uri.path
        if (uri.authority != EXTERNAL_STORAGE_AUTHORITY) return null
        val id = try { DocumentsContract.getDocumentId(uri) } catch (_: Exception) { return null }
        @Suppress("DEPRECATION")
        val primary = Environment.getExternalStorageDirectory().absolutePath
        return pathForDocumentId(id, primary)
    }

    /** RetroArch's launch, as Argosy and ES-DE send it. */
    fun intent(packageName: String, romPath: String, core: String): Intent {
        @Suppress("DEPRECATION")
        val sdcard = Environment.getExternalStorageDirectory().absolutePath
        val dataDir = "/data/data/$packageName"
        val external = "$sdcard/Android/data/$packageName/files"
        return Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName(packageName, ACTIVITY)
            putExtra("ROM", romPath)
            putExtra("LIBRETRO", "$dataDir/cores/${core}_libretro_android.so")
            putExtra("CONFIGFILE", "$external/retroarch.cfg")
            putExtra("IME", "com.android.inputmethod.latin/.LatinIME")
            putExtra("DATADIR", dataDir)
            putExtra("SDCARD", sdcard)
            putExtra("EXTERNAL", external)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or
                Intent.FLAG_ACTIVITY_NO_HISTORY)
        }
    }

    /** Why a cart can't leave for its emulator, or null once it has been sent. */
    fun launch(activity: Activity, uri: Uri, fileName: String, platform: String, core: String): String? {
        val chosen = choice(activity, platform)
        val standalone = Standalones.byId(chosen)
        if (standalone != null) {
            val pkg = Standalones.installedPackage(activity, standalone)
                ?: return "Install ${standalone.name}, or choose another emulator in Library > Emulators."
            val intent = Standalones.intent(standalone, pkg, uri, pathFor(uri))
                ?: return "${standalone.name} can't open games from this folder. Choose your ROM folder on internal storage or an SD card."
            return send(activity, intent, "Sending $fileName to ${standalone.name}", standalone.name)
        }
        val pkg = chosenPackage(activity) ?: return if (hasBuiltIn(activity, platform)) {
            "Install RetroArch, or choose Built-in in Library > Emulators."
        } else {
            "Install an emulator for this system, then choose it in Library > Emulators."
        }
        val path = pathFor(uri)
            ?: return "RetroArch can't open games from this folder. Choose your ROM folder on internal storage or an SD card."
        val raCore = retroArchCore(core, platform)
        return send(activity, intent(pkg, path, raCore), "Sending $fileName to $pkg with $raCore", "RetroArch")
    }

    private fun send(activity: Activity, intent: Intent, log: String, name: String): String? = try {
        SlotLog.i("RetroArchLaunch", log)
        activity.startActivity(intent)
        null
    } catch (error: Exception) {
        SlotLog.e("RetroArchLaunch", "Cannot start $name", error)
        "Couldn't open $name."
    }

    /** Library > Emulators: one row per system, Built-in or RetroArch. */
    fun openWindow(activity: Activity, onClose: () -> Unit) {
        val present = installed(activity)
        val message = if (present.isEmpty()) {
            "RetroArch isn't installed. Systems set to RetroArch will ask for it."
        } else {
            "RetroArch and other emulators play with their own settings, saves and states. The shelf stays D-Slot's."
        }
        val dialog = SlotModalDialog(activity, "EMULATORS", message, onDismiss = onClose)
        if (present.size > 1) {
            val current = present.indexOf(chosenPackage(activity)).coerceAtLeast(0)
            dialog.addChoice("RETROARCH", present, current) { setPackage(activity, present[it]) }
        }
        if (SecondScreen.available(activity)) {
            dialog.addChoice("SECOND SCREEN", listOf("Off", "Cart & info"),
                if (SecondScreen.enabled(activity)) 1 else 0) {
                SecondScreen.setEnabled(activity, it == 1)
            }
        }
        for ((platform, name) in SYSTEM_NAMES.filter { Systems.row(it.first) != null }) {
            val options = options(activity, platform)
            val current = options.indexOfFirst { it.first == choice(activity, platform) }.coerceAtLeast(0)
            dialog.addChoice(name.uppercase(Locale.ROOT), options.map { it.second }, current) {
                setChoice(activity, platform, options[it].first)
            }
        }
        // Art and info an ES-DE install already scraped, read first.
        val esde = EsdeMedia.folderName(activity)
        dialog.addButton(if (esde.isBlank()) "ES-DE MEDIA: CHOOSE FOLDER" else "ES-DE MEDIA: $esde") {
            EsdeMedia.pick(activity)
        }
        // Labels: the player's own ScreenScraper account, over this window.
        val account = ScreenScraperAccount.user(activity)
        dialog.addButton(if (account.isBlank()) "SCREENSCRAPER: SIGN IN" else "SCREENSCRAPER: $account") {
            ScreenScraperAccount.openWindow(activity) { }
        }
        dialog.addButton("DONE") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }
}
