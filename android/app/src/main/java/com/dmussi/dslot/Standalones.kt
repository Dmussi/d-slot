package com.dmussi.dslot

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/**
 * Standalone Android emulators slot. can hand a cart to (Dmussi fork), one
 * chosen per system in Library > Emulators. How each is started follows the
 * launch rules Argosy and ES-DE use for the same apps.
 *
 * The cart goes as its own storage document, with read access granted for
 * that one file, so these apps need no storage permission of their own;
 * apps that only read real paths get one when the ROM folder has one.
 */
internal object Standalones {
    /** How the cart reaches the emulator. */
    enum class Rom {
        /** The document as the intent's data (ACTION_VIEW style). */
        DATA,
        /** The document as a Uri extra under [Emulator.key]. */
        URI_EXTRA,
        /** The document's string form as a String extra under [Emulator.key]. */
        URI_STRING_EXTRA,
        /** A real path as a String extra under [Emulator.key]. */
        PATH_EXTRA,
    }

    data class Emulator(
        val id: String,
        val name: String,
        /** The app's builds, newest package first; the first installed wins. */
        val packages: List<String>,
        val platforms: Set<String>,
        val activity: String,
        val rom: Rom,
        val key: String = "",
        val action: String = Intent.ACTION_VIEW,
        /** The app draws a game on both screens of a dual-screen handheld. */
        val dualScreen: Boolean = false,
        /** An intent category the app's launch rule names (Dolphin's). */
        val category: String? = null,
        /** Boolean extras the launch rule sends (DuckStation's resumeState). */
        val bools: Map<String, Boolean> = emptyMap(),
        /** The rule also clears the app's task to its top (DuckStation). */
        val clearTop: Boolean = false,
        /** The game's real path as a String extra under this key too, when
         *  the folder has one (Peanuts Native's "game", its surest form). */
        val pathAlso: String? = null,
    )

    private const val SWITCH_ACTION = "android.nfc.action.TECH_DISCOVERED"
    const val PEANUTS = "peanuts"
    /** A game Peanuts Native built: it opens only there, and only it. */
    fun nativeGame(fileName: String): Boolean = fileName.endsWith(".nup", ignoreCase = true)

