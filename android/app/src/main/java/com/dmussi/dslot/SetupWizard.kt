package com.dmussi.dslot

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import android.widget.Toast
import com.dmussi.dslot.SetupWizardPlan.Step
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The setup wizard (D-Slot): shown the first time D-Slot runs, and from
 * Settings > Setup Wizard. One window a step, each over the shelf like
 * D-Slot's other windows, driving the existing flows: the ROM folder and
 * Save Folder pickers (MainActivity's own result handling), Get Apps,
 * Library > Emulators' choices (RetroArchLaunch.setChoice) and Settings >
 * Artwork. Its decisions are SetupWizardPlan's.
 *
 * [open]'s close runs exactly once, when the wizard finishes (FINISH, or
 * SKIP FOR NOW / B on its first page); every other window it opens comes
 * back to it. The step is kept, so a first run Android closed behind a
 * picker comes back where it was.
 */
internal class SetupWizard(private val activity: MainActivity) {
    companion object {
        private const val TAG = "SetupWizard"
        private const val PREFS = "dslot_setup_wizard"
        private const val KEY_STATE = "state"
        private const val KEY_STEP = "step"
        private const val SCAN_POLL_MS = 1000L
    }

    private val prefs get() = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    /** The open wizard's close, null while closed. */
    private var onClose: (() -> Unit)? = null
    private var dialog: DSlotModalDialog? = null
    private var step = Step.WELCOME
    /** Each window and each look at the library counts up: an answer for an
     *  older one is dropped. */
    private var shown = 0

    /** Library and emulators, as one step sees them (read off the UI thread). */
    private class Found(
        val folder: Boolean,
        val scanning: Boolean,
        val platforms: List<String>,
        val retroArch: Boolean,
        /** Each system's installed options, (id, name). */
        val options: Map<String, List<Pair<String, String>>>,
        val defaults: Map<String, Int>,
        val missing: List<String>,
    )

    fun startDecision(): SetupWizardPlan.Start = SetupWizardPlan.onStart(
        prefs.getString(KEY_STATE, null), prefs.getString(KEY_STEP, null), activity.hasRomFolder())

    /** An install set up before the wizard: never shown by itself. */
    fun markDone() {
        prefs.edit().putString(KEY_STATE, SetupWizardPlan.DONE).remove(KEY_STEP).apply()
    }

    /** `resume`: a first run, at the step it was at. [close] once, when it ends. */
    fun open(resume: Boolean, close: () -> Unit) {
        if (onClose != null) { close(); return }
        onClose = close
        goTo(if (resume) SetupWizardPlan.resumeStep(prefs.getString(KEY_STEP, null)) else Step.WELCOME)
    }

    /** A picker the wizard opened answered (MainActivity.onActivityResult,
     *  after its own handling): the step again, showing the folder. */
    fun pickerReturned() {
        if (onClose != null) goTo(step)
    }

    private fun finish(finished: Boolean) {
        val close = onClose ?: return
        onClose = null
        shown++
        val old = dialog
        dialog = null
        old?.dismiss()
        prefs.edit().putString(KEY_STATE, SetupWizardPlan.stateAfter(prefs.getString(KEY_STATE, null), finished))
            .remove(KEY_STEP).apply()
        if (!finished) DSlotToast.makeText(activity, "Run setup any time from Settings > Setup Wizard.",
            Toast.LENGTH_LONG).show()
        close()
    }

    private fun alive(): Boolean = onClose != null && !activity.isDestroyed && !activity.isFinishing

    /** A step, with the library looked at first where it needs it (the
     *  window before waits, its keys off, for that short look). */
    private fun goTo(next: Step) {
        if (!alive()) return
        if (!SetupWizardPlan.needsLibrary(next)) { show(next, null); return }
        dialog?.setBusy(true)
        detect { found -> show(next, found) }
    }

    private fun detect(then: (Found) -> Unit) {
        val token = ++shown
        val scanning = activity.wizardScanRunning()
        val folder = activity.hasRomFolder()
        worker.execute {
            val found = try {
                look(folder, scanning)
            } catch (error: Exception) {
                DSlotLog.w(TAG, "Couldn't look at the library and emulators", error)
                Found(folder, scanning, emptyList(), false, emptyMap(), emptyMap(), emptyList())
            }
            main.post { if (token == shown && alive()) then(found) }
        }
    }

