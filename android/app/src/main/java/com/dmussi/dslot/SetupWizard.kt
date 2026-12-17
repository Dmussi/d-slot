package com.dmussi.dslot

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The setup wizard (D-Slot): shown the first time D-Slot runs, and from
 * Settings > Setup Wizard. One checklist page (Diego 2026-12-17, after
 * JUMP's and FITA's): a card a step, each turning green with a tick once
 * done, the next one's button lit and focused. Steps: the ROM folder; the
 * games found, by system; the emulators (missing ones to get, defaults to
 * choose); an optional save backup folder; artwork; the second screen.
 * Meanwhile the second screen shows D-Slot's name and the library found.
 * It drives the existing flows: the ROM and Save Folder pickers
 * (MainActivity's own result handling), Get Apps, Library > Emulators'
 * choices (RetroArchLaunch.setChoice) and Settings > Artwork. Its
 * decisions are SetupWizardPlan's.
 *
 * [open]'s close runs exactly once, when the wizard ends (OPEN MY SHELF,
 * SKIP FOR NOW or B).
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
    private var page: Page? = null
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
        val counts: Map<String, Int> = emptyMap(),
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
        prefs.edit().putString(KEY_STEP, "PAGE").apply()
        try {
            page = Page().also { it.show() }
            refresh()
        } catch (error: Exception) {
            // A page that can't open ends the wizard rather than leaving
            // the shelf waiting for it.
            DSlotLog.e(TAG, "Cannot show the setup wizard", error)
            finish(false)
        }
    }

    /** A picker the wizard opened answered (MainActivity.onActivityResult,
     *  after its own handling): the step again, showing the folder. */
    fun pickerReturned() {
        if (onClose != null) refresh()
    }

    private fun finish(finished: Boolean) {
        val close = onClose ?: return
        onClose = null
        shown++
        val old = page
        page = null
        old?.dismiss()
        SecondScreen.setupLine = null
        prefs.edit().putString(KEY_STATE, SetupWizardPlan.stateAfter(prefs.getString(KEY_STATE, null), finished))
            .remove(KEY_STEP).apply()
        if (!finished) DSlotToast.makeText(activity, "Run setup any time from Settings > Setup Wizard.",
            Toast.LENGTH_LONG).show()
        close()
    }

    private fun alive(): Boolean = onClose != null && !activity.isDestroyed && !activity.isFinishing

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
        val counts = if (!folder) emptyMap() else activity.wizardLibraryCounts().orEmpty()
        return Found(folder, scanning, platforms, retroArch, options, defaults, missing, counts)
    }

    private fun systemName(platform: String): String =
        RetroArchLaunch.SYSTEM_NAMES.firstOrNull { it.first == platform }?.second ?: platform

    /** The page again: the library and emulators looked at, then every
     *  card drawn as it now stands. While games are still being read, again
     *  each second. */
    private fun refresh() {
        if (!alive()) return
        detect { found ->
            page?.fill(found)
            if (found.scanning) main.postDelayed({ if (alive()) refresh() }, SCAN_POLL_MS)
        }
    }

    /** The checklist: a full-screen window over the shelf in the theme's colours. */
    private inner class Page : Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen) {
        private val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(26), dp(18), dp(26), dp(26))
        }
        private val font = DSlotUi.font(activity)
        private val bold = Typeface.create(font, Typeface.BOLD)
        private val lightGround = DSlotUi.menuInk != DSlotUi.ink
        private val green = Color.rgb(94, 200, 112)
        private val amber = if (lightGround) Color.rgb(196, 146, 52) else Color.rgb(232, 176, 74)
        private var lit: View? = null
        private fun dp(v: Int) = DSlotUi.dp(activity, v)

        init {
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(DSlotUi.menuBackground))
            setContentView(ScrollView(activity).apply {
                isFillViewport = true
                addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT))
            })
            column.addView(text("D-SLOT", 30f, DSlotUi.menuInk, bold).apply { letterSpacing = .2f })
            column.addView(text("Getting ready…", 15f, DSlotUi.menuMuted, null))
        }

        /** B: setup put off, as SKIP FOR NOW. */
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_UP &&
                (event.keyCode == KeyEvent.KEYCODE_BUTTON_B || event.keyCode == KeyEvent.KEYCODE_BACK)) {
                finish(false); return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_BUTTON_B || event.keyCode == KeyEvent.KEYCODE_BACK) return true
            return super.dispatchKeyEvent(event)
        }

        fun fill(f: Found) {
            val focused = currentFocus?.tag
            column.removeAllViews()
            lit = null
            column.addView(text("D-SLOT", 30f, DSlotUi.menuInk, bold).apply { letterSpacing = .2f })
            column.addView(text("Set up your shelf. Each step ticks green when it's done.", 15f,
                DSlotUi.menuMuted, null).apply { setPadding(0, dp(2), 0, dp(8)) })

            // 1. The ROM folder.
            val folder = if (f.folder) activity.romFolderPath() ?: "Storage root" else null
            step(f.folder, folder ?: "Your ROM folder",
                if (f.folder) null else "The folder with your system folders: gba, snes, psx…") {
                button(if (f.folder) "CHOOSE ANOTHER FOLDER" else "CHOOSE ROM FOLDER", !f.folder, "roms") {
                    if (!activity.wizardPickRomFolder()) toast("Couldn't open Android's folder picker.")
                }
            }

            // 2. The games found.
            val games = f.counts.values.sum()
            if (f.folder) step(games > 0 && !f.scanning, when {
                f.scanning && games == 0 -> "Reading your games…"
                f.scanning -> "Reading your games…  $games so far"
                games > 0 -> "Found $games games"
                else -> "No games found"
            }, if (!f.scanning && games == 0) "D-Slot looks for system folders (gba, snes, psx…) inside the folder you chose." else null) {
                if (games > 0) addView(text(f.counts.entries.joinToString("    ") { (p, n) -> "$p $n" },
                    14f, DSlotUi.menuInk, bold).apply { setPadding(dp(40), dp(8), 0, 0); setLineSpacing(dp(4).toFloat(), 1f) })
            }

            // 3. Emulators.
            if (f.folder && !f.scanning && f.platforms.isNotEmpty()) {
                val ready = f.platforms.size - f.missing.size
                step(f.missing.isEmpty(), if (f.missing.isEmpty())
                    "Emulators ready for " + (if (f.platforms.size == 1) "your system" else "all ${f.platforms.size} systems")
                    else "Emulators: $ready of ${f.platforms.size} systems ready",
                    if (f.missing.isEmpty()) null else "Still missing: " + f.missing.joinToString(", ") { systemName(it) }) {
                    if (f.missing.isNotEmpty()) {
                        val suggestions = linkedMapOf<String, List<String>>()
                        if (!f.retroArch && f.missing.any { it !in Systems.NO_RETROARCH })
                            suggestions["RetroArch"] = RetroArchLaunch.PACKAGES
                        for (platform in f.missing) Standalones.forPlatform(platform).firstOrNull()?.let {
                            suggestions[it.name] = it.packages
                        }
                        for ((name, ids) in suggestions) button("GET $name", true, "get:$name") {
                            AppStore.openFor(activity, name, ids) { if (alive()) refresh() }
                        }
                    }
                    if (f.retroArch) addView(text("RetroArch needs a core for each system you use.", 13f,
                        DSlotUi.menuMuted, null).apply { setPadding(dp(40), dp(6), 0, 0) })
                    button("CHOOSE DEFAULTS", false, "defaults") { chooseDefaults(f) }
                    button("BROWSE ALL APPS", false, "apps") { openGetApps() }
                }
            }

            // 4. Save backup, optional.
            val saves = activity.saveFolderPath()
            step(saves != null, if (saves != null) "Save backup: $saves" else "Save backup (optional)",
                if (saves != null) null else "A copy of RetroArch's saves, for RomM or Syncthing to carry to your other devices.") {
                button(if (saves != null) "CHOOSE ANOTHER FOLDER" else "CHOOSE SAVE FOLDER", false, "saves") {
                    if (!activity.wizardPickSaveFolder()) toast("Couldn't open Android's folder picker.")
                }
            }

            // 5. Artwork: free sources already on; the rest optional.
            step(true, "Artwork: Libretro, GameTDB and GameDB", artworkState()) {
                button("CUSTOMIZE ARTWORK", false, "artwork") { openArtwork() }
            }

            // 6. The second screen, on a two-screen handheld.
            if (SecondScreen.available(activity)) {
                val on = SecondScreen.enabled(activity)
                step(on, "Second screen: " + if (on) "on" else "off",
                    "Box art, details and the game's guide on the other screen.") {
                    button(if (on) "TURN OFF" else "TURN ON", false, "second") {
                        SecondScreen.setEnabled(activity, !on)
                        activity.restartSecondScreen()
                        refresh()
                    }
                }
            }

            val ready = f.folder && games > 0
            column.addView(View(activity), LinearLayout.LayoutParams(1, dp(6)))
            button("OPEN MY SHELF", ready && lit == null, "done", column) { finish(true) }
            button("SKIP FOR NOW", false, "skip", column) { finish(false) }
            column.addView(text(SetupWizardPlan.HINTS, 13f, DSlotUi.menuMuted, null).apply { setPadding(0, dp(12), 0, 0) })

            // The second screen: D-Slot and the library so far.
            SecondScreen.setupLine = when {
                !f.folder -> "Setting up"
                games > 0 -> "$games games · ${f.counts.size} systems"
                f.scanning -> "Reading your games…"
                else -> "Setting up"
            }

            column.post {
                val again = focused?.let { column.findViewWithTag<View>(it) }
                (again ?: lit ?: column.findViewWithTag("done"))?.requestFocus()
            }
        }

        private fun toast(message: String) = DSlotToast.makeText(activity, message, Toast.LENGTH_LONG).show()

        private fun step(done: Boolean, title: String, detail: String?, body: LinearLayout.() -> Unit) {
            val tick = text(if (done) "✓" else "", 16f, Color.WHITE, bold).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (done) setColor(green) else { setColor(Color.TRANSPARENT); setStroke(dp(2), DSlotUi.menuMuted) }
                }
            }
            val head = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(tick, LinearLayout.LayoutParams(dp(28), dp(28)))
                addView(text(title, 17f, if (done && title.startsWith("Found")) green else DSlotUi.menuInk, bold),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(12) })
            }
            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
                background = GradientDrawable().apply { setColor(DSlotUi.menuSurface); setCornerRadius(dp(16).toFloat()) }
                addView(head)
                if (detail != null) addView(text(detail, 14f, DSlotUi.menuMuted, null).apply { setPadding(dp(40), dp(4), 0, 0) })
                body()
            }
            column.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        }

        private fun LinearLayout.button(label: String, light: Boolean, tag: String, action: () -> Unit) =
            button(label, light, tag, this, action)

        /** A wide button; the first lit one is the step to do next and takes the focus. */
        private fun button(label: String, light: Boolean, tag: String, into: LinearLayout, action: () -> Unit) {
            val view = text(label, 15f, if (light) Color.rgb(29, 22, 6) else DSlotUi.menuInk, bold).apply {
                this.tag = tag
                isFocusable = true
                isClickable = true
                setPadding(dp(16), dp(12), dp(16), dp(12))
                fun paint(focused: Boolean) {
                    background = GradientDrawable().apply {
                        setColor(if (light) amber else DSlotUi.selected)
                        setCornerRadius(dp(12).toFloat())
                        if (focused) setStroke(dp(3), DSlotUi.menuInk)
                    }
                }
                paint(false)
                setOnFocusChangeListener { _, has -> paint(has) }
                setOnClickListener { action() }
            }
            if (light && lit == null) lit = view
            into.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        }

        private fun text(s: String, size: Float, colour: Int, face: Typeface?) = TextView(activity).apply {
            text = s; textSize = size; setTextColor(colour); typeface = face ?: font
        }
    }

    /** CHOOSE DEFAULTS: each system's emulator, as Library > Emulators. */
    private fun chooseDefaults(f: Found) {
        val picks = LinkedHashMap<String, Int>()
        val window = DSlotModalDialog(activity, "SETUP", "Choose defaults", onDismiss = { if (alive()) refresh() })
        for (platform in f.platforms) {
            val options = f.options[platform].orEmpty()
            val first = f.defaults[platform] ?: -1
            if (options.isEmpty() || first < 0) continue
            picks[platform] = first
            window.addChoice(systemName(platform).uppercase(Locale.ROOT), options.map { it.second }, first) { picks[platform] = it }
        }
        if (picks.isEmpty()) window.addText("No emulators installed yet. Get one first.")
        else window.addText("Use left and right to change an app. START on a game overrides its default.")
        window.addButton("SAVE DEFAULTS") {
            for ((platform, index) in picks) {
                f.options[platform]?.getOrNull(index)?.let { RetroArchLaunch.setChoice(activity, platform, it.first) }
            }
            window.dismiss()
        }
        window.addButton("BACK") { window.dismiss() }
        window.setLegend("LEFT RIGHT" to "CHANGE", "A" to "SELECT", "B" to "BACK")
        window.show()
        window.focusFirst()
    }

    private fun artworkState(): String = buildString {
        append("No account needed. ScreenScraper: ").append(ScreenScraperAccount.user(activity).ifBlank { "not signed in" })
        append("\nES-DE folder: ")
        append(if (EsdeMedia.tree(activity) == null) "not chosen"
            else runCatching { EsdeMedia.folderName(activity) }.getOrDefault("").ifBlank { "Storage root" })
    }

    /** Get Apps over the wizard; the page again when its last window closes. */
    private fun openGetApps() {
        try {
            AppStore.openWindow(activity) { if (alive()) refresh() }
        } catch (error: Exception) {
            DSlotLog.e(TAG, "Cannot open Get Apps", error)
            DSlotToast.makeText(activity, "Couldn't open Get Apps.", Toast.LENGTH_LONG).show()
        }
    }

    /** Settings > Artwork over the wizard, as from Settings (the second
     *  screen starts again with its choice). */
    private fun openArtwork() {
        try {
            ArtworkSettings.openWindow(activity) {
                activity.restartSecondScreen()
                if (alive()) refresh()
            }
        } catch (error: Exception) {
            DSlotLog.e(TAG, "Cannot open Artwork", error)
            DSlotToast.makeText(activity, "Couldn't open Artwork.", Toast.LENGTH_LONG).show()
        }
    }
}