    val ALL: List<Emulator> = listOf(
        Emulator("melonds", "melonDS", listOf("me.magnum.melonds"), setOf(Systems.NDS),
            "me.magnum.melonds.ui.emulator.EmulatorActivity", Rom.URI_EXTRA, "uri",
            action = "me.magnum.melonds.LAUNCH_ROM", dualScreen = true),
        // The nightly is its own app: its launch action follows its id,
        // as MelonDualDS's does.
        Emulator("melondsnightly", "melonDS Nightly", listOf("me.magnum.melonds.nightly"), setOf(Systems.NDS),
            "me.magnum.melonds.ui.emulator.EmulatorActivity", Rom.URI_EXTRA, "uri",
            action = "me.magnum.melonds.nightly.LAUNCH_ROM", dualScreen = true),
        Emulator("melondualds", "WatermelonDS (MelonDualDS)", listOf("me.magnum.melondualds"), setOf(Systems.NDS),
            "me.magnum.melonds.ui.emulator.EmulatorActivity", Rom.URI_EXTRA, "uri",
            action = "me.magnum.melondualds.LAUNCH_ROM", dualScreen = true),
        Emulator("drastic", "DraStic", listOf("com.dsemu.drastic"), setOf(Systems.NDS),
            "com.dsemu.drastic.DraSticActivity", Rom.DATA),
        Emulator("pizzaboyds", "Pizza Boy DS", listOf("com.pizzaemulators.pbds"), setOf(Systems.NDS),
            "com.pizzaemulators.pbds.MainActivity", Rom.URI_STRING_EXTRA, "rom_uri",
            action = Intent.ACTION_MAIN),
        Emulator("azahar", "Azahar", listOf("org.azahar_emu.azahar", "io.github.lime3ds.android",
            "io.github.rfandango.azahar"),
            setOf(Systems.N3DS), "org.citra.citra_emu.activities.EmulationActivity",
            Rom.DATA, dualScreen = true),
        Emulator("borked3ds", "Borked3DS", listOf("io.github.borked3ds.android"), setOf(Systems.N3DS),
            "io.github.borked3ds.android.activities.EmulationActivity", Rom.DATA),
        Emulator("citrammj", "Citra MMJ", listOf("org.citra.emu"), setOf(Systems.N3DS),
            "org.citra.emu.ui.EmulationActivity", Rom.PATH_EXTRA, "GamePath"),
        Emulator("pizzaboygba", "Pizza Boy GBA", listOf("it.dbtecno.pizzaboygbapro", "it.dbtecno.pizzaboygba"),
            setOf(Systems.GBA), "MainActivity", Rom.URI_STRING_EXTRA, "rom_uri",
            action = Intent.ACTION_MAIN),
        Emulator("pizzaboygb", "Pizza Boy GB", listOf("it.dbtecno.pizzaboypro", "it.dbtecno.pizzaboy"),
            setOf(Systems.GB, Systems.GBC), "MainActivity", Rom.URI_STRING_EXTRA, "rom_uri",
            action = Intent.ACTION_MAIN),
        // D-Slot's later systems, as ES-DE's Android rules start them
        // (es_find_rules.xml and each system's launch command).
        Emulator("duckstation", "DuckStation", listOf("com.github.stenzek.duckstation"), setOf(Systems.PSX),
            "com.github.stenzek.duckstation.EmulationActivity", Rom.URI_STRING_EXTRA, "bootPath",
            action = Intent.ACTION_MAIN, bools = mapOf("resumeState" to false), clearTop = true),
        Emulator("m64plusfz", "M64Plus FZ", listOf("org.mupen64plusae.v3.fzurita.pro", "org.mupen64plusae.v3.fzurita",
            "org.mupen64plusae.v3.fzurita.amazon"), setOf(Systems.N64),
            "paulscode.android.mupen64plusae.SplashActivity", Rom.DATA),
        Emulator("mupen64plusae", "Mupen64Plus AE", listOf("org.mupen64plusae.v3.alpha"), setOf(Systems.N64),
            "paulscode.android.mupen64plusae.SplashActivity", Rom.DATA),
        Emulator("ppsspp", "PPSSPP", listOf("org.ppsspp.ppssppgold", "org.ppsspp.ppsspp"), setOf(Systems.PSP),
            "org.ppsspp.ppsspp.PpssppActivity", Rom.DATA, category = Intent.CATEGORY_DEFAULT),
        Emulator("flycast", "Flycast", listOf("com.flycast.emulator"), setOf(Systems.DC),
            "com.reicast.emulator.MainActivity", Rom.DATA),
        Emulator("redream", "Redream", listOf("io.recompiled.redream"), setOf(Systems.DC),
            "io.recompiled.redream.MainActivity", Rom.DATA),
        Emulator("dolphin", "Dolphin", listOf("org.dolphinemu.dolphinemu"), setOf(Systems.GC, Systems.WII),
            "org.dolphinemu.dolphinemu.ui.main.TvMainActivity", Rom.URI_STRING_EXTRA, "AutoStartFile",
            action = Intent.ACTION_MAIN, category = "android.intent.category.LEANBACK_LAUNCHER"),
        // The Switch's emulators, all of Yuzu's line and started as ES-DE
        // starts them: the game as the intent's data, under the action
        // Yuzu took for it. Eden's and Yuzu's rules are ES-DE's; Citron's
        // and Sudachi's follow their own ids.
        Emulator("eden", "Eden", listOf("dev.eden.eden_emulator"), setOf(Systems.SWITCH),
            "org.yuzu.yuzu_emu.activities.EmulationActivity", Rom.DATA, action = SWITCH_ACTION),
        Emulator("citron", "Citron", listOf("org.citron.citron_emu"), setOf(Systems.SWITCH),
            "org.citron.citron_emu.activities.EmulationActivity", Rom.DATA, action = SWITCH_ACTION),
        Emulator("sudachi", "Sudachi", listOf("org.sudachi.sudachi_emu"), setOf(Systems.SWITCH),
            "org.sudachi.sudachi_emu.activities.EmulationActivity", Rom.DATA, action = SWITCH_ACTION),
        Emulator("yuzu", "Yuzu", listOf("org.yuzu.yuzu_emu", "org.yuzu.yuzu_emu.ea"), setOf(Systems.SWITCH),
            "org.yuzu.yuzu_emu.activities.EmulationActivity", Rom.DATA, action = SWITCH_ACTION),
        // Peanuts Native (and Banana Native, its base): Switch games it
        // built, kept as .nup files, started through its Launch alias as its
        // FRONTENDS.md says: the document as ACTION_VIEW's data, its path as
        // the "game" extra. Only .nup carts go there (RetroArchLaunch).
        Emulator(PEANUTS, "Peanuts Native", listOf("dev.nxnative.android.peanuts", "dev.bananative.android"),
            setOf(Systems.SWITCH), "Launch", Rom.DATA, pathAlso = "game"),
        Emulator("dolphinmmjr", "Dolphin MMJR", listOf("org.dolphinemu.mmjr", "org.mm.jr"), setOf(Systems.GC, Systems.WII),
            "org.dolphinemu.dolphinemu.ui.main.MainActivity", Rom.URI_STRING_EXTRA, "AutoStartFile"),
        // The PlayStation 2's. AetherSX2 and NetherSX2 (the same app,
        // patched) as ES-DE and Argosy start them, the way DuckStation is.
        // ARMSX2's first screen takes the disc as the intent's data (its
        // own manifest); its nightly is an app of its own.
        Emulator("aethersx2", "AetherSX2 / NetherSX2", listOf("xyz.aethersx2.android"), setOf(Systems.PS2),
            "xyz.aethersx2.android.EmulationActivity", Rom.URI_STRING_EXTRA, "bootPath",
            action = Intent.ACTION_MAIN),
        Emulator("armsx2", "ARMSX2", listOf("com.armsx2", "com.armsx2.nightly"), setOf(Systems.PS2),
            "com.armsx2.BootSplashActivity", Rom.DATA),
        // ARMSX2's older build under its first id, as Argosy names it: not
        // checked against the app itself.
        Emulator("armsx2old", "ARMSX2 (older)", listOf("come.nanodata.armsx2"), setOf(Systems.PS2),
            "kr.co.iefriends.pcsx2.activities.MainActivity", Rom.DATA),
    )