    /** Off the UI thread: the library's systems and what can play them. */
    private fun look(folder: Boolean, scanning: Boolean): Found {
        val platforms = if (!folder) emptyList() else SetupWizardPlan.ordered(
            activity.wizardLibraryPlatforms().orEmpty(), RetroArchLaunch.SYSTEM_NAMES.map { it.first })
        val retroArch = RetroArchLaunch.installed(activity).isNotEmpty()
        val options = platforms.associateWith { platform ->
            RetroArchLaunch.options(activity, platform).filter { retroArch || !RetroArchLaunch.isRetroArch(it.first) }
        }
        val defaults = platforms.associateWith { platform ->
            val list = options[platform].orEmpty()
            val stored = if (RetroArchLaunch.hasChoice(activity, platform))
                RetroArchLaunch.optionIndex(list, platform, RetroArchLaunch.choice(activity, platform)) else -1
            val retroArchIndex = if (retroArch)
                RetroArchLaunch.optionIndex(list, platform, RetroArchLaunch.RETROARCH) else -1
            SetupWizardPlan.defaultIndex(list.size, stored, retroArchIndex)
        }
        val standalones = platforms.associateWith { platform ->
            options[platform].orEmpty().count { !RetroArchLaunch.isRetroArch(it.first) }
        }
        val missing = SetupWizardPlan.missingEmulators(platforms, retroArch,
            (RetroArchLaunch.RETROARCH_CORES.keys + Systems.PLATFORMS) - Systems.NO_RETROARCH, standalones)
        return Found(folder, scanning, platforms, retroArch, options, defaults, missing)
    }

    private fun systemName(platform: String): String =
        RetroArchLaunch.SYSTEM_NAMES.firstOrNull { it.first == platform }?.second ?: platform

    /** The window of a step, in place of the one before. */
    private fun show(next: Step, found: Found?) {
        if (!alive()) return
        val token = ++shown
        step = next
        prefs.edit().putString(KEY_STEP, next.name).apply()
        val old = dialog
        dialog = null
        old?.dismiss()
        try {
            build(next, found, token)
        } catch (error: Exception) {
            // A window that can't open ends the wizard rather than leaving
            // the shelf waiting for it.
            DSlotLog.e(TAG, "Cannot show setup step $next", error)
            finish(false)
        }
    }

