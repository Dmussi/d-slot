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
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun usesRetroArch(context: Context, platform: String?): Boolean =
        platform != null && prefs(context).getBoolean(keyFor(platform), false)

    fun setUsesRetroArch(context: Context, platform: String, on: Boolean) {
        prefs(context).edit().putBoolean(keyFor(platform), on).apply()
    }

    fun anyRetroArch(context: Context): Boolean =
        SYSTEM_NAMES.any { usesRetroArch(context, it.first) }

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

    /** Why a cart can't go to RetroArch, or null once it has been sent. */
    fun launch(activity: Activity, uri: Uri, fileName: String, platform: String, core: String): String? {
        val pkg = chosenPackage(activity) ?: return "Install RetroArch, or choose Built-in in Library > Emulators."
        val path = pathFor(uri)
            ?: return "RetroArch can't open games from this folder. Choose your ROM folder on internal storage or an SD card."
        val raCore = retroArchCore(core, platform)
        return try {
            SlotLog.i("RetroArchLaunch", "Sending $fileName to $pkg with $raCore")
            activity.startActivity(intent(pkg, path, raCore))
            null
        } catch (error: Exception) {
            SlotLog.e("RetroArchLaunch", "Cannot start RetroArch", error)
            "Couldn't open RetroArch."
        }
    }

    /** Library > Emulators: one row per system, Built-in or RetroArch. */
    fun openWindow(activity: Activity, onClose: () -> Unit) {
        val present = installed(activity)
        val message = if (present.isEmpty()) {
            "RetroArch isn't installed. Systems set to RetroArch will ask for it."
        } else {
            "RetroArch plays with its own settings, saves and states. The shelf stays slot.'s."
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
        val values = listOf("Built-in", "RetroArch")
        for ((platform, name) in SYSTEM_NAMES) {
            val on = usesRetroArch(activity, platform)
            dialog.addChoice(name.uppercase(Locale.ROOT), values, if (on) 1 else 0) {
                setUsesRetroArch(activity, platform, it == 1)
            }
        }
        dialog.addButton("DONE") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }
}