    fun byId(id: String?): Emulator? = ALL.firstOrNull { it.id == id }

    fun forPlatform(platform: String): List<Emulator> = ALL.filter { platform in it.platforms }

    /** The emulator's build installed here, or null. */
    fun installedPackage(context: Context, emulator: Emulator): String? =
        emulator.packages.firstOrNull { name ->
            try {
                context.packageManager.getPackageInfo(name, 0); true
            } catch (_: PackageManager.NameNotFoundException) { false }
        }

    /** True when the app `packageName` has this emulator's game screen: a
     *  fork under another id, which starts the way the emulator does. */
    fun hasActivity(context: Context, emulator: Emulator, packageName: String): Boolean = try {
        context.packageManager.getActivityInfo(
            ComponentName(packageName, activityFor(emulator, packageName)), 0)
        // A relative name ("MainActivity") is in every app: no proof.
        '.' in emulator.activity
    } catch (_: Exception) { false }

    /** A relative activity ("MainActivity") lives in the build's own package. */
    fun activityFor(emulator: Emulator, packageName: String): String =
        if ('.' in emulator.activity) emulator.activity else "$packageName.${emulator.activity}"

    /** Null when [Rom.PATH_EXTRA] needs a path the ROM folder doesn't have. */
    fun intent(emulator: Emulator, packageName: String, rom: Uri, path: String?): Intent? {
        if (emulator.rom == Rom.PATH_EXTRA && path == null) return null
        // An action named after the emulator's own id (melonDS's
        // LAUNCH_ROM) is named after the fork's id in a fork.
        val action = emulator.packages.firstOrNull { emulator.action.startsWith("$it.") }
            ?.takeIf { packageName !in emulator.packages }
            ?.let { packageName + emulator.action.removePrefix(it) } ?: emulator.action
        return Intent(action).apply {
            component = ComponentName(packageName, activityFor(emulator, packageName))
            when (emulator.rom) {
                Rom.DATA -> setDataAndType(rom, "application/octet-stream")
                Rom.URI_EXTRA -> putExtra(emulator.key, rom)
                Rom.URI_STRING_EXTRA -> putExtra(emulator.key, rom.toString())
                Rom.PATH_EXTRA -> putExtra(emulator.key, path)
            }
            if (emulator.pathAlso != null && path != null) putExtra(emulator.pathAlso, path)
            emulator.category?.let { addCategory(it) }
            for ((key, value) in emulator.bools) putExtra(key, value)
            if (rom.scheme == "content") {
                clipData = ClipData.newRawUri("rom", rom)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            if (emulator.clearTop) addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
    }
}