    private fun build(next: Step, found: Found?, token: Int) {
        val heading = when (next) {
            Step.WELCOME -> "Welcome to D-Slot"
            Step.ROMS -> "Find your games"
            Step.GET_EMULATORS -> "Check your emulators"
            Step.CHOOSE_EMULATORS -> "Choose defaults"
            Step.SAVES -> "Optional save backup"
            Step.ARTWORK -> "Artwork & game details"
            Step.DONE -> "Setup summary"
        }
        val message = SetupWizardPlan.progress(next)?.let { "$it  ·  $heading" } ?: heading
        var window: DSlotModalDialog? = null
        val created = DSlotModalDialog(activity, "SETUP", message, onDismiss = {
            // B (or Android) closed the window itself, not a step change:
            // the step before, and on the first page, setup put off.
            if (window != null && dialog === window) {
                dialog = null
                if (next == Step.WELCOME) finish(false) else goTo(SetupWizardPlan.back(next))
            }
        })
        window = created
        dialog = created
        var focus: TextView? = null
        when (next) {
            Step.WELCOME -> {
                created.addSection("GET READY TO PLAY")
                created.addText("Choose your games folder. D-Slot will check for emulator apps and help you install missing ones.")
                created.addSection("MAKE IT YOURS")
                created.addText("Add save backups and artwork now or later. No account required.")
                created.addText("Moving devices? Skip setup and restore from Library > D-Slot Folder.")
                created.addButton("FIND MY GAMES") { goTo(SetupWizardPlan.next(next)) }
                created.addButton("SKIP FOR NOW") { finish(false) }
            }
            Step.ROMS -> {
                created.addSection("SELECT THE PARENT FOLDER")
                created.addText("Choose the folder containing your system folders, such as gba, snes, psx or n64.\n\nRoms / gba / Golden Sun.gba\nRoms / snes / Super Metroid.sfc")
                val chosen = activity.hasRomFolder()
                created.addText("Chosen: " + if (chosen) (activity.romFolderPath() ?: "Storage root") else "nothing yet")
                if (chosen && activity.wizardScanRunning()) {
                    created.addText("D-Slot is reading your games. The shelf fills in behind this window.")
                }
                val pick = created.addRow(if (chosen) "CHOOSE ANOTHER FOLDER" else "CHOOSE ROM FOLDER") {
                    if (!activity.wizardPickRomFolder()) created.setError("Couldn't open Android's folder picker.")
                }
                focus = if (chosen) null else pick
                addSteps(created, next)
            }
            Step.GET_EMULATORS -> {
                val f = found
                if (f != null && !f.scanning && f.platforms.isNotEmpty())
                    created.addSection("${f.platforms.size - f.missing.size} OF ${f.platforms.size} SYSTEMS COVERED")
                when {
                    f == null || !f.folder -> created.addText("No ROM folder yet, so D-Slot can't tell which " +
                        "systems you need. You can still get emulator apps now.")
                    f.scanning -> created.addText("Still reading your games...")
                    f.platforms.isEmpty() -> created.addText("No games found in your ROM folder yet. " +
                        "Check its folders are named like gba, snes or psx.")
                    f.missing.isEmpty() -> created.addText("Every system in your library has an emulator: " +
                        f.platforms.joinToString(", ") { systemName(it) } + ".")
                    else -> created.addText("These systems have games but no emulator installed yet: " +
                        f.missing.joinToString(", ") { systemName(it) } + ".")
                }
                val needsApps = f != null && !f.scanning && f.missing.isNotEmpty()
                if (f?.retroArch == true) created.addText("RetroArch needs a core for each system you use.")
                if (needsApps && f != null) {
                    created.addSection("SUGGESTED DOWNLOADS")
                    created.addText("Choose an app to see its download. Android confirms each install.")
                    val suggestions = linkedMapOf<String, List<String>>()
                    if (!f.retroArch && f.missing.any { it !in Systems.NO_RETROARCH })
                        suggestions["RetroArch"] = RetroArchLaunch.PACKAGES
                    for (platform in f.missing) Standalones.forPlatform(platform).firstOrNull()?.let {
                        suggestions[it.name] = it.packages
                    }
                    for ((name, ids) in suggestions) {
                        val row = created.addRow("GET $name") {
                            created.setBusy(true)
                            AppStore.openFor(activity, name, ids) { if (alive() && step == next) goTo(next) }
                        }
                        if (focus == null) focus = row
                    }
                }
                val getApps = created.addRow("BROWSE ALL APPS") { openGetApps(created) }
                if (needsApps && focus == null) focus = getApps
                addSteps(created, next)
                if (f?.scanning == true) pollScan(token, next)
            }
            Step.CHOOSE_EMULATORS -> {
                val f = found
                val picks = LinkedHashMap<String, Int>()
                when {
                    f == null || !f.folder -> created.addText("No ROM folder yet. Choose emulators later in " +
                        "Library > Emulators.")
                    f.scanning -> created.addText("Still reading your games...")
                    f.platforms.isEmpty() -> created.addText("No games found yet. Choose emulators later in " +
                        "Library > Emulators.")
                    else -> {
                        for (platform in f.platforms) {
                            val options = f.options[platform].orEmpty()
                            val first = f.defaults[platform] ?: -1
                            if (options.isEmpty() || first < 0) continue
                            picks[platform] = first
                            created.addChoice(systemName(platform).uppercase(Locale.ROOT),
                                options.map { it.second }, first) { picks[platform] = it }
                        }
                        if (f.missing.isNotEmpty()) created.addText("No emulator installed yet for " +
                            f.missing.joinToString(", ") { systemName(it) } +
                            ". Get one in Library > Get Apps, then choose it in Library > Emulators.")
                        if (picks.isNotEmpty()) created.addText("Use left and right to change an app. Save Defaults applies these choices. START on a game overrides its default.")
                    }
                }
                addSteps(created, next) {
                    val options = f?.options.orEmpty()
                    for ((platform, index) in picks) {
                        options[platform]?.getOrNull(index)?.let { RetroArchLaunch.setChoice(activity, platform, it.first) }
                    }
                }
                if (f?.scanning == true) pollScan(token, next)
            }
            Step.SAVES -> {
                created.addText("D-Slot keeps a copy of RetroArch's saves there, so RomM can sync them " +
                    "or Syncthing can carry them to your other devices. Not sure? Skip it.")
                val path = activity.saveFolderPath()
                created.addText("Chosen: " + (path ?: "nothing yet"))
                focus = created.addRow(if (path != null) "CHOOSE ANOTHER FOLDER" else "CHOOSE SAVE FOLDER") {
                    if (!activity.wizardPickSaveFolder()) created.setError("Couldn't open Android's folder picker.")
                }
                if (path != null) focus = null
                addSteps(created, next)
            }
            Step.ARTWORK -> {
                created.addSection("NO ACCOUNT REQUIRED")
                created.addText("Libretro, GameTDB and GameDB fill missing images and details where available. ScreenScraper and ES-DE are optional.")
                ArtworkOptions.controls(activity, created, simple = true)
                created.addSection("YOUR SOURCES")
                created.addText(artworkState())
                created.addRow("CUSTOMIZE ARTWORK") { openArtwork(created) }
                addSteps(created, next)
            }
            Step.DONE -> {
                val f = found
                val esde = if (EsdeMedia.tree(activity) == null) null
                    else runCatching { EsdeMedia.folderName(activity) }.getOrDefault("").ifBlank { "Storage root" }
                val facts = SetupWizardPlan.Facts(
                    romFolder = if (activity.hasRomFolder()) activity.romFolderPath() ?: "Storage root" else null,
                    systems = f?.platforms.orEmpty().map { systemName(it) },
                    missing = f?.missing.orEmpty().map { systemName(it) },
                    saveFolder = activity.saveFolderPath(),
                    screenScraper = ScreenScraperAccount.user(activity).ifBlank { null },
                    esdeFolder = esde,
                    secondScreen = if (SecondScreen.available(activity)) SecondScreen.enabled(activity) else null,
                    scanning = f?.scanning == true,
                    automatic = ArtworkOptions.enabled(activity, "auto"))
                created.addText(SetupWizardPlan.summary(facts).joinToString("\n"))
                created.addText(SetupWizardPlan.HINTS)
                SetupWizardPlan.recovery(facts)?.let { target ->
                    val label = if (target == Step.ROMS) "CHOOSE ROM FOLDER" else "GET EMULATORS"
                    focus = created.addButton(label) { goTo(target) }
                }
                created.addButton("OPEN MY SHELF") { finish(true) }
                created.addButton("BACK") { goTo(SetupWizardPlan.back(next)) }
                if (facts.scanning) pollScan(token, next)
            }
        }
        if (next == Step.CHOOSE_EMULATORS || next == Step.ARTWORK)
            created.setLegend("LEFT RIGHT" to "CHANGE", "A" to "SELECT", "B" to "BACK")
        else created.setShoulders("UP", "DOWN", { created.scrollPage(-1) }, { created.scrollPage(1) })
        created.show()
        created.focusFirst()
        // A step already done starts on NEXT; one to do, on its own row.
        val start = focus ?: nextButton
        nextButton = null
        start?.let { view -> view.post { if (dialog === created) view.requestFocus() } }
    }

    /** The step's NEXT, focused first once the step is done. */
    private var nextButton: TextView? = null

    /** NEXT, SKIP and BACK. `keep` runs on NEXT only (the step's choices). */
    private fun addSteps(window: DSlotModalDialog, current: Step, keep: () -> Unit = {}) {
        val label = when (current) {
            Step.CHOOSE_EMULATORS -> "SAVE DEFAULTS"
            Step.ARTWORK -> "REVIEW SETUP"
            else -> "CONTINUE"
        }
        nextButton = window.addButton(label) {
            keep()
            goTo(SetupWizardPlan.next(current))
        }
        if (current == Step.CHOOSE_EMULATORS)
            window.addButton("KEEP EXISTING DEFAULTS") { goTo(SetupWizardPlan.next(current)) }
        window.addButton("BACK") { goTo(SetupWizardPlan.back(current)) }
    }

    /** The games still being read: the step again once they're in. */
    private fun pollScan(token: Int, at: Step) {
        main.postDelayed(object : Runnable {
            override fun run() {
                if (token != shown || step != at || !alive()) return
                if (activity.wizardScanRunning()) main.postDelayed(this, SCAN_POLL_MS) else goTo(at)
            }
        }, SCAN_POLL_MS)
    }

    private fun artworkState(): String = buildString {
        append("ScreenScraper: ").append(ScreenScraperAccount.user(activity).ifBlank { "not signed in" })
        append("\nES-DE folder: ")
        append(if (EsdeMedia.tree(activity) == null) "not chosen"
            else runCatching { EsdeMedia.folderName(activity) }.getOrDefault("").ifBlank { "Storage root" })
        if (SecondScreen.available(activity)) {
            append("\nSecond screen: ").append(if (SecondScreen.enabled(activity)) "on" else "off")
        }
    }

    /** Get Apps over the wizard; this step again when its last window closes. */
    private fun openGetApps(window: DSlotModalDialog) {
        val at = step
        try {
            AppStore.openWindow(activity) { if (alive() && step == at) goTo(at) }
        } catch (error: Exception) {
            DSlotLog.e(TAG, "Cannot open Get Apps", error)
            window.setError("Couldn't open Get Apps.")
        }
    }

    /** Settings > Artwork over the wizard, as from Settings (the second
     *  screen starts again with its choice). */
    private fun openArtwork(window: DSlotModalDialog) {
        val at = step
        try {
            ArtworkSettings.openWindow(activity) {
                activity.restartSecondScreen()
                if (alive() && step == at) goTo(at)
            }
        } catch (error: Exception) {
            DSlotLog.e(TAG, "Cannot open Artwork", error)
            window.setError("Couldn't open Artwork.")
        }
    }
}
