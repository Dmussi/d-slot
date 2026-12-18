package com.dmussi.dslot

import android.app.Activity
import android.content.Context
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.os.SystemClock
import android.os.BatteryManager
import android.content.IntentFilter
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.ActivityNotFoundException
import android.graphics.Color
import android.graphics.Bitmap
import android.widget.ImageView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import android.net.Uri
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import org.json.JSONObject
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap
import android.provider.DocumentsContract
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.util.Log
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Android owns EGL, lifecycle and physical input; Rust owns Slot rendering. */
class MainActivity : Activity() {
    // dp/sp follow the screen height so Android screens keep the KONKR's look.
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        DSlotUi.panelDensityOverride(newBase)?.let(::applyOverrideConfiguration)
    }

    companion object {
        init { System.loadLibrary("dslot_android") }
        private const val TAG = "DSlot"
        /** The shelf's insert animation (dslot-android's INSERT_S, 0.73 s) and
         *  a frame or two: a game for another emulator leaves after it. */
        private const val EXTERNAL_INSERT_MS = 780L
        /** LAUNCH WITH over the shelf (runtime.rs LAUNCH_WITH_ACTION). */
        private const val LAUNCH_WITH_ACTION = 100
        /** The menu's Search (runtime.rs SEARCH_ACTION). */
        private const val SEARCH_ACTION = 120
        /** Settings > Setup Wizard (runtime.rs SETUP_WIZARD_ACTION). */
        private const val SETUP_WIZARD_ACTION = 140
        /** The first run's setup waits for the shelf's first frames. */
        private const val SETUP_WIZARD_DELAY_MS = 1200L
        private const val FOLDER_REQUEST = 4701
        private const val SAVE_REQUEST = 4703
        private const val STATE_REQUEST = 4704
        private const val THEME_REQUEST = 4705
        private const val WALLPAPER_REQUEST = 4706
        private val WALLPAPER_TARGET_NAME = Regex("[A-Za-z]{1,16}\\.png")
        private const val LABEL_REQUEST = 4707
        private const val STUDIO_PICTURE_REQUEST = 4712
        private const val PREFS = "dslot_library"
        internal const val PREFS_NAME = PREFS
        private const val ROM_ROOT = "rom_root_uri"
        /** RomM's games reach the shelf in groups this far apart. */
        private const val SILENT_PUBLISH_MS = 2_500L
        /** Labels handed to the shelf per UI pulse (it draws one a frame). */
        private const val AUTO_LABELS_PER_PULSE = 32
        private const val BIOS_ROOT = "bios_root_uri"
        private const val SAVE_ROOT = "saves_root_uri"
        private const val STATE_ROOT = "states_root_uri"
        private const val ROM_CACHE_NAME = "rom-library-cache-v1.json"
        private const val ROM_CACHE_SCHEMA = 1
        private const val ROM_CACHE_MAX_BYTES = RomLibrary.CACHE_MAX_BYTES
        private val BUTTONS = setOf(
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
            KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_BUTTON_MODE,
            // Stick clicks: Boktai's sun, like mGBA's R3 / L3.
            KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR
        )
        private val DPAD_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN
        )
    }

    external fun nativeSurfaceCreated(): Boolean
    external fun nativeSurfaceChanged(width: Int, height: Int)
    external fun nativeSetPanelSize(width: Int, height: Int)
    external fun nativeSetDevice(name: String, model: String)
    external fun nativeDrawFrame(vsyncFrameNs: Long)
    external fun nativeKey(code: Int, pressed: Boolean)
    external fun nativeTouch(action: Int, x: Float, y: Float, timeMs: Long)
    external fun nativeUpdateProgress(percent: Int)
    external fun nativeSetSlotFolder(place: Int)
    /** Library's slot. folder row while the first copy runs: 0-100, -1 done. */
    external fun nativeSetSlotFolderCopy(percent: Int)
    external fun nativeSetTaskPill(spec: String)
    external fun nativeSetHasTouchscreen(has: Boolean)
    /** Wi-Fi and Bluetooth's width on the status line, in canvas pixels. */
    external fun nativeSetStatusIconsWidth(width: Int)
    external fun nativeLaunchAsked(ms: Long)
    external fun nativeFrameWatchFlush()
    external fun nativeJournal(): String
    external fun nativeReloadAll()
    /** Collections.kt changed collections.json; [show] the Collection rack. */
    external fun nativeCollectionsChanged(show: Boolean)
    external fun nativeSetRommSync(state: Int)
    external fun nativeSetRomsMissing(missing: Boolean)
    external fun nativeExternalClose()
    external fun nativeExternalBegin()
    /** A key of a controller: Settings > Controls picks its port and button. */
    external fun nativePadKey(device: Int, code: Int, pressed: Boolean, stick: Boolean)
    /** Every controller connected now, as [{"id","name","fp"}]. */
    external fun nativeControllers(json: String)
    external fun nativeResetInput()
    external fun nativeExternalReturn()
    external fun nativeShelfIndicatorFlags(): Int
    /** The shelf's selected cart for a second display (Dmussi fork). */
    external fun nativeSelectedCart(): String?
    external fun nativeConsolePng(dir: String, light: Boolean): ByteArray?
    external fun nativeConsolePhoto(dir: String): ByteArray?
    /** Every game of the library for Search, "rack\tsystem\ttitle\turi" a
     *  line, as dslot-android listed it when Search opened. */
    external fun nativeSearchIndex(): String?
    /** Moves the shelf to this game (Search): queued for the renderer. */
    external fun nativeSelectCart(uri: String)
    private val secondScreen by lazy {
        SecondScreen(this, { nativeSelectedCart() }, { dir -> nativeConsolePhoto(dir) }) { dir -> nativeConsolePng(dir, false) }
    }
    private var esdeLabelsChecked = false
    external fun nativeSetShelfStatus(code: Int)
    external fun nativeSetScanProgress(done: Int, total: Int)
    external fun nativeSetLibrary(json: String): Int
    external fun nativeTouchLibrary(): Boolean
    external fun nativeConfigure(dataDir: String, libraryDir: String,
        isRetroidPocketClassic: Boolean)
    external fun nativePollLaunchUri(): String?
    external fun nativeLaunchWaiting(): Boolean
    external fun nativeGameError(uri: String, message: String)
    external fun nativeSuspend()
    external fun nativePresentationResume()
    external fun nativeMenuPalette(): Long
    external fun nativeMenuDarkInk(): Int
    external fun nativeSlotButtonReleased(held: Boolean)
    external fun nativeLidCover(closed: Boolean)
    /** The lid, with no cover animation (opened straight out of sleep). */
    external fun nativeLidCoverNow(closed: Boolean)
    external fun nativeLidStep()
    /** Settings > Handheld (RG Rotate): [dim after s, sleep after s (0 never),
     *  black cover with no game (1), animations (1)]. */
    external fun nativeRotateDelays(): IntArray
    external fun nativeRotateSleepState(state: Int)
    external fun nativeCarouselQuiet(): Boolean
    external fun nativeCanRefreshLibrary(): Boolean
    external fun nativePollMessage(): String?
    external fun nativeSystemStatus(clock: String, batteryPercent: Int, charging: Boolean)
    external fun nativeSystemDate(date: String)
    external fun nativePollUiAction(): Int
    external fun nativeUpdateStatus(status: Int, installed: String, available: String, automatic: Boolean)
    external fun nativeReloadVisualAssets()
    external fun nativeSetWallpaperStyle(drawing: Int, accent: Int, tone: Int, bar: Int)
    external fun nativePollCartLabelUri(): String?
    external fun nativeWallpaperTarget(): String?
    external fun nativeReloadCartLabel(uri: String)
    external fun nativeStudioArt(uri: String, real: ByteArray?, logo: ByteArray?, kind: Int, name: String)
    // Library > RomM (RommPage.kt and runtime/romm.rs).
    external fun nativePollRommRequest(): String?
    external fun nativeRommCatalog(json: String)
    external fun nativeRommStatus(kind: Int, text: String)
    external fun nativeRommLabel(id: Long)
    external fun nativeRommHeader(json: String)
    external fun nativeRommProgress(done: Int, total: Int, percent: Int)
    external fun nativeRommDownloaded(id: Long, ok: Boolean)
    external fun nativeRommFilter(json: String)
    external fun nativePollDeleteRequest(): String?
    external fun nativeGameDeleted(uri: String, ok: Boolean)
    external fun nativePollCartSfx(): Int
    external fun nativeCoreForUri(uri: String): String
    /** A Neo Geo cart's .neo, when its game is also a .zip set, else "". */
    external fun nativeTwinUri(uri: String): String

    private var pendingCartLabelUri: String? = null
    private lateinit var cartSounds: CartSounds
    private val scanner = Executors.newSingleThreadExecutor()
    /** Folder scans asked and not finished. */
    private val scansRunning = AtomicInteger()
    /** RomM's downloads that came during a folder scan: added once it ends,
     *  rather than a new scan for each game (each cancelled the last, and
     *  none reached the shelf before the end: ROM folder chosen from RomM). */
    private var addAfterScan: List<RomLibrary.SavedFile>? = null
    private data class PendingLibraryIndex(
        val root: Uri, val json: String, val prepared: String,
        val serial: Int, val quiet: Boolean,
        /** RomM's games, one by one: DOWNLOADING n/m says it already, so no
         *  UPDATING LIBRARY each time, and the label search waits for the
         *  batch's end (it flashed 29 times: Siham 2026-11-16). */
        val silent: Boolean = false,
        /** The ROM folder was over slot.'s bounds: some games were skipped. */
        val partial: Boolean = false,
        val refreshArtwork: Boolean = false
    )
    private var pendingLibraryIndex: PendingLibraryIndex? = null
    /** The index last handed to the shelf, and when RomM's last one went:
     *  an identical one is never sent again, and RomM's games go in groups
     *  every few seconds so their faces get drawn (2.4.1-beta15 log). */
    private var lastPublishedIndex: Pair<Int, Int>? = null
    private var lastSilentPublishAt = 0L
    private var silentHeldLogged = false
    private lateinit var taskIndicators: DSlotShelfTaskIndicators
    private lateinit var libraryRefreshIndicator: DSlotLibraryRefreshIndicator
    private lateinit var autoLabelIndicator: DSlotAutoLabelIndicator
    private val gameLoader = Executors.newSingleThreadExecutor()
    /** The copies of a game's saves to the RetroArch folders, after its
     *  save (3.2 perf): one at a time, in order, on their own worker. A
     *  launch waits only for its own game's (exportsPending), not for
     *  another game's as when they shared gameLoader. A folder transfer
     *  waits for all of them. */
    private val saveExports = Executors.newSingleThreadExecutor { task ->
        Thread(task, "dslot-save-exports")
    }
    /** Exports queued or running, by game (its save's name, lower case). */
    private val exportsPending = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val exportsLock = Object()

    /** Waits until [key]'s exports (or every game's, with null) are done:
     *  its save is in the folders before the launch reads them. */
    private fun awaitExports(key: String?): Long {
        val started = SystemClock.elapsedRealtime()
        synchronized(exportsLock) {
            while (if (key == null) exportsPending.isNotEmpty() else exportsPending.containsKey(key)) {
                exportsLock.wait(1_000L)
            }
        }
        return SystemClock.elapsedRealtime() - started
    }
    /** RomM's saves go up here, not on gameLoader: the next cart's insertion
     *  never waits on the server (beta37). */
    private val rommSync = Executors.newSingleThreadExecutor { task ->
        Thread(task, "dslot-romm-saves").apply { priority = Thread.MIN_PRIORITY }
    }
    /** Per game: RomM work queued or running ([rommLater]); while some is,
     *  its launch doesn't ask the server, the handheld's save being newer. */
    private val rommBusy = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** Per game: an upload queued and not started, so 30-second saves don't
     *  pile up (the one queued sends the newest save). */
    private val rommQueued = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun rommKey(target: RetroArchStorage.Target) = target.romIdentity + "." + target.core

    /** Whether a touchscreen is among Android's input devices (beta41):
     *  Controls shows Touchscreen only then. Unknown counts as one. */
    private fun reportTouchscreen() {
        val has = try {
            InputDevice.getDeviceIds().any { id ->
                val device = InputDevice.getDevice(id) ?: return@any false
                !device.isVirtual && device.supportsSource(InputDevice.SOURCE_TOUCHSCREEN)
            }
        } catch (error: Exception) {
            DSlotLog.w(TAG, "Touchscreen unknown; Controls keeps it", error)
            true
        }
        try { nativeSetHasTouchscreen(has) } catch (_: UnsatisfiedLinkError) {}
    }

    /** The task pill's tasks (beta39), sent to the engine when they change. */
    private fun publishTaskPill() {
        if (!::taskIndicators.isInitialized) return
        val tasks = ArrayList<TaskPill.Task>()
        slotFolder.copyPercent()?.takeIf { it != 101 }?.let {
            tasks.add(if (it == 100) TaskPill.Task(TaskPill.COPY, "FINALIZING", -1f)
                else TaskPill.Task(TaskPill.COPY, "COPYING $it%", it / 100f))
        }
        slotFolder.syncProgress()?.let { (done, total) ->
            // Files coming in from the folder, counted as they arrive; a
            // Refresh Library's check shows even when none come in.
            tasks.add(if (total > 0) TaskPill.Task(TaskPill.SYNC, "SYNCING $done/$total", done.toFloat() / total)
                else TaskPill.Task(TaskPill.SYNC, "SYNCING", -1f))
        }
        taskIndicators.downloads.pillWords?.let {
            tasks.add(TaskPill.Task(TaskPill.DOWNLOADS, it, taskIndicators.downloads.pillProgress))
        }
        if (rommBusy.isNotEmpty()) tasks.add(TaskPill.Task(TaskPill.ROMM_SAVE, "ROMM SAVE", -1f))
        taskIndicators.library.pillWords?.let {
            tasks.add(TaskPill.Task(TaskPill.SCAN, it, taskIndicators.library.pillProgress))
        }
        val labelWords = taskIndicators.labels.pillWords
        if (labelWords != null) tasks.add(TaskPill.Task(TaskPill.LABELS, labelWords, taskIndicators.labels.pillProgress))
        else if (manualArtworkRefresh.get() && autoLabelsRunning.get()) {
            tasks.add(TaskPill.Task(TaskPill.LABELS, "LABELS", -1f))
        }
        TaskPill.spec(tasks, false)?.let { nativeSetTaskPill(it) }
    }

    private fun rommLater(target: RetroArchStorage.Target, upload: Boolean, work: () -> String?) {
        val key = rommKey(target)
        if (upload && !rommQueued.add(key)) return
        rommBusy.merge(key, 1) { a, b -> a + b }
        try {
            rommSync.execute {
                if (upload) rommQueued.remove(key)
                try {
                    work()?.let { note ->
                        runOnUiThread {
                            if (!isDestroyed) DSlotToast.makeText(this@MainActivity, note, Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (error: Exception) {
                    DSlotLog.w(TAG, "RomM save work skipped", error)
                } finally {
                    rommBusy.computeIfPresent(key) { _, n -> if (n > 1) n - 1 else null }
                }
            }
        } catch (error: Exception) {
            if (upload) rommQueued.remove(key)
            rommBusy.computeIfPresent(key) { _, n -> if (n > 1) n - 1 else null }
            DSlotLog.w(TAG, "RomM save work not queued", error)
        }
    }
    /** Cart Studio's art requests: one cart's real label and logo at a time. */
    private val studioArtWorker = Executors.newSingleThreadExecutor()
    private val autoLabelsWorker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "dslot-kpa-auto-labels").apply { priority = Thread.MIN_PRIORITY }
    }
    private val autoLabelsRunning = AtomicBoolean(false)
    private val autoLabelsRestartRequested = AtomicBoolean(false)
    private val artworkRefreshRequested = AtomicBoolean(false)
    private val manualArtworkRefresh = AtomicBoolean(false)
    private val manualRefreshSerial = AtomicInteger(0)
    private val manualCatalogueFailed = AtomicBoolean(false)
    private val manualOfflineNotice = AtomicBoolean(false)
    private val autoLabelsNeedSync = AtomicBoolean(false)
    private val artworkCheckpointRunning = AtomicBoolean(false)
    private var labelsSinceCheckpoint = 0
    /** Labels saved before this run of passes, for its "N LABELS ADDED". */
    @Volatile private var autoLabelsChainBase = -1
    private var autoLabelsOwnPassDone = false
    /** Only retries left (a server that timed out): the visible pass ends,
     *  they go on unseen (it stayed on LABELS 12/13: Siham 2026-11-17). */
    @Volatile private var autoLabelsQuiet = false
    /** The network was validated at its last change (onCapabilitiesChanged). */
    @Volatile private var labelsNetworkValidated = false
    @Volatile private var autoLabelsLastProgress = -1L
    // Paint fresh labels only when all moving carts and pending GPU uploads
    // have settled. The renderer's manual reload path is synchronous.
    private val autoLabelUpdates = java.util.concurrent.ConcurrentLinkedQueue<String>()
    /** RomM's page labels for the games just downloaded, by the URI a scan
     *  gives them, kept until each is on its cart, whether the games reach
     *  the shelf by an add or by a folder scan (Siham 2026-11-16). */
    private val rommLabels = java.util.concurrent.ConcurrentHashMap<String, Pair<File, String>>()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val romm: RommPage by lazy {
        RommPage(this) {
            // The ROM folder, when slot. may still write into it.
            getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null)?.let(Uri::parse)
                ?.takeIf { uri -> contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission } }
        }
    }

    /** Games came from RomM: the shelf learns them once the page is left,
     *  quietly (no scan bar, no toast: RomM said how many it saved). */
    internal fun refreshLibraryAfterDownloads() {
        val saved = getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null) ?: return
        val uri = Uri.parse(saved)
        if (contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }) {
            scanFolder(uri, quiet = true, shown = true)
        }
    }

    /** Games RomM saved: only they are read and added to their shelves,
     *  the rest of the index stays as it is (no folder rescan). A scan on
     *  its way knows more than the saved index: then the folder is read
     *  again, as before, and so it is whenever the files can't be read. */
    internal fun addDownloadedGames(files: List<RomLibrary.SavedFile>) {
        val saved = getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null) ?: return
        val root = Uri.parse(saved)
        if (contentResolver.persistedUriPermissions.none { it.uri == root && it.isReadPermission }) return
        for (file in files) {
            val label = file.label ?: continue
            try { rommLabels[RomLibrary.indexUri(root, file.uri).toString()] = label to file.labelPlatform }
            catch (_: Exception) { /* The label search finds it instead. */ }
        }
        if (scansRunning.get() > 0) {
            // The list names every game of the batch: the latest is enough.
            addAfterScan = files
            return
        }
        // Games arrive one by one (RommPage): the shelf not shown yet is the
        // base of the next, rather than a scan of the whole folder each time.
        val waiting = pendingLibraryIndex?.takeIf { it.root == root }?.json
        // An add never cancels the one before it (only a folder scan does):
        // with games arriving faster than an add took, each cancelled the
        // last and none reached the shelf before the end (2.4.1-beta8 log).
        val serial = scanSerial.get()
        scanner.execute {
            if (scanSerial.get() != serial) return@execute
            val previous = waiting ?: cachedLibraryGames(root)
            val json = try {
                previous?.let { RomLibrary.withSavedFiles(this, root, it, files) }
            } catch (error: Exception) {
                DSlotLog.w(TAG, "Downloaded games not read; scanning the folder", error)
                null
            }
            if (previous == null || json == null) {
                runOnUiThread {
                    if (!isDestroyed && scanSerial.get() == serial) scanFolder(root, quiet = true, shown = true)
                }
                return@execute
            }
            // The shelf waiting to be shown is replaced by this one: shown even unchanged.
            if (waiting == null && RomLibrary.sameIndex(previous, json)) return@execute
            giveRommLabels(json)
            val prepared = json
            DSlotLog.i(TAG, "RomM: ${files.size} game(s) added without a folder scan")
            runOnUiThread {
                if (isDestroyed || scanSerial.get() != serial) return@runOnUiThread
                pendingLibraryIndex = PendingLibraryIndex(root, json, prepared, serial, quiet = true, silent = true)
                publishPendingLibraryIfIdle()
            }
        }
    }

    /** A downloaded cart wears the label RomM's page showed for it at once,
     *  rather than waiting for the label search: the same art set, cut as
     *  the shelf's. Only when it has no label yet and its system is the one
     *  the label was cut for. On the scanner thread, before the shelf; a
     *  cart already drawn gets its new face too. */
    private fun giveRommLabels(json: String) {
        if (rommLabels.isEmpty()) return
        val platforms = try {
            RomLibrary.indexEntries(json).associate { it.uri to it.platform }
        } catch (_: Exception) { return }
        for ((uri, given) in rommLabels.entries.toList()) {
            // Not in this index yet: kept for the next one.
            val platform = platforms[uri] ?: continue
            rommLabels.remove(uri)
            val (label, labelPlatform) = given
            try {
                if (platform != labelPlatform) continue
                val target = CartLabelPaths.file(filesDir, uri)
                if (target.exists() || !label.isFile) continue
                target.parentFile?.mkdirs()
                val atomic = AtomicFile(target)
                val out = atomic.startWrite()
                try {
                    label.inputStream().use { it.copyTo(out) }
                    atomic.finishWrite(out)
                } catch (error: Exception) {
                    atomic.failWrite(out)
                    throw error
                }
                autoLabelUpdates.add(uri)
            } catch (error: Exception) {
                DSlotLog.w(TAG, "RomM label not given to its cart; the label search will", error)
            }
        }
    }

    /** L2 + R2 held on a cart (Siham 2026-11-10): its ROM file goes, its
     *  saves and save states stay. The shelf already took it off. */
    private fun deleteRequestedGames() {
        while (true) {
            val uri = nativePollDeleteRequest() ?: return
            scanner.execute { deleteGame(uri) }
        }
    }

    private fun deleteGame(uri: String) {
        val ok = try {
            DocumentsContract.deleteDocument(contentResolver, Uri.parse(uri))
        } catch (error: Exception) {
            DSlotLog.w(TAG, "Couldn't delete a ROM", error)
            false
        }
        if (ok) {
            // The cached index forgets it too: no rescan.
            val root = getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null)?.let(Uri::parse)
            if (root != null) try {
                val games = cachedLibraryGames(root)?.let { JSONArray(it) }
                if (games != null) {
                    val kept = JSONArray()
                    for (i in 0 until games.length()) {
                        val game = games.optJSONObject(i) ?: continue
                        if (game.optString("uri") != uri) kept.put(game)
                    }
                    storeCachedLibrary(root, kept.toString())
                }
            } catch (error: Exception) {
                DSlotLog.w(TAG, "ROM cache not updated after a delete", error)
            }
        }
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            nativeGameDeleted(uri, ok)
            if (ok) {
                shelfCarts = (shelfCarts - 1).coerceAtLeast(0)
                DSlotToast.makeText(this, "Game deleted. Saves kept.", Toast.LENGTH_SHORT).show()
            } else {
                // Read-only folder (chosen before 2.3) or the file is gone:
                // the shelf is read again, the cart comes back if it's there.
                DSlotToast.makeText(this, "Can't delete. Choose ROM folder again.",
                    Toast.LENGTH_LONG).show()
                refreshLibraryAfterDownloads()
            }
        }
    }

    /** Whether a ROM folder was ever chosen (writable or not). */
    internal fun hasRomFolder(): Boolean =
        getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null) != null

    /** RomM needs the ROM folder writable: the picker, on the folder chosen
     *  before when Android allows it. */
    internal fun chooseRomFolderForRomm() {
        // The page stays behind Android's picker, as Library's rows do
        // (it closed, and the games came with no page to follow them).
        nativeExternalBegin()
        openRomFolderPicker()
    }

    private val slotUpdater: DSlotUpdater by lazy {
        DSlotUpdater(this) { status, version ->
            if (!isDestroyed) {
                val automatic = getSharedPreferences("dslot-updater-v1", MODE_PRIVATE)
                    .getBoolean("enabled", true)
                nativeUpdateStatus(status,
                    packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(),
                    version, automatic)
            }
        }.apply {
            onProgress = { percent -> if (!isDestroyed) nativeUpdateProgress(percent) }
        }
    }
    /** The slot. folder (2.5): the mirror on the card that travels. */
    internal val slotFolder: DSlotFolder by lazy { DSlotFolder(this) }
    /** Copies this handheld's saves to the slot. folder a little after
     *  the last save, not after each one. */
    private val slotFolderPush = Runnable { slotFolder.syncSaves() }

    /** Folders slot. already uses for something else (scenario A7). */
    internal fun otherFolders(): Set<String> {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        return listOf(ROM_ROOT, BIOS_ROOT, SAVE_ROOT, STATE_ROOT)
            .mapNotNull { prefs.getString(it, null) }.toSet()
    }

    /** The ROM folder is on an SD card that isn't in this handheld now
     *  (taken out, or in another one): the shelf greys its carts. Only the
     *  mounted volumes are looked at, so this is cheap enough to poll. */
    internal fun romCardMissing(): Boolean = try {
        val root = getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null)?.let(Uri::parse)
        val volume = root?.takeIf { it.authority == "com.android.externalstorage.documents" }
            ?.let { android.provider.DocumentsContract.getTreeDocumentId(it).substringBefore(':', "") }
        if (volume == null || volume.isEmpty() || volume == "primary") false
        else getSystemService(android.os.storage.StorageManager::class.java).storageVolumes.none {
            it.uuid.equals(volume, ignoreCase = true) && it.state == android.os.Environment.MEDIA_MOUNTED
        }
    } catch (_: Exception) { false }

    /** The ROM folder's place on its storage (`Roms`), kept in slot.json. */
    internal fun romFolderPath(): String? = try {
        getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null)?.let {
            android.provider.DocumentsContract.getTreeDocumentId(Uri.parse(it)).substringAfter(':', "")
                .takeIf { path -> path.isNotEmpty() }
        }
    } catch (_: Exception) { null }

    /** The BIOS folder's path on its storage, for slot.json (3.0.1-beta12). */
    internal fun biosFolderPath(): String? = try {
        getSharedPreferences(PREFS, MODE_PRIVATE).getString(BIOS_ROOT, null)?.let {
            android.provider.DocumentsContract.getTreeDocumentId(Uri.parse(it)).substringAfter(':', "")
                .takeIf { path -> path.isNotEmpty() }
        }
    } catch (_: Exception) { null }

    /** The Save Folder's path on its storage (the setup wizard shows it). */
    internal fun saveFolderPath(): String? = try {
        getSharedPreferences(PREFS, MODE_PRIVATE).getString(SAVE_ROOT, null)?.let {
            android.provider.DocumentsContract.getTreeDocumentId(Uri.parse(it)).substringAfter(':', "")
                .ifEmpty { "Storage root" }
        }
    } catch (_: Exception) { null }

    /** The setup wizard (SetupWizard.kt): first run, and Settings > Setup Wizard. */
    internal val setupWizard: SetupWizard by lazy { SetupWizard(this) }
    /** The request code of a picker the setup wizard opened: its answer
     *  goes back to the wizard, which keeps the shelf waiting (no
     *  ExternalReturn or ExternalClose for it). */
    private var wizardRequest = 0

    /** Library > Choose ROM Folder's picker and result, for the wizard. */
    internal fun wizardPickRomFolder(): Boolean {
        wizardRequest = FOLDER_REQUEST
        if (openRomFolderPicker(fromWizard = true)) return true
        wizardRequest = 0
        return false
    }

    /** Saves & States > Choose Save Folder's picker and result, for the wizard. */
    internal fun wizardPickSaveFolder(): Boolean {
        wizardRequest = SAVE_REQUEST
        if (openSharedFolderPicker(SAVE_REQUEST, fromWizard = true)) return true
        wizardRequest = 0
        return false
    }

    /** A scan of the ROM folder is running or waits for the shelf. */
    internal fun wizardScanRunning(): Boolean = scansRunning.get() > 0 || pendingLibraryIndex != null

    /** The systems of the library the shelf last took (its cache), off the
     *  UI thread; null without a ROM folder. Read on the scanner after any
     *  cache write it has queued. */
    /** The setup wizard's "Found N games": each system's games in the cache. */
    internal fun wizardLibraryCounts(): Map<String, Int>? {
        val saved = getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null) ?: return null
        val root = Uri.parse(saved)
        val read = java.util.concurrent.Callable {
            cachedLibraryGames(root)?.let { SetupWizardPlan.countsOf(it) } ?: emptyMap<String, Int>()
        }
        return try {
            scanner.submit(read).get(3, TimeUnit.SECONDS)
        } catch (_: java.util.concurrent.TimeoutException) {
            read.call()
        }
    }

    internal fun wizardLibraryPlatforms(): List<String>? {
        val saved = getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null) ?: return null
        val root = Uri.parse(saved)
        val read = java.util.concurrent.Callable {
            cachedLibraryGames(root)?.let { SetupWizardPlan.platformsOf(it) } ?: emptyList<String>()
        }
        return try {
            scanner.submit(read).get(3, TimeUnit.SECONDS)
        } catch (_: java.util.concurrent.TimeoutException) {
            read.call()
        }
    }

    /** The second screen again after Settings > Artwork (its on / off). */
    internal fun restartSecondScreen() {
        secondScreen.stop()
        secondScreen.start()
    }

    /** Settings > Setup Wizard: from its row, the menu waiting behind it. */
    private fun openSetupWizard() {
        try {
            setupWizard.open(resume = false) { nativeExternalReturn() }
        } catch (error: Exception) {
            nativeExternalReturn()
            DSlotLog.e(TAG, "Cannot open the setup wizard", error)
        }
    }

    /** The first run: the wizard over the shelf, which waits for it as for
     *  a window opened from the menu. An install set up before the wizard
     *  existed (a ROM folder chosen) never sees it. */
    private fun startSetupWizardIfFirstRun() {
        when (setupWizard.startDecision()) {
            SetupWizardPlan.Start.MARK_DONE -> setupWizard.markDone()
            SetupWizardPlan.Start.NONE -> {}
            SetupWizardPlan.Start.SHOW -> uiHandler.postDelayed({
                if (!isDestroyed && !isFinishing) {
                    nativeExternalBegin()
                    try {
                        setupWizard.open(resume = true) { nativeExternalReturn() }
                    } catch (error: Exception) {
                        nativeExternalReturn()
                        DSlotLog.e(TAG, "Cannot open the setup wizard", error)
                    }
                }
            }, SETUP_WIZARD_DELAY_MS)
        }
    }

    /** Scenario D1: a slot folder from another handheld names its ROM
     *  folder; with none chosen here, the picker opens right on it
     *  (3.0.1-beta12). */
    internal fun suggestRomFolder(path: String?) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val volume = slotFolder.volume() ?: return
        if (path == null || prefs.getString(ROM_ROOT, null) != null) return
        DSlotToast.makeText(this, "Now choose your ROM folder.", Toast.LENGTH_LONG).show()
        openRomFolderPicker(android.provider.DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents", "$volume:$path"))
    }

    /** Install was pressed before Android let slot. install updates: the
     *  download starts once the player comes back with it allowed. */
    private var updateAfterPermission = false

    /** About's Install: what's new first (this update's notes and every
     *  build's since the installed one), then INSTALL or BACK. Without
     *  notes (an older release) the install starts at once, as before. */
    private fun showUpdateNotes() {
        val notes = slotUpdater.notes()
        if (notes.isBlank()) { installUpdate(); return }
        var installing = false
        try {
            nativeExternalBegin()
            val dialog = DSlotModalDialog(this, "WHAT'S NEW", "",
                onDismiss = { if (!installing) nativeExternalReturn() })
            dialog.addText(notes)
            dialog.addButton("INSTALL") {
                installing = true
                dialog.dismiss()
                nativeExternalReturn()
                installUpdate()
            }
            dialog.addButton("BACK") { dialog.dismiss() }
            dialog.setShoulders("UP", "DOWN", { dialog.scrollPage(-1) }, { dialog.scrollPage(1) })
            dialog.show()
            dialog.focusFirst()
        } catch (error: Exception) {
            DSlotLog.w(TAG, "Cannot show the update's notes", error)
            if (!installing) { nativeExternalReturn(); installUpdate() }
        }
    }

    /** Asks Android's "install unknown apps" for slot. first, so the
     *  installer follows the download at once (Siham 2026-11-15). */
    private fun installUpdate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()) {
            try {
                updateAfterPermission = true
                DSlotToast.makeText(this, "Allow D-Slot to install updates.",
                    Toast.LENGTH_LONG).show()
                // About stays behind Android's page (it closed on the way
                // there and the player came back to the shelf, 2.4.1).
                nativeExternalBegin()
                returnFromSlotChild = true
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")))
                return
            } catch (error: Exception) {
                updateAfterPermission = false
                returnFromSlotChild = false
                nativeExternalReturn()
                DSlotLog.w(TAG, "Cannot open the install permission; downloading first", error)
            }
        }
        slotUpdater.downloadAndInstall { apk ->
            // Downloaded while D-Slot was away (the screen off, another
            // app): Android's installer opens when it is back, not never
            // (Diego 2026-12-10: "nothing happens", a second Install worked).
            if (!isDestroyed && resumed) startUpdateInstaller(apk) else pendingUpdate = apk
        }
    }

    /** The update downloaded, waiting for D-Slot to be in front. */
    private var pendingUpdate: java.io.File? = null

    private fun startUpdateInstaller(apk: java.io.File) {
        try {
            slotUpdater.startInstaller(apk)
        } catch (error: Exception) {
            DSlotLog.w(TAG, "User-confirmed installer not available", error)
            DSlotToast.makeText(this@MainActivity,
                "Allow D-Slot updates in Android settings.",
                Toast.LENGTH_LONG).show()
        }
    }
    private var lastLibraryStatePoll = 0L
    @Volatile private var resumed = false
    /** adb's shelf bench (DSlotBench): never during a game. */
    private val bench by lazy { DSlotBench(this) { resumed } }
    private var carouselDozing = false
    private var lastCarouselHeartbeat = 0L
    // A key may still be queued for the GL thread while the shelf reports
    // quiet: keep rendering every frame until the engine has consumed it.
    private var carouselAwakeUntil = 0L
    private var returnFromSlotChild = false

    /** Emulators: a window over the menu that sends ExternalReturn when it closes. */
    private fun openEmulatorsWindow() = try {
        RetroArchLaunch.openWindow(this) { nativeExternalReturn() }
    } catch (error: Exception) {
        nativeExternalReturn()
        DSlotLog.e(TAG, "Cannot open Emulators", error)
    }

    /** Get Apps: a window over the menu that sends ExternalReturn when it closes. */
    private fun openGetAppsWindow() = try {
        AppStore.openWindow(this) { nativeExternalReturn() }
    } catch (error: Exception) {
        nativeExternalReturn()
        DSlotLog.e(TAG, "Cannot open Get Apps", error)
    }
    private lateinit var shelfStatus: DSlotStatusIndicators
    // Last D-pad hat position (-1, 0, 1) of each controller reporting one.
    private val hats = HashMap<Int, IntArray>()
    // Controllers last sent to slot. (nativeControllers), by device id.
    private val knownControllers = HashSet<Int>()
    private val controllerListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = pushControllers()
        override fun onInputDeviceRemoved(deviceId: Int) = pushControllers()
        override fun onInputDeviceChanged(deviceId: Int) = pushControllers()
    }
    private var stickForwarded = false

    // The engine still runs every frame while animating, scrolling, playing,
    // or preparing cartridge art. A settled shelf is refreshed at 4 Hz for
    // clocks, library scans and asynchronous UI changes.
    /** Keeps the shelf drawing every frame for a while (RG Rotate lid). */
    internal fun wakeCarouselFor(ms: Long) {
        // Kept even before onResume (the lid opening out of sleep): the
        // cover animation then runs at full rate from its first frame.
        carouselAwakeUntil = maxOf(carouselAwakeUntil, SystemClock.uptimeMillis() + ms)
        wakeCarouselRender()
    }

    private fun wakeCarouselRender() {
        if (!::view.isInitialized || !resumed) return
        carouselAwakeUntil = maxOf(carouselAwakeUntil, SystemClock.uptimeMillis() + 500L)
        if (carouselDozing) {
            carouselDozing = false
            view.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        view.requestRender()
    }

    private fun updateCarouselPacing() {
        if (!::view.isInitialized || !resumed) return
        val canDoze = nativeCarouselQuiet()
            && SystemClock.uptimeMillis() >= carouselAwakeUntil
        if (!canDoze) {
            if (carouselDozing) wakeCarouselRender()
            return
        }
        if (!carouselDozing) {
            carouselDozing = true
            lastCarouselHeartbeat = SystemClock.uptimeMillis()
            view.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastCarouselHeartbeat >= 250L) {
            lastCarouselHeartbeat = now
            view.requestRender()
        }
    }

    private fun publishAutoLabelsWhenIdle() {
        // Straight to the shelf, which draws them one per frame once it's
        // still: waiting here for a quiet carousel left labels off the shelf
        // until slot. restarted, for players who keep browsing or editing
        // carts (RetroPup's video, 2026-11-16).
        if (autoLabelUpdates.isEmpty()) return
        repeat(AUTO_LABELS_PER_PULSE) {
            val uri = autoLabelUpdates.poll() ?: return@repeat
            nativeReloadCartLabel(uri)
        }
        wakeCarouselRender()
    }

    private var labelsConnectivity: ConnectivityManager? = null
    /** The label passes start again when a network comes back. */
    private val labelsConnectivityCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (!isDestroyed) startAutoCartLabels()
        }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (!isDestroyed) {
                val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                // Android repeats this callback (signal, link speed...): a
                // label pass only when the network has just been validated,
                // not one every few seconds (beta41).
                if (validated && !labelsNetworkValidated) startAutoCartLabels()
                labelsNetworkValidated = validated
            }
        }
        override fun onLost(network: Network) {
            labelsNetworkValidated = false
        }
    }
    private fun startLabelsNetworkWatch() {
        try {
            val manager = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            manager.registerDefaultNetworkCallback(labelsConnectivityCallback)
            labelsConnectivity = manager
        } catch (error: Exception) {
            DSlotLog.w(TAG, "Network reconnect callback unavailable")
        }
    }
    private val pulse = object : Runnable {
        override fun run() {
            // No 100ms UI supervision after the Activity loses foreground.
            if (!resumed || isDestroyed) return
            // Changed ROM indexes are applied only when the GL engine is
            // back on its idle carousel, never during a game or its launch.
            publishPendingLibraryIfIdle()
            pollSystemStatus()
            if (::shelfStatus.isInitialized) {
                val flags = nativeShelfIndicatorFlags()
                shelfStatus.refresh(flags)
                if (::taskIndicators.isInitialized) {
                    taskIndicators.setLightTheme(flags and 16 != 0)
                }
                // Library feedback and START are rendered inside Slot's
                // GL carousel, not overlaid by an Android TextView.
            }
            updateCarouselPacing()
            publishAutoLabelsWhenIdle()
            if (::taskIndicators.isInitialized) {
                // RomM's downloads go on with its page left: top right.
                val downloads = romm.downloadProgress()
                // An empty shelf shows the downloads in its middle, as the
                // first scan, not NO GAMES FOUND (Siham 2026-11-16).
                val onEmpty = downloads != null && shelfCarts == 0 && scansRunning.get() == 0
                if (downloads == null || onEmpty) taskIndicators.downloads.hide()
                else taskIndicators.downloads.showDownload(downloads[0], downloads[1])
                if (onEmpty && downloads != null) {
                    if (!downloadStatusShown) {
                        downloadStatusShown = true
                        downloadCountShown = -1
                        nativeSetShelfStatus(shelfDownloading)
                    }
                    if (downloads[0] != downloadCountShown) {
                        downloadCountShown = downloads[0]
                        nativeSetScanProgress(downloads[0], downloads[1])
                    }
                } else if (downloadStatusShown) {
                    downloadStatusShown = false
                    // Unless a scan or a published shelf has said otherwise.
                    if (scansRunning.get() == 0) nativeSetShelfStatus(if (shelfCarts == 0) shelfEmpty else shelfNone)
                }
            }
            if (::autoLabelIndicator.isInitialized) {
                if (autoLabelsRunning.get() && !autoLabelsQuiet) {
                    // The scanner only writes one immutable, lock-free
                    // snapshot. No Handler post or UI work per cartridge.
                    val progress = AutoCartLabelDiagnostics.snapshot()
                    if (progress.total > 0 && AutoCartLabelDiagnostics.passLooked) {
                        autoLabelIndicator.progress(
                            progress.checked, progress.total, progress.saved)
                    }
                } else {
                    autoLabelIndicator.tick()
                }
            }
            publishTaskPill()
            pollLaunch()
            romm.poll()
            deleteRequestedGames()
            DSlotUi.updateMenuPalette(nativeMenuPalette(), nativeMenuDarkInk())
            when (nativePollUiAction()) {
                1 -> openRomFolderPicker()
                2 -> refreshLibrary()
                5 -> openSharedFolderPicker(SAVE_REQUEST)
                7 -> openVisualPicker(THEME_REQUEST)
                8 -> openVisualPicker(WALLPAPER_REQUEST)
                9 -> resetVisualFile(THEME_REQUEST)
                10 -> resetVisualFile(WALLPAPER_REQUEST)
                11 -> openCartLabelPicker()
                12 -> removeSelectedCartLabel()
                60 -> if (::lidCover.isInitialized) lidCover.requestAdmin()
                61 -> if (::lidCover.isInitialized) lidCover.confirmRemoveAdmin()
                62 -> if (::lidCover.isInitialized) lidCover.openLockSettings()
                30 -> requestStudioArt()
                32 -> requestStudioGameArt(1)
                33 -> requestStudioPicture()
                15 -> {
                    try {
                        returnFromSlotChild = true
                        startActivity(Intent(this@MainActivity, AppsActivity::class.java))
                        DSlotTransitions.open(this@MainActivity)
                    } catch (error: Exception) {
                        returnFromSlotChild = false
                        nativeExternalReturn()
                        DSlotLog.w(TAG, "Cannot open Apps", error)
                        DSlotToast.makeText(this@MainActivity, "Couldn't open Apps.",
                            Toast.LENGTH_SHORT).show()
                    }
                }
                LAUNCH_WITH_ACTION -> openLaunchWith()
                // The systems page's PROFILE tab: EDIT PROFILE, and its
                // quiet look at RetroAchievements when the tab opens.
                150 -> try {
                    Profile.openWindow(this@MainActivity) { nativeExternalReturn() }
                } catch (error: Exception) {
                    nativeExternalReturn()
                    DSlotLog.e(TAG, "Cannot open Profile", error)
                }
                151 -> RetroAchievements.refresh(this@MainActivity)
                // COMMUNITY's GotX picks: download them, open the post, the Discord.
                152 -> Community.refresh(this@MainActivity)
                153 -> Community.open(this@MainActivity, discord = false)
                154 -> Community.open(this@MainActivity, discord = true)
                // Main menu > Quick Settings (QuickSettings).
                155 -> try { QuickPanel.open(this@MainActivity) { nativeExternalReturn() } }
                    catch (error: Exception) { DSlotLog.e(TAG, "Cannot open Quick Settings", error); nativeExternalReturn() }
                // Main menu > Collections (Collections).
                156 -> try { Collections.manage(this@MainActivity) { nativeExternalReturn() } }
                    catch (error: Exception) { DSlotLog.e(TAG, "Cannot open Collections", error); nativeExternalReturn() }
                SEARCH_ACTION -> openSearch()
                SETUP_WIZARD_ACTION -> openSetupWizard()
                90 -> openEmulatorsWindow()
                // Settings > Artwork: ES-DE folder, ScreenScraper, second screen.
                92 -> try {
                    ArtworkSettings.openWindow(this@MainActivity) {
                        secondScreen.stop()
                        secondScreen.start()
                        nativeExternalReturn()
                    }
                } catch (error: Exception) {
                    nativeExternalReturn()
                    DSlotLog.e(TAG, "Cannot open Artwork", error)
                }
                91 -> openGetAppsWindow()
                70 -> slotFolder.choose()
                71 -> {
                    if (!RommSaves.toggle(this@MainActivity)) {
                        DSlotToast.makeText(this@MainActivity, "Connect to RomM first, in Library.",
                            Toast.LENGTH_SHORT).show()
                    }
                    nativeSetRommSync(RommSaves.state(this@MainActivity))
                }
                80 -> exportLogs()
                19 -> slotUpdater.check(true)
                20 -> slotUpdater.openNotes()
                21 -> showUpdateNotes()
                22 -> {
                    val enabled = slotUpdater.toggle()
                    slotUpdater.refreshVisibleStatus()
                    if (enabled) slotUpdater.check(false)
                }
            }
            val nowPerf = android.os.SystemClock.uptimeMillis()
            if (resumed && slotFolderPullDeferred && nativeCanRefreshLibrary()) {
                slotFolderPullDeferred = false
                slotFolder.sync(pull = true)
            }
            if (nowPerf - lastLibraryStatePoll >= 2_000L) {
                // Library's values: RomM's sync and the slot. folder's place.
                lastLibraryStatePoll = nowPerf
                nativeSetRommSync(RommSaves.state(this@MainActivity))
                nativeSetSlotFolder(slotFolder.place())
                nativeSetRomsMissing(romCardMissing())
                slotFolder.cardCheck(resumed && nativeCanRefreshLibrary())
            }
            nativePollMessage()?.let { message ->
                // Keep the complete diagnostic in Logcat. Actionable failures
                // receive a longer on-screen warning rather than vanishing
                // after the same interval as a simple confirmation.
                DSlotLog.w(TAG, message)
                val concise = DSlotToast.userMessage(message)
                val needsAction = listOf(
                    "can't", "cannot", "couldn't", "failed", "unavailable",
                    "paused", "mismatch", "needs", "check", "retry"
                ).any { concise.contains(it, ignoreCase = true) }
                DSlotToast.makeText(this@MainActivity, concise,
                    if (needsAction) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
            }
            if (!isDestroyed && resumed) uiHandler.postDelayed(this, 100L)
        }
    }
    /** The cart's launch request, taken on the main thread: at the 100 ms
     *  pulse, and at once when the GL thread sees one waiting after its
     *  frame (3.2 perf, launchSoon). Saves to copy go first, as before. */
    /**
     * Search (the menu's first row, UI action 120): the library by title.
     * The window sends ExternalReturn when it closes; a game chosen moves
     * the shelf to it first (both queued for the renderer).
     */
    private fun openSearch() {
        try {
            LibrarySearchDialog.open(this, { nativeSearchIndex() },
                { entry -> nativeSelectCart(entry.uri) }, { nativeExternalReturn() })
        } catch (error: Exception) {
            nativeExternalReturn()
            DSlotLog.e(TAG, "Cannot open Search", error)
        }
    }

    /**
     * LAUNCH WITH (START on the shelf, UI action 100): the selected cart's
     * own emulator. Its portable key is read off the UI thread; the window
     * sends ExternalReturn when it closes, and so does every way it can't open.
     */
    /** Quick Settings > Swap Screens: another screen D-Slot could move to. */
    internal fun canSwapScreens(): Boolean = SecondScreen.otherDisplay(this,
        getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager) != null

    /** Quick Settings > Swap Screens (Diego 2026-12-16, after Cocoon's): the
     *  shelf starts again on the other screen, and the second screen's
     *  picture follows to the one it left (SecondScreen picks the screen
     *  D-Slot isn't on). */
    internal fun swapScreens() {
        val other = SecondScreen.otherDisplay(this,
            getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager) ?: return
        secondScreen.stop()
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        try {
            startActivity(intent, android.app.ActivityOptions.makeBasic()
                .setLaunchDisplayId(other.displayId).toBundle())
        } catch (error: Exception) {
            DSlotLog.e(TAG, "Cannot move to display ${other.displayId}", error)
            secondScreen.start()
            DSlotToast.makeText(this, "Android wouldn't move D-Slot to the other screen.", Toast.LENGTH_LONG).show()
        }
    }

    /** Collections.kt saved a change: the shelf's Collection rack follows. */
    fun collectionsChanged(show: Boolean) {
        try { nativeCollectionsChanged(show) } catch (error: UnsatisfiedLinkError) { DSlotLog.e(TAG, "No collections call", error) }
    }

    private fun openLaunchWith() {
        val parts = nativeSelectedCart()?.split('\t')
        if (parts == null || parts.size < 4 || parts[2].isEmpty()) {
            nativeExternalReturn()
            return
        }
        val title = parts[1]
        val uri = parts[2]
        val platform = parts[3]
        Thread({
            val key = try { GameKeys.key(uri) } catch (error: Exception) { null }
            // Its portable name, for its backlog status; its RetroAchievements line.
            val gameName = try { GameKeys.name(uri) } catch (error: Exception) { null }
            val achievements = try { RetroAchievements.lineFor(filesDir, platform, title) } catch (error: Exception) { null }
            // The discs of a game on several, found beside the cart's.
            val discs = try { Discs.siblings(this, Uri.parse(uri)).map { it.first } } catch (error: Exception) { emptyList() }
            runOnUiThread {
                if (isDestroyed || isFinishing || key == null) {
                    nativeExternalReturn()
                    return@runOnUiThread
                }
                try {
                    RetroArchLaunch.openLaunchWith(this@MainActivity, platform, title, key, gameName, achievements, discs, onScrape = {
                        try {
                            GameScrape.open(this@MainActivity, uri, platform, title, { scraped ->
                                autoLabelUpdates.add(scraped)
                                publishAutoLabelsWhenIdle()
                            }) { nativeExternalReturn() }
                        } catch (error: Exception) {
                            nativeExternalReturn()
                            DSlotLog.e(TAG, "Cannot open Scrape Game", error)
                        }
                    }) { nativeExternalReturn() }
                } catch (error: Exception) {
                    nativeExternalReturn()
                    DSlotLog.e(TAG, "Cannot open Launch With", error)
                }
            }
        }, "slot-launch-with").start()
    }

    private fun pollLaunch() {
        val request = nativePollLaunchUri()
        if (request != null) loadGameFromSaf(request)
    }

    private val launchSoonPosted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val launchSoon = Runnable {
        launchSoonPosted.set(false)
        if (!isDestroyed && resumed) pollLaunch()
    }

    private val scanSerial = AtomicInteger()
    private var lastStatusPoll: Long = -15000L
    // Fixed native shelf states mirror SHELF_STATUS_TEXT in runtime.rs.
    private val shelfNone = 0
    private val shelfScanning = 1
    /** Carts on the shelf, from the last library handed to the renderer. */
    private var shelfCarts = 0
    /** RomM's games downloading onto an empty shelf: its centred bar. */
    private val shelfDownloading = 8
    private val shelfFolderGone = 9
    private var downloadStatusShown = false
    private var downloadCountShown = -1
    private val shelfEmpty = 2
    private val shelfImportError = 3
    private val shelfPermissionExpired = 4
    private val shelfReadError = 5
    private val shelfPickerError = 6
    private val shelfPermissionError = 7

    private lateinit var view: DSlotPresenter
    private var startupSplash: View? = null
    private lateinit var lidCover: LidCover
    /** RG Rotate's middle button is down: a Home Android sends meanwhile is
     *  its long press, the slot. button held. */
    private var rotateMiddleDown = false
    /** The middle button was held long enough: slot. ejected on its own. */
    private var rotateMiddleHeld = false
    /** Android takes the middle button at 0.5 s (Home, its release lost),
     *  so slot. counts the hold itself and ejects just before (measured on
     *  Siham's Rotate, 2026-11-14: Home came, the game only paused). */
    private val rotateMiddleHold = Runnable {
        if (!rotateMiddleDown) return@Runnable
        rotateMiddleHeld = true
        nativeSlotButtonReleased(true)
        wakeCarouselRender()
    }
    /** Keys swallowed by the closed RG Rotate, whose releases go too. */
    private val lidSwallowed = HashSet<Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getSystemService(InputManager::class.java)
            ?.registerInputDeviceListener(controllerListener, Handler(Looper.getMainLooper()))
        // Device-specific *initial preference* only. Existing persisted
        // global/per-cartridge choices are never rewritten.
        // The Retroid Pocket Classic reports its maker as "Moorechip"
        // (getprop ro.product.manufacturer, Siham 2026-11-04): go by the model.
        val retroidPocketClassic = Build.MODEL.contains("Retroid Pocket Classic", ignoreCase = true)
        DSlotLog.i(TAG, "Device: model=${Build.MODEL} manufacturer=${Build.MANUFACTURER} " +
            "retroid_pocket_classic=$retroidPocketClassic")
        nativeConfigure(filesDir.absolutePath, applicationInfo.nativeLibraryDir, retroidPocketClassic)
        WallpaperStyle.apply(this, remake = false)
        nativeSetDevice(DSlotDevice.displayName(Build.MANUFACTURER, Build.MODEL), Build.MODEL)
        // The slot. canvas takes the display's shape (3:2 on the KONKR, 16:9,
        // 4:3...) before the renderer builds its first face.
        windowManager.maximumWindowMetrics.bounds.let { panel ->
            DSlotLog.i(TAG, "Panel ${panel.width()}x${panel.height()}")
            nativeSetPanelSize(panel.width(), panel.height())
            // A square panel (RG Rotate) has no landscape: asking for one
            // turned the screen 90 degrees for an instant on each unlock.
            if (panel.width() == panel.height()) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_NOSENSOR
            }
        }
        cartSounds = CartSounds(this)
        val renderer = object : GLSurfaceView.Renderer {
            var ready = false
            private val graphicsRecovery = DSlotGraphicsRecovery()
            private var surfaceWidth = 0
            private var surfaceHeight = 0

            private fun restoreGraphics(): Boolean {
                val restored = graphicsRecovery.attempt(SystemClock.uptimeMillis()) {
                    nativeSurfaceCreated().also { ok ->
                        if (!ok) DSlotLog.e(TAG, "Slot GLES recovery failed; retrying with session retained")
                    }
                }
                if (restored) {
                    if (surfaceWidth > 0 && surfaceHeight > 0)
                        nativeSurfaceChanged(surfaceWidth, surfaceHeight)
                    nativePresentationResume()
                    runOnUiThread {
                        pushControllers()
                        uiHandler.postDelayed({ hideSlotStartupSplash() }, 650L)
                    }
                }
                return restored
            }
            override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                // This GL thread asks for more CPU while a cart goes in
                // (Android 13+, LaunchBoost); a new one starts over.
                LaunchBoost.reset()
                LaunchBoost.join(this@MainActivity)
                // Android's render-thread priority for the GL thread, so
                // background work never delays a frame.
                try {
                    android.os.Process.setThreadPriority(
                        android.os.Process.THREAD_PRIORITY_DISPLAY)
                } catch (error: Exception) {
                    DSlotLog.w(TAG, "GL thread display priority unavailable", error)
                }
                graphicsRecovery.reset()
                ready = restoreGraphics()
            }
            override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
                surfaceWidth = width
                surfaceHeight = height
                nativeSurfaceChanged(width, height)
            }
            override fun onDrawFrame(gl: GL10?) {
                if (!ready) ready = restoreGraphics()
                if (ready) {
                    nativeDrawFrame(0L)
                    // A cart just went in: Android takes its launch now, not
                    // at the next 100 ms pulse (3.2 perf).
                    if (nativeLaunchWaiting() && launchSoonPosted.compareAndSet(false, true)) {
                        uiHandler.post(launchSoon)
                    }
                    // Drain on the render thread for frame-accurate insert/eject clicks.
                    var kind = nativePollCartSfx()
                    while (kind != 0) {
                        cartSounds.play(kind)
                        kind = nativePollCartSfx()
                    }
                } else {
                    GLES20.glClearColor(0f, 0f, 0f, 1f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                }
            }
        }
        // Drop the preferences of two beta experiments (controlled-EGL
        // presenter, latch wait), both measured worse than the plain loop.
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .remove("development_presenter").remove("latch_wait_v3").apply()
        view = DSlotPresenter(this, renderer)
        val frame = FrameLayout(this)
        frame.addView(view.surfaceView, FrameLayout.LayoutParams(-1, -1))
        shelfStatus = DSlotStatusIndicators(this, frame)
        taskIndicators = DSlotShelfTaskIndicators(this, frame)
        libraryRefreshIndicator = taskIndicators.library
        autoLabelIndicator = taskIndicators.labels
        // A game now unzipped shows its .zip's label at once (3.2.2).
        CartLabelPaths.carried = { uri -> autoLabelUpdates.add(uri) }
        lidCover = LidCover(this) { if (::shelfStatus.isInitialized) shelfStatus else null }
        if (RgRotate.device) {
            // Android's own rotation (Anbernic "Direction follows system")
            // turns a frozen snapshot for 0.35 s over slot.'s cover
            // animation (videos, Siham 2026-11-14). A straight cut (446)
            // still showed slot.'s last frames sideways for 0.2 s: seamless
            // keeps each frame in the orientation it was drawn for.
            window.attributes = window.attributes.apply {
                rotationAnimation = WindowManager.LayoutParams.ROTATION_ANIMATION_SEAMLESS
            }
        }
        showSlotStartupSplash(frame)
        setContentView(frame)
        immersive()
        uiHandler.post(pulse)
        startLabelsNetworkWatch()
        val saved = getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null)
        if (saved != null) {
            val uri = Uri.parse(saved)
            if (contentResolver.persistedUriPermissions.any {
                    it.uri == uri && it.isReadPermission
                }) {
                if (restoreCachedLibrary(uri)) {
                    // Use the same fast cached boot as before; verify the SAF
                    // tree off-thread behind the splash with no UI delay.
                    scanFolder(uri, quiet = true)
                } else scanFolder(uri)
            } else {
                nativeSetShelfStatus(shelfPermissionExpired)
            }
        } else {
            // The native first-run keycap appears on an empty shelf.
            nativeSetShelfStatus(shelfNone)
        }
        startSetupWizardIfFirstRun()
    }

    /** The unmodified, original Slot v1.5.0 firmware bootlogo.bmp is a 24-bit BMP.
     *  Decode its BGR rows explicitly: Android BitmapFactory does not promise BMP support.
     *  This is an in-app startup screen, never a device/firmware boot partition write.
     */
    private fun readOriginalSlotBootLogo(): Bitmap? = try {
        val bytes = assets.open("slot-bootlogo.bmp").use { it.readBytes() }
        if (bytes.size < 54 || bytes[0] != 'B'.code.toByte() ||
            bytes[1] != 'M'.code.toByte()) {
            null
        } else {
            val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val offset = data.getInt(10)
            val width = data.getInt(18)
            val height = data.getInt(22)
            val planes = data.getShort(26).toInt() and 0xffff
            val bitDepth = data.getShort(28).toInt() and 0xffff
            val compression = data.getInt(30)
            val stride = if (width > 0) ((width.toLong() * 3L + 3L) / 4L) * 4L else 0L
            if (width <= 0 || height <= 0 || width > 2048 || height > 2048 ||
                planes != 1 || bitDepth != 24 || compression != 0 ||
                offset < 54 || offset.toLong() + stride * height > bytes.size) {
                null
            } else {
                val pixels = IntArray(width * height)
                for (y in 0 until height) {
                    val row = offset + ((height - 1 - y) * stride).toInt()
                    for (x in 0 until width) {
                        val at = row + x * 3
                        val b = bytes[at].toInt() and 0xff
                        val g = bytes[at + 1].toInt() and 0xff
                        val r = bytes[at + 2].toInt() and 0xff
                        pixels[y * width + x] = Color.rgb(r, g, b)
                    }
                }
                Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
            }
        }
    } catch (error: Exception) {
        DSlotLog.w(TAG, "Original Slot boot logo could not be loaded", error)
        null
    }

    private fun showSlotStartupSplash(frame: FrameLayout) {
        // Use the original approved Slot. v1 wordmark as a VectorDrawable.
        // The old 960x640 bitmap was enlarged from a 196x75 firmware logo and
        // looks soft at KONKR resolution. Preserve the original image as a
        // fallback, without touching firmware assets or the emulation UI.
        val vectorLogo = try {
            getDrawable(R.drawable.slot_boot_wordmark_vector)
        } catch (error: Exception) {
            DSlotLog.w(TAG, "Vector Slot boot wordmark unavailable", error)
            null
        }
        val fallbackBitmap = if (vectorLogo == null) try {
            assets.open("slot-bootlogo-kpa-960x640.png").use(BitmapFactory::decodeStream)
        } catch (error: Exception) {
            DSlotLog.w(TAG, "Original Slot boot logo fallback unavailable", error)
            null
        } else null
        if (vectorLogo == null && fallbackBitmap == null) return

        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(11, 14, 17))
            isFocusable = false
            isClickable = false
        }
        val image = ImageView(this).apply {
            if (vectorLogo != null) setImageDrawable(vectorLogo)
            else setImageBitmap(fallbackBitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "D-Slot boot logo"
        }
        overlay.addView(image, FrameLayout.LayoutParams(-1, -1))
        frame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        startupSplash = overlay
    }

    private fun hideSlotStartupSplash() {
        val splash = startupSplash ?: return
        splash.animate().alpha(0f).setDuration(220L).withEndAction {
            (splash.parent as? FrameLayout)?.removeView(splash)
            startupSplash = null
        }.start()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (RgRotate.lidKey(keyCode, event) && ::lidCover.isInitialized) {
            if (event.repeatCount == 0) {
                // How late Android hands slot. the lid's key (beta43).
                val now = SystemClock.uptimeMillis()
                DSlotLog.i(TAG, "Rotate: [$now] lid key down, ${now - event.eventTime} ms after the sensor; lidClosed=${lidCover.closed}")
                lidCover.learnRotation(true)
            }
            // Repeats too: a held lid is shut, even if a release was misread.
            lidCover.close()
            return true
        }
        if (::lidCover.isInitialized && lidCover.closed) {
            // Shut, the Rotate hides its face buttons: one of them means the
            // lid is open again (its own key may have been missed asleep).
            if (event.repeatCount == 0 && RgRotate.opensLid(keyCode, event)) lidCover.open()
            else lidCover.awake()
            lidSwallowed.add(keyCode)
            return true
        }
        DSlotBuildBehavior.emulatorButton(keyCode)?.let { button ->
            if (event.repeatCount == 0) {
                wakeCarouselRender()
                nativeKey(button, true)
            }
            return true
        }
        if (isRetroidSlotKey(keyCode, event) || RgRotate.middleKey(keyCode, event)) {
            // The Retroid's round centre key sends BACK: there it is the
            // slot. button, with the KONKR top key's exact behaviour. So is
            // the RG Rotate's middle (BACK) button. Its round side button
            // (F10) is left to Android, which switches launchers with it.
            if (event.repeatCount == 0) {
                if (RgRotate.middleKey(keyCode, event)) {
                    rotateMiddleDown = true
                    rotateMiddleHeld = false
                    uiHandler.removeCallbacks(rotateMiddleHold)
                    uiHandler.postDelayed(rotateMiddleHold, RgRotate.HOLD_MS)
                }
                // Stage the key before waking a dozing shelf: no stale frame.
                nativeKey(KeyEvent.KEYCODE_BUTTON_MODE, true)
                wakeCarouselRender()
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            onBackPressed()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_MODE && event.repeatCount == 0) {
            DSlotLog.i(TAG, "KONKR MENU BTN_MODE down: Android code=" + keyCode +
                " scan=" + event.scanCode + " device=" + event.deviceId)
        }
        // START / SELECT on the shelf are now rendered by Slot itself.
        // Log any otherwise unrecognized physical key so the KONKR's top-round
        // key can be mapped from real device evidence, not a guessed keycode.
        if (!readsKey(keyCode)) {
            if (event.repeatCount == 0) {
                DSlotLog.i(TAG, "Unmapped hardware key down: code=" + keyCode +
                    " name=" + KeyEvent.keyCodeToString(keyCode) +
                    " device=" + event.deviceId + " scan=" + event.scanCode)
            }
            return super.onKeyDown(keyCode, event)
        }
        if (event.repeatCount == 0) {
            wakeCarouselRender()
            sendKey(event, keyCode, true, fromStick(event))
        }
        return true
    }

    /** A controller's own device, or null for a key that has none (virtual). */
    private fun controllerOf(event: InputEvent): InputDevice? {
        val device = event.device ?: return null
        return if (device.isVirtual || event.deviceId <= 0) null else device
    }

    private fun isController(device: InputDevice): Boolean {
        val sources = device.sources
        return !device.isVirtual && (
            (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (sources and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD)
    }

    /** Tell slot. every controller connected now. The handheld's own input
     *  devices are all one controller, "builtin"; any other is known by its
     *  descriptor, which stays the same when it reconnects. */
    private fun pushControllers() {
        val list = JSONArray()
        knownControllers.clear()
        for (id in InputDevice.getDeviceIds()) {
            val device = InputDevice.getDevice(id) ?: continue
            if (!isController(device)) continue
            knownControllers.add(id)
            list.put(JSONObject()
                .put("id", id)
                .put("name", device.name ?: "Controller")
                .put("fp", if (isBuiltIn(device)) "builtin" else device.descriptor)
                // L3 / R3 (stick clicks): the Hotkeys page offers them only if present.
                .put("sticks", device.hasKeys(KeyEvent.KEYCODE_BUTTON_THUMBL,
                    KeyEvent.KEYCODE_BUTTON_THUMBR).all { it })
                // C and Z (six-button pads): Systems' Controls offer a C / Z row.
                .put("cz", device.hasKeys(KeyEvent.KEYCODE_BUTTON_C,
                    KeyEvent.KEYCODE_BUTTON_Z).all { it }))
        }
        nativeControllers(list.toString())
    }

    /** The handheld's own controls. Some report as external: the KONKR's
     *  are an internal USB "Microsoft X-box 360 pad" (045e:028e, dumpsys
     *  input 2026-11-06), and a Retroid's may be too. Anbernic's (the RG
     *  Rotate's) is an external "Retrogame_Joypad" (Siham 2026-11-15). */
    private fun isBuiltIn(device: InputDevice): Boolean =
        !device.isExternal ||
            (device.vendorId == 0x045e && device.productId == 0x028e) ||
            device.name.orEmpty().contains("Retroid", ignoreCase = true) ||
            device.name.orEmpty().equals("Retrogame_Joypad", ignoreCase = true)

    /** A key (or hat direction) of a controller: to Settings > Controls. */
    private fun sendKey(event: InputEvent, code: Int, pressed: Boolean, stick: Boolean = false) {
        val device = controllerOf(event)
        if (device == null) {
            nativeKey(code, pressed)
            return
        }
        if (event.deviceId !in knownControllers && isController(device)) pushControllers()
        nativePadKey(event.deviceId, code, pressed, stick)
    }

    /** A D-pad key Android made from a controller's left stick. */
    private fun fromStick(event: KeyEvent): Boolean =
        (event.flags and KeyEvent.FLAG_FALLBACK) != 0 &&
            event.keyCode in DPAD_KEYS

    /** Keys slot. reads: its own, plus any gamepad button a controller may
     *  send instead (C, Z, 1-16...), which Settings > Controls can map. */
    private fun readsKey(keyCode: Int): Boolean =
        keyCode in BUTTONS || KeyEvent.isGamepadButton(keyCode)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // RG Rotate: holding the middle button sends Android Home, which
        // brings back slot. (the home app). That hold is the slot. button's.
        val home = intent.hasCategory(Intent.CATEGORY_HOME) ||
            intent.getBooleanExtra(DSlotHomeActivity.EXTRA_HOME, false)
        if (rotateMiddleDown && home) {
            rotateMiddleDown = false
            uiHandler.removeCallbacks(rotateMiddleHold)
            if (!rotateMiddleHeld) nativeSlotButtonReleased(true)
            rotateMiddleHeld = false
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (::lidCover.isInitialized && lidCover.closed) {
            lidCover.awake()
            return true
        }
        if (pullDown(event)) return true
        sendTouch(event)
        return super.dispatchTouchEvent(event)
    }

    /** A finger from the top edge pulling down opens Quick Settings
     *  (QuickPanel), as a phone's shade does. The shelf hears the touch
     *  until the pull is sure, then a cancel. */
    private var pullFrom = -1f
    /** A tap on the status corner (clock, battery) opens it too, as
     *  Cocoon's status icons do. */
    private var cornerAt: Pair<Float, Float>? = null
    private var cornerTime = 0L
    private fun pullDown(event: MotionEvent): Boolean {
        val h = window.decorView.height.toFloat()
        val w = window.decorView.width.toFloat()
        if (h <= 0f) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pullFrom = if (event.y < h * 0.06f && !QuickPanel.isOpen()) event.y else -1f
                cornerAt = if (event.y < h * 0.09f && event.x > w * 0.68f && !QuickPanel.isOpen())
                    event.x to event.y else null
                cornerTime = event.eventTime
            }
            MotionEvent.ACTION_UP -> {
                val at = cornerAt
                cornerAt = null
                val slop = h * 0.03f
                if (at != null && Math.abs(event.x - at.first) < slop && Math.abs(event.y - at.second) < slop &&
                    event.eventTime - cornerTime < 450L) {
                    pullFrom = -1f
                    if (::view.isInitialized) nativeTouch(3, 0f, 0f, event.eventTime)
                    try { QuickPanel.open(this) { nativeExternalReturn() } }
                    catch (error: Exception) { DSlotLog.e(TAG, "Cannot open Quick Settings", error) }
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> if (pullFrom >= 0f && event.y - pullFrom > h * 0.12f) {
                pullFrom = -1f
                if (::view.isInitialized) nativeTouch(3, 0f, 0f, event.eventTime)
                try { QuickPanel.open(this) { nativeExternalReturn() } }
                catch (error: Exception) { DSlotLog.e(TAG, "Cannot open Quick Settings", error) }
                return true
            }
            MotionEvent.ACTION_CANCEL -> { pullFrom = -1f; cornerAt = null }
        }
        if (event.actionMasked == MotionEvent.ACTION_UP) pullFrom = -1f
        return false
    }

    /** Touch on the carousel (runtime/touch.rs): one finger, its position
     *  from 0 to 1 across the view. The native side ignores it anywhere but
     *  on the carousel and in a PokeDaisy game (its touchscreen). A second
     *  finger cancels. */
    private fun sendTouch(event: MotionEvent) {
        if (!::view.isInitialized) return
        val w = view.surfaceView.width.toFloat()
        val h = view.surfaceView.height.toFloat()
        if (w <= 0f || h <= 0f) return
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> 0
            MotionEvent.ACTION_MOVE -> 1
            MotionEvent.ACTION_UP -> 2
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> 3
            else -> return
        }
        if (action == 1) {
            // Android batches moves to the frame: its samples in between
            // keep a fling's speed exact.
            for (i in 0 until event.historySize) {
                nativeTouch(1, event.getHistoricalX(0, i) / w,
                    event.getHistoricalY(0, i) / h, event.getHistoricalEventTime(i))
            }
        }
        nativeTouch(action, event.getX(0) / w, event.getY(0) / h, event.eventTime)
        wakeCarouselRender()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::view.isInitialized) requestUnbufferedJoystick()
    }

    // Android batches joystick motion to the next UI frame; RetroArch's
    // input queue reads it as soon as it arrives. Do the same for a D-pad
    // that reports as a hat. The request only counts once the views are in
    // the window and follows the focused view, so it is renewed whenever
    // the window gains focus, on both the game view and the window root.
    private fun requestUnbufferedJoystick() {
        for (target in listOf<View>(view.surfaceView, window.decorView)) {
            target.requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_NONE)
            target.requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_JOYSTICK)
        }
    }

    // A D-pad reporting as a hat (ABS_HAT0X/Y) reaches Android as joystick
    // motion, which the framework only turns into DPAD keys afterwards.
    // RetroArch reads the hat axes itself: so does slot., with no detour.
    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val device = event.device
        if (event.action != MotionEvent.ACTION_MOVE ||
            !event.isFromSource(InputDevice.SOURCE_JOYSTICK) ||
            device?.getMotionRange(MotionEvent.AXIS_HAT_X) == null
        ) return super.onGenericMotionEvent(event)
        fun axis(value: Float) = if (value <= -0.5f) -1 else if (value >= 0.5f) 1 else 0
        val x = axis(event.getAxisValue(MotionEvent.AXIS_HAT_X))
        val y = axis(event.getAxisValue(MotionEvent.AXIS_HAT_Y))
        val hat = hats.getOrPut(event.deviceId) { IntArray(2) }
        val hatX = hat[0]
        val hatY = hat[1]
        if (x != hatX || y != hatY) {
            wakeCarouselRender()
            if (x != hatX) {
                if (hatX < 0) sendKey(event, KeyEvent.KEYCODE_DPAD_LEFT, false)
                if (hatX > 0) sendKey(event, KeyEvent.KEYCODE_DPAD_RIGHT, false)
                if (x < 0) sendKey(event, KeyEvent.KEYCODE_DPAD_LEFT, true)
                if (x > 0) sendKey(event, KeyEvent.KEYCODE_DPAD_RIGHT, true)
                hat[0] = x
            }
            if (y != hatY) {
                if (hatY < 0) sendKey(event, KeyEvent.KEYCODE_DPAD_UP, false)
                if (hatY > 0) sendKey(event, KeyEvent.KEYCODE_DPAD_DOWN, false)
                if (y < 0) sendKey(event, KeyEvent.KEYCODE_DPAD_UP, true)
                if (y > 0) sendKey(event, KeyEvent.KEYCODE_DPAD_DOWN, true)
                hat[1] = y
            }
        }
        // A stick on the same device still goes through Android's own
        // stick-to-DPAD conversion; the hat state above is idempotent.
        // That conversion only releases a direction once it sees the stick
        // back under the threshold, so the first event after a move is
        // forwarded too, or the direction stays held.
        val stickMoved = Math.abs(event.getAxisValue(MotionEvent.AXIS_X)) >= 0.5f ||
            Math.abs(event.getAxisValue(MotionEvent.AXIS_Y)) >= 0.5f
        val forward = stickMoved || stickForwarded
        stickForwarded = stickMoved
        return if (forward) super.onGenericMotionEvent(event) else true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (RgRotate.lidKey(keyCode, event) && ::lidCover.isInitialized) {
            // Android cancels the held lid key when slot. loses focus (the
            // lock screen taking over at sleep): that release is not the
            // lid opening (2.4.0-menus9 on Siham's Rotate, 2026-11-14).
            if (event.isCanceled) {
                DSlotLog.i(TAG, "Rotate: canceled lid release ignored, still closed")
                return true
            }
            val now = SystemClock.uptimeMillis()
            DSlotLog.i(TAG, "Rotate: [$now] lid key up, ${now - event.eventTime} ms after the sensor")
            lidCover.open()
            lidCover.learnRotation(false)
            return true
        }
        if (lidSwallowed.remove(keyCode)) return true
        DSlotBuildBehavior.emulatorButton(keyCode)?.let { button ->
            wakeCarouselRender()
            nativeKey(button, false)
            return true
        }
        if (isRetroidSlotKey(keyCode, event) || RgRotate.middleKey(keyCode, event)) {
            wakeCarouselRender()
            val middle = RgRotate.middleKey(keyCode, event)
            if (middle) {
                rotateMiddleDown = false
                uiHandler.removeCallbacks(rotateMiddleHold)
                // Already ejected by the hold: the release is nothing more.
                if (rotateMiddleHeld) {
                    rotateMiddleHeld = false
                    return true
                }
            }
            if (event.isCanceled) {
                // The system took a long press (RG Rotate): no tap. The
                // middle button's is the slot. button held: eject.
                nativeSlotButtonReleased(middle)
            } else {
                nativeKey(KeyEvent.KEYCODE_BUTTON_MODE, false)
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK) return true
        if (keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {
            DSlotLog.i(TAG, "KONKR MENU BTN_MODE up: Android code=" + keyCode)
        }
        if (!readsKey(keyCode)) return super.onKeyUp(keyCode, event)
        wakeCarouselRender()
        sendKey(event, keyCode, false, fromStick(event))
        return true
    }

    /** BACK from a Retroid's built-in controller, not the navigation bar. */
    private fun isRetroidSlotKey(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_BACK) return false
        val device = event.device ?: return false
        return !device.isVirtual && device.name.contains("Retroid", ignoreCase = true)
    }

    @Deprecated("Android 12 back key")
    override fun onBackPressed() {
        wakeCarouselRender()
        nativeKey(KeyEvent.KEYCODE_BUTTON_B, true)
        nativeKey(KeyEvent.KEYCODE_BUTTON_B, false)
    }

    private fun loadGameFromSaf(rawUri: String) {
        val uri = try { Uri.parse(rawUri) } catch (_: Exception) {
            nativeGameError(rawUri, "Invalid ROM URI")
            return
        }
        val queuedAt = SystemClock.elapsedRealtime()
        LaunchBoost.loadUp()
        gameLoader.execute {
            LaunchBoost.join(this@MainActivity)
            LaunchBoost.loadUp()
            val launchStart = SystemClock.elapsedRealtime()
            val queueWait = launchStart - queuedAt
            if (queueWait > 20) {
                DSlotLog.i(TAG, "Slot launch queue delay: ${queueWait}ms (waiting for the game loader)")
            }
            // Which step failed, for the message on screen (runtime.rs).
            val step = "rom"
            try {
                // Document-provider IDs may contain the complete tree path:
                // keep only the terminal basename, never a provider path or
                // colon prefix.
                // A Neo Geo game found both as a set (.zip) and as a .neo is
                // one cart, its .zip's (Siham 2026-11-28): on Geolith the
                // .neo is read, everything else stays the cart's.
                val twin = if (nativeCoreForUri(rawUri) == "geolith")
                    nativeTwinUri(rawUri).takeIf { it.isNotEmpty() }?.let { text ->
                        try { Uri.parse(text) } catch (_: Exception) { null }
                    } else null
                val source = twin ?: uri
                val name = source.lastPathSegment.orEmpty().substringAfterLast('/')
                // SAF ZIPs contain an actual cartridge: the embedded
                // extension names the system.
                // A Neo Geo set is the whole ZIP: on its shelf FinalBurn Neo
                // plays it (the native side imposes it), else its first chip
                // names it.
                val neoGeoSet = RomSource.isContainer(name) && nativeCoreForUri(rawUri) == "fbneo"
                val ext = if (neoGeoSet) Systems.NEOGEO_SET else if (RomSource.isContainer(name)) {
                    try {
                        contentResolver.openInputStream(source)?.use { input ->
                            RomSource.inspect(input, name).extension
                        } ?: error("Cannot inspect cartridge ZIP")
                    } catch (_: RomSource.NeoGeoSet) { Systems.NEOGEO_SET }
                } else name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
                require(ext in Systems.ROM_EXTENSIONS || ext == Systems.NEOGEO_SET) { "Unsupported ROM type" }
                // Apps > Emulators: every system plays in the player's own
                // RetroArch or a standalone emulator, with its own settings
                // and folders. A disc image's system is its shelf's, which
                // the native side knows (its folder named it).
                val platform = if (Systems.folderDecided(ext))
                    Systems.platformForCore(nativeCoreForUri(rawUri)) ?: RetroArchLaunch.platformForExt(ext)
                else RetroArchLaunch.platformForExt(ext)
                if (platform == null) {
                    nativeGameError(rawUri, "say:Install an emulator for this system, then choose it in Apps > Emulators.")
                    return@execute
                }
                // The game's own emulator (LAUNCH WITH), by its portable key.
                val launchKey = GameKeys.key(rawUri)
                val core = nativeCoreForUri(rawUri)
                // Sync Saves with RomM: the server's newer save, while the cart seats.
                val saveSync = externalSavesBefore(rawUri, source, name, platform)
                // The cart seats first: the insert animation plays out
                // on the shelf before the emulator covers the screen.
                val seatLeft = EXTERNAL_INSERT_MS - (SystemClock.elapsedRealtime() - queuedAt)
                if (seatLeft > 0) try { Thread.sleep(seatLeft) } catch (_: InterruptedException) { }
                RommExternalSaves.await(saveSync?.second)
                // The Guide page up on a dual-screen handheld: the game's
                // guide opens on the second screen beside it, BEFORE the
                // emulator, so the emulator's screen is the one Android
                // gives the controller (the last one started). A guide
                // already up for this game stays, at its place.
                val game = SecondScreenArt.gameName(rawUri)
                // Every game gets the second screen's in-game tabs (Game,
                // Guide, and Controls in RetroArch), unless its emulator
                // draws on both screens.
                val guideBeside = SecondScreen.enabled(this@MainActivity) &&
                    SecondScreen.available(this@MainActivity) &&
                    !RetroArchLaunch.drawsBothScreens(this@MainActivity, platform, launchKey) &&
                    !GuideActivity.isOpenFor(game)
                val inRetroArch = RetroArchLaunch.usesRetroArch(this@MainActivity, platform, launchKey)
                val besideTab = GuideActivity.besideTab(this@MainActivity, SecondScreen.guideWanted(this@MainActivity))
                val system = RetroArchLaunch.SYSTEM_NAMES.firstOrNull { it.first == platform }?.second.orEmpty()
                val sent = java.util.concurrent.CountDownLatch(1)
                var problem: String? = null
                // A game on several discs: the disc LAUNCH WITH chose.
                val (discSource, discName) = try { Discs.toLaunch(this@MainActivity, source, name, launchKey) }
                    catch (_: Exception) { source to name }
                runOnUiThread {
                    if (guideBeside) GuideActivity.open(this@MainActivity, game, system, besideGame = true,
                        uri = rawUri, platform = platform, retroArch = inRetroArch, tab = besideTab)
                    problem = RetroArchLaunch.launch(this@MainActivity, discSource, discName, platform, core, launchKey)
                    // The cart stays in while the game plays elsewhere,
                    // and ejects on the shelf when D-Slot comes back.
                    if (problem == null) {
                        externalGame = rawUri
                        externalSaveGame = saveSync?.first
                        externalPlayStarted(rawUri)
                        uiHandler.removeCallbacks(externalGameFallback)
                        uiHandler.postDelayed(externalGameFallback, 5_000L)
                    }
                    sent.countDown()
                }
                sent.await(10L, TimeUnit.SECONDS)
                val why = problem
                if (why != null) nativeGameError(rawUri, "say:$why")
            } catch (error: Exception) {
                DSlotLog.e(TAG, "Could not prepare ROM ($step)", error)
                nativeGameError(rawUri, "$step: " + (error.message ?: "Cannot open ROM"))
            }
        }
    }

    /** Label passes run on the carousel, never in a game. */
    private fun autoLabelsMayRun(): Boolean =
        resumed && !isDestroyed

    internal fun requestArtworkRefresh() {
        manualArtworkRefresh.set(true)
        artworkRefreshRequested.set(true)
        startAutoCartLabels()
    }

    /** The slot. folder's labels are in: those still missing are looked for. */
    internal fun folderArtworkIn() {
        uiHandler.removeCallbacks(labelsAfterFolder)
        startAutoCartLabels()
    }
    private val labelsAfterFolder = Runnable { startAutoCartLabels() }

    private fun startAutoCartLabels() {
        if (!autoLabelsMayRun()) return
        if (!ArtworkOptions.enabled(this, "labels") ||
            !ArtworkOptions.network(this, manualArtworkRefresh.get())) return
        // A new handheld's labels come from its slot. folder first; only
        // those it hasn't are searched for (3.0.1-beta11).
        if (!slotFolder.artworkSettled()) {
            Log.i("DSlotAutoLabels", "Deferred: the D-Slot folder's labels are still coming in")
            uiHandler.removeCallbacks(labelsAfterFolder)
            uiHandler.postDelayed(labelsAfterFolder, 30_000L)
            return
        }
        if (!autoLabelsRunning.compareAndSet(false, true)) {
            // A short Studio visit may return before the previous worker exits.
            autoLabelsRestartRequested.set(true)
            if (!autoLabelsRunning.compareAndSet(false, true)) return
        }
        autoLabelsRestartRequested.set(false)
        try {
            autoLabelsWorker.execute {
                var anotherBatch = false
                var passesFinished = false
                val artworkRevision = PortableArtwork.revision()
                // Only a pass that has carts to look at shows or reports
                // anything: one that finds nothing to do stays silent, not
                // "LABELS 2/2" again from the last pass's count (beta41).
                AutoCartLabelDiagnostics.passBegins()
                if (autoLabelsChainBase < 0) {
                    autoLabelsChainBase = AutoCartLabelDiagnostics.snapshot().saved
                }
                try {
                    val manager = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager
                    val caps = manager?.getNetworkCapabilities(manager.activeNetwork)
                    if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true) {
                        Log.i("DSlotAutoLabels", "Deferred: Android default Internet network is not validated")
                        if (manualArtworkRefresh.get() && manualOfflineNotice.compareAndSet(false, true)) uiHandler.post {
                            if (!isDestroyed && resumed) DSlotToast.makeText(this,
                                "Library scanned. Labels when online.", Toast.LENGTH_SHORT).show()
                        }
                        return@execute
                    }
                    // Exactly the production 1.2.0 callback: enqueue a
                    // successful saved label for an idle carousel repaint.
                    // Status/UI snapshots are completely separate.
                    val keepGoing = { autoLabelsMayRun() && ArtworkOptions.enabled(this, "labels") &&
                        (manualArtworkRefresh.get() || ArtworkOptions.enabled(this, "auto")) }
                    if (artworkRefreshRequested.getAndSet(false)) {
                        PortableArtwork.beginRefresh(applicationContext)
                        AutoCartLabels.resetForRefresh()
                        HomeCartLabels.resetForRefresh()
                        autoLabelsOwnPassDone = false
                        val shelves = CartStudioCatalog.games(applicationContext).map { it.platform }.toSet()
                        if (!DSlotArtSet.refreshLibrary(applicationContext, shelves, keepGoing)) {
                            artworkRefreshRequested.set(true)
                            return@execute
                        }
                        ArtNames.forget()
                        val required = shelves.toMutableSet()
                        if (Systems.GB in required || Systems.GBC in required) { required.add(Systems.GB); required.add(Systems.GBC) }
                        manualCatalogueFailed.set(!DSlotArtSet.hasFreshIndexes(applicationContext, required.toList()))
                    }
                    val savedLabel: (String) -> Unit = { uri ->
                        autoLabelUpdates.add(uri)
                        autoLabelsNeedSync.set(true)
                        labelsSinceCheckpoint++
                        // Overlap the first copy with scraping, not with game
                        // launch. At most one intermediate copy in flight.
                        if (labelsSinceCheckpoint >= 128 && artworkCheckpointRunning.compareAndSet(false, true)) {
                            labelsSinceCheckpoint = 0
                            slotFolder.syncArtwork(pull = false) { ok ->
                                if (!ok) autoLabelsNeedSync.set(true)
                                artworkCheckpointRunning.set(false)
                            }
                        }
                    }
                    // PICO-8 carts carry their labels: no network needed.
                    Pico8Labels.fill(applicationContext, shouldContinue = keepGoing, onSaved = savedLabel)
                    HomeCartLabels.announce(applicationContext)
                    if (!autoLabelsOwnPassDone) {
                        // Both catalogue families precede slow external fallback.
                        val focus = ArtworkPriority.focus(applicationContext)
                        val platform = CartStudioCatalog.games(applicationContext)
                            .firstOrNull { it.uri == focus }?.platform
                        if (platform != null && platform in Systems.HOME_PLATFORMS) {
                            HomeCartLabels.fill(applicationContext, keepGoing, savedLabel, ownOnly = true)
                            AutoCartLabels.fill(applicationContext, keepGoing, savedLabel, ownOnly = true)
                        } else {
                            AutoCartLabels.fill(applicationContext, keepGoing, savedLabel, ownOnly = true)
                            HomeCartLabels.fill(applicationContext, keepGoing, savedLabel, ownOnly = true)
                        }
                        autoLabelsOwnPassDone = keepGoing()
                    }
                    // Existing permissive matching and paced sources.
                    anotherBatch = AutoCartLabels.fill(applicationContext, keepGoing, savedLabel)
                    anotherBatch = HomeCartLabels.fill(applicationContext, keepGoing, savedLabel) || anotherBatch
                    passesFinished = keepGoing()
                } catch (error: Exception) {
                    Log.w("DSlotAutoLabels", "Automatic artwork deferred", error)
                } finally {
                    autoLabelsRunning.set(false)
                    val recheck = autoLabelsRestartRequested.getAndSet(false)
                    val report = AutoCartLabelDiagnostics.snapshot()
                    val added = (report.saved - autoLabelsChainBase.coerceAtLeast(0)).coerceAtLeast(0)
                    if (!anotherBatch && !recheck) autoLabelsChainBase = -1
                    if (!anotherBatch || recheck || !autoLabelsMayRun()) autoLabelsOwnPassDone = false
                    val progressKey = (report.checked.toLong() shl 32) or report.saved.toLong()
                    if (anotherBatch && !recheck) {
                        // A batch that moved nothing on: only retries wait.
                        if (progressKey == autoLabelsLastProgress && !autoLabelsQuiet) {
                            autoLabelsQuiet = true
                            uiHandler.post {
                                if (::autoLabelIndicator.isInitialized) {
                                    if (resumed && !isDestroyed)
                                        autoLabelIndicator.finished(added)
                                    else autoLabelIndicator.hide()
                                }
                            }
                        } else if (progressKey != autoLabelsLastProgress) autoLabelsQuiet = false
                        autoLabelsLastProgress = progressKey
                    } else {
                        autoLabelsLastProgress = -1L
                        autoLabelsQuiet = false
                    }
                    if (!anotherBatch && !recheck && report.total > 0
                            && AutoCartLabelDiagnostics.passLooked) {
                        Log.i("DSlotAutoLabels",
                            "ART_SUMMARY examined=${report.checked}/${report.total} " +
                                "saved=${report.saved} not_found=${report.notFound} " +
                                "network_error=${report.networkError} " +
                                "invalid_artwork=${report.invalidArtwork} " +
                                "other_error=${report.otherError}")
                        uiHandler.post {
                            if (::autoLabelIndicator.isInitialized) {
                                if (resumed && !isDestroyed)
                                    autoLabelIndicator.finished(added)
                                else autoLabelIndicator.hide()
                            }
                        }
                    } else if (!anotherBatch && !recheck) {
                        // No indexed ROMs or network yet: never leave an
                        // old spinner visible while the worker is stopped.
                        uiHandler.post {
                            if (::autoLabelIndicator.isInitialized) autoLabelIndicator.hide()
                        }
                    }
                    if (PortableArtwork.revision() != artworkRevision) autoLabelsNeedSync.set(true)
                    // Keep changes together through the retry chain; a pause
                    // already has its normal outgoing sync. Only the artwork
                    // directories are walked after a completed search.
                    val finished = passesFinished && !anotherBatch && !recheck &&
                        !artworkRefreshRequested.get()
                    if (finished) {
                        AutoCartLabels.clearOwnPass()
                        HomeCartLabels.clearOwnPass()
                    }
                    if (finished && !isDestroyed) {
                        val manual = manualArtworkRefresh.getAndSet(false)
                        val serial = manualRefreshSerial.get()
                        val dirty = autoLabelsNeedSync.getAndSet(false)
                        val complete: (Boolean) -> Unit = { ok ->
                            if (!ok) autoLabelsNeedSync.set(true)
                            if (manual && !isDestroyed) try {
                                // BIOS reconciliation was queued before the scan.
                                gameLoader.execute {
                                    uiHandler.post {
                                        if (!isDestroyed && resumed && !manualArtworkRefresh.get() &&
                                            manualRefreshSerial.get() == serial) {
                                            val errors = report.networkError + report.otherError
                                            val message = when {
                                                !ok -> "Library scanned. Folder sync pending."
                                                manualCatalogueFailed.get() || errors > 0 -> "Library scanned. Some labels unchecked."
                                                else -> "Library is up to date."
                                            }
                                            DSlotToast.makeText(this, message, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            } catch (_: java.util.concurrent.RejectedExecutionException) { }
                        }
                        if (dirty) slotFolder.syncArtwork(pull = autoLabelsMayRun(), asked = manual, finished = complete)
                        else complete(true)
                    }
                    if ((anotherBatch || recheck) && autoLabelsMayRun()) {
                        // A pause between bounded batches prevents continuous
                        // ROM reads and leaves the carousel's render thread free.
                        // Wait until the earliest bounded network/DAT
                        // retry is due. Fresh unchecked ROMs follow one
                        // second after the previous batch.
                        uiHandler.postDelayed({ startAutoCartLabels() },
                            AutoCartLabels.nextBatchDelayMs())
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            autoLabelsRunning.set(false)
        }
    }

    /** The clock and battery now (the Rotate woken shut: no old time). */
    internal fun refreshSystemStatus() {
        lastStatusPoll = -15000L
        pollSystemStatus()
    }

    private fun pollSystemStatus() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastStatusPoll < 15000L) return
        lastStatusPoll = now
        // PR #2 by Its-TroyM: JNI passes locale-independent 24h ASCII;
        // Slot's native saved preference handles 12h AM/PM presentation.
        val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT)
            .format(java.util.Date())
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) (100 * level / scale).coerceIn(0, 100)
            else -1
        val state = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        // Some handhelds (the Retroid Pocket Classic) report NOT_CHARGING or
        // DISCHARGING while on a weak USB port: plugged in counts as charging.
        val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val charging = state == BatteryManager.BATTERY_STATUS_CHARGING ||
            state == BatteryManager.BATTERY_STATUS_FULL || plugged != 0
        nativeSystemDate(java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault())
            .format(java.util.Date()))
        nativeSystemStatus(clock, percent, charging)

    }

    private fun refreshLibrary() {
        val saved = getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null)
        if (saved == null) {
            DSlotToast.makeText(this, "Choose your ROM folder first.", Toast.LENGTH_SHORT).show()
            openRomFolderPicker()
            return
        }
        val uri = Uri.parse(saved)
        if (contentResolver.persistedUriPermissions.none { it.uri == uri && it.isReadPermission }) {
            DSlotToast.makeText(this, "ROM folder access lost. Choose it again.", Toast.LENGTH_SHORT).show()
            openRomFolderPicker()
            return
        }
        manualRefreshSerial.incrementAndGet()
        manualCatalogueFailed.set(false)
        manualOfflineNotice.set(false)
        scanFolder(uri, refreshArtwork = true)
    }

    /** `fromWizard`: the setup wizard's, which keeps the shelf waiting. */
    private fun openSharedFolderPicker(requestCode: Int, fromWizard: Boolean = false): Boolean {
        check(requestCode == SAVE_REQUEST || requestCode == STATE_REQUEST)
        DSlotBuildBehavior.externalFolderRestrictionMessage(packageName)?.let { restriction ->
            if (!fromWizard) nativeExternalReturn()
            DSlotToast.makeText(this, restriction, Toast.LENGTH_LONG).show()
            return false
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, requestCode)
        } catch (error: ActivityNotFoundException) {
            if (!fromWizard) nativeExternalReturn()
            DSlotToast.makeText(this, "Couldn't open the folder picker.", Toast.LENGTH_LONG).show()
            return false
        }
        return true
    }

    /** `fromWizard`: the setup wizard's, which keeps the shelf waiting. */
    private fun openRomFolderPicker(initial: Uri? = null, fromWizard: Boolean = false): Boolean {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            // Writable since 2.3: RomM saves the games it downloads there.
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
            if (initial != null) putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, initial)
            // Opens on the folder chosen before, to choose it again.
            else getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null)?.let { saved ->
                try {
                    val tree = Uri.parse(saved)
                    putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                        android.provider.DocumentsContract.buildDocumentUriUsingTree(tree,
                            android.provider.DocumentsContract.getTreeDocumentId(tree)))
                } catch (_: Exception) {}
            }
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, FOLDER_REQUEST)
        } catch (error: ActivityNotFoundException) {
            if (!fromWizard) {
                nativeExternalReturn()
                nativeSetShelfStatus(shelfPickerError)
            }
            DSlotLog.w(TAG, "Android folder picker unavailable", error)
            return false
        }
        return true
    }

    private fun openVisualPicker(kind: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (kind == THEME_REQUEST) "text/plain" else "image/png"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, kind)
        } catch (error: ActivityNotFoundException) {
            nativeExternalReturn()
            DSlotToast.makeText(this, "Couldn't open the file picker.", Toast.LENGTH_LONG).show()
        }
    }

    /** About's X (#107): Android's "save as" page for slot.'s logs; About
     *  stays behind it. */
    private fun exportLogs() {
        nativeExternalBegin()
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(LogExport.intent(), LogExport.REQUEST)
        } catch (error: ActivityNotFoundException) {
            nativeExternalReturn()
            DSlotToast.makeText(this, "Couldn't open the file picker.", Toast.LENGTH_LONG).show()
        }
    }

    private fun visualFile(kind: Int): File {
        if (kind == THEME_REQUEST) return File(filesDir, "Config/theme.txt")
        // While the Shelf wallpaper is picked, import/delete acts on the
        // current shelf's own file (GBA.png, GB.png, GBC.png, Recents.png,
        // Favorites.png); otherwise on the single custom wallpaper.
        val target = nativeWallpaperTarget()
            ?.takeIf { WALLPAPER_TARGET_NAME.matches(it) } ?: "user.png"
        return File(filesDir, "Wallpapers/$target")
    }

    private fun resetVisualFile(kind: Int) {
        val file = visualFile(kind)
        if (file.exists() && !file.delete()) {
            DSlotToast.makeText(this, "Couldn't remove wallpaper. Try again.", Toast.LENGTH_LONG).show()
            return
        }
        nativeReloadVisualAssets()
    }

    private fun importVisualFile(kind: Int, uri: Uri) {
        try {
            val maxBytes = if (kind == THEME_REQUEST) 64 * 1024 else 6 * 1024 * 1024
            val bytes = contentResolver.openInputStream(uri)?.use { stream ->
                val output = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val count = stream.read(chunk)
                    if (count < 0) break
                    if (output.size() + count > maxBytes) {
                        throw IllegalArgumentException("Selected file is too large")
                    }
                    output.write(chunk, 0, count)
                }
                output.toByteArray()
            } ?: throw IllegalArgumentException("Selected file could not be opened")
            if (kind == WALLPAPER_REQUEST) {
                val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
                require(bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(png)) {
                    "Wallpaper must be a PNG up to 4096 × 4096."
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                require(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096) {
                    "Wallpaper must be a PNG up to 4096 × 4096."
                }
            }
            val target = visualFile(kind)
            target.parentFile?.mkdirs()
            val atomic = AtomicFile(target)
            val output = atomic.startWrite()
            try {
                output.write(bytes)
                atomic.finishWrite(output)
            } catch (error: Exception) {
                atomic.failWrite(output)
                throw error
            }
            nativeReloadVisualAssets()
            DSlotToast.makeText(this, "Wallpaper updated.", Toast.LENGTH_SHORT).show()
        } catch (error: Exception) {
            DSlotLog.e(TAG, "Cannot import Slot visual file", error)
            DSlotToast.makeText(this, error.message?.takeIf { it.startsWith("Wallpaper must") }
                ?: "Couldn't import this file.", Toast.LENGTH_LONG).show()
        }
    }

    private fun cartLabelFile(romUri: String): File =
        CartLabelPaths.file(filesDir, romUri)

    private var pendingStudioPictureUri: String? = null

    /** X on a cart opened the native Cart Studio: fetch its pictures. */
    private fun requestStudioArt() {
        val uri = nativePollCartLabelUri() ?: return
        studioArtWorker.execute {
            val art = ownStudioArt(uri)
            nativeStudioArt(uri, art.first, art.second, 0, "")
        }
    }

    /** A cart's own real label (as the automatic labels prepare it) and logo. */
    private fun ownStudioArt(uri: String): Pair<ByteArray?, ByteArray?> =
            try {
                val platform = CartStudioCatalog.games(applicationContext).firstOrNull { it.uri == uri }
                // The names Search game... searches, for the systems it may borrow from.
                val group = if (platform?.platform in Systems.HOME_PLATFORMS) listOfNotNull(platform?.platform)
                    else listOf(Systems.GB, Systems.GBC, Systems.GBA)
                group.forEach { DSlotArtSet.writeNames(applicationContext, it) }
                when {
                    platform == null -> null to null
                    platform.platform in Systems.HOME_PLATFORMS -> HomeCartLabels.studioArt(applicationContext, uri)
                    else -> AutoCartLabels.studioArt(applicationContext, platform)
                }
            } catch (error: Exception) {
                DSlotLog.w(TAG, "Cart Studio art unavailable", error)
                null to null
            }

    /** Search game... picked a game (kind 1): that game's label for the cart. */
    private fun requestStudioGameArt(kind: Int) {
        val request = nativePollCartLabelUri() ?: return
        val parts = request.split('\t')
        if (parts.size < 4) return
        val (uri, platform, crc, name) = parts
        studioArtWorker.execute {
            var real: ByteArray? = null
            var logo: ByteArray? = null
            try {
                val target = CartStudioCatalog.games(applicationContext).firstOrNull { it.uri == uri }
                val entries = DSlotArtSet.entries(applicationContext, platform, crc)
                if (target != null && entries != null) {
                    logo = entries.firstOrNull { it.type == "wheel" }
                        ?.let { DSlotArtSet.file(applicationContext, it) }?.let(DSlotArtSet::toPng)
                    real = if (target.platform in Systems.HOME_PLATFORMS) {
                        HomeCartLabels.studioGameLabel(applicationContext, uri, entries)
                    } else {
                        entries.firstOrNull { it.type == "support-texture" }
                            ?.let { DSlotArtSet.file(applicationContext, it) }?.let(DSlotArtSet::toPng)
                            ?.let { AutoCartLabels.cropPhysicalCartLabel(it, target.platform) }
                    }
                }
            } catch (error: Exception) {
                DSlotLog.w(TAG, "Another game's label unavailable", error)
            }
            nativeStudioArt(uri, real, logo, kind, name)
        }
    }

    /** Picture...: the Android picker, for the cart being edited. */
    private fun requestStudioPicture() {
        val uri = nativePollCartLabelUri() ?: return
        pendingStudioPictureUri = uri
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        @Suppress("DEPRECATION")
        try {
            returnFromSlotChild = true
            startActivityForResult(intent, STUDIO_PICTURE_REQUEST)
        } catch (error: Exception) {
            returnFromSlotChild = false
            pendingStudioPictureUri = null
            nativeExternalReturn()
            nativeStudioArt(uri, null, null, 2, "")
            DSlotToast.makeText(this, "Couldn't open your pictures.", Toast.LENGTH_SHORT).show()
        }
    }

    /** A picture the player chose: at most 2048 px, as PNG; opaque in the
     *  first slot (a whole label), with transparency in the second (a logo). */
    private fun studioPicture(cart: String, picture: Uri) {
        studioArtWorker.execute {
            var opaque: ByteArray? = null
            var transparent: ByteArray? = null
            try {
                val bytes = contentResolver.openInputStream(picture)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (out.size() + n > 24 * 1024 * 1024) error("Picture too large")
                        out.write(buffer, 0, n)
                    }
                    out.toByteArray()
                }
                if (bytes != null) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
                    if (bitmap != null) {
                        try {
                            val pixels = IntArray(bitmap.width * bitmap.height)
                            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                            val clear = bitmap.hasAlpha() && pixels.any { (it ushr 24) < 250 }
                            val out = java.io.ByteArrayOutputStream()
                            if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                                if (clear) transparent = out.toByteArray() else opaque = out.toByteArray()
                            }
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            } catch (error: Exception) {
                DSlotLog.w(TAG, "Cart Studio picture unreadable", error)
            }
            nativeStudioArt(cart, opaque, transparent, 2, "")
        }
    }

    private fun setStudioOverrides(json: String): Int =
        nativeSetLibrary(json).also {
            if (it >= 0) shelfCarts = it
        }

    private fun openCartLabelPicker() {
        val selected = nativePollCartLabelUri()
        if (selected.isNullOrBlank()) {
            DSlotToast.makeText(this, "Select a cartridge first.", Toast.LENGTH_SHORT).show()
            return
        }
        pendingCartLabelUri = selected
        openVisualPicker(LABEL_REQUEST)
    }

    private fun removeSelectedCartLabel() {
        val selected = nativePollCartLabelUri() ?: return
        val file = cartLabelFile(selected)
        if (file.exists() && !file.delete()) {
            DSlotToast.makeText(this, "Couldn't remove this label.", Toast.LENGTH_LONG).show()
            return
        }
        nativeReloadCartLabel(selected)
        DSlotToast.makeText(this, "Custom label removed.", Toast.LENGTH_SHORT).show()
    }

    private fun importCartLabel(source: Uri, romUri: String) {
        try {
            // Only standalone PNG artwork: not a ROM/BIOS folder or a
            // serialized game state. Decode bounds before storing it.
            val bytes = contentResolver.openInputStream(source)?.use { stream ->
                val output = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val count = stream.read(chunk)
                    if (count < 0) break
                    if (output.size() + count > 2 * 1024 * 1024) {
                        throw IllegalArgumentException("Cartridge label exceeds 2 MiB")
                    }
                    output.write(chunk, 0, count)
                }
                output.toByteArray()
            } ?: throw IllegalArgumentException("Cannot open label image")
            val signature = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
            require(bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(signature)) {
                "Labels must be a PNG up to 2048 × 2048."
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outWidth in 1..2048 && bounds.outHeight in 1..2048) {
                "Labels must be a PNG up to 2048 × 2048."
            }
            val target = cartLabelFile(romUri)
            target.parentFile?.mkdirs()
            val atomic = AtomicFile(target)
            val output = atomic.startWrite()
            try {
                output.write(bytes)
                atomic.finishWrite(output)
            } catch (error: Exception) {
                atomic.failWrite(output)
                throw error
            }
            nativeReloadCartLabel(romUri)
            DSlotToast.makeText(this, "Label updated.", Toast.LENGTH_SHORT).show()
        } catch (error: Exception) {
            DSlotLog.e(TAG, "Could not import cartridge label", error)
            DSlotToast.makeText(this, error.message?.takeIf { it.startsWith("Labels must") }
                ?: "Couldn't import this label.", Toast.LENGTH_LONG).show()
        }
    }

    private var afterInstallAccess: (() -> Unit)? = null
    internal fun requestAppInstallAccess(intent: Intent, resume: () -> Unit) {
        afterInstallAccess = resume
        startActivityForResult(intent, 46712)
    }

    @Deprecated("Android 12 SAF activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 46712) {
            val resume = afterInstallAccess
            afterInstallAccess = null
            resume?.let { uiHandler.post { it() } }
            return
        }
        // The setup wizard's picker: handled as Library's below, then the
        // wizard's step again (it keeps the shelf waiting until it closes).
        val forWizard = requestCode != 0 && requestCode == wizardRequest
        if (forWizard) {
            wizardRequest = 0
            uiHandler.post { setupWizard.pickerReturned() }
        }
        if (requestCode == EsdeMedia.REQUEST) {
            // ES-DE's folder, picked over Settings > Artwork (still open).
            EsdeMedia.picked(this, resultCode, data) { uri -> nativeReloadCartLabel(uri) }
            ArtworkSettings.refresh(this)
            return
        }
        if (requestCode == DSlotFolder.REQUEST) {
            wakeCarouselRender()
            slotFolder.picked(resultCode, data)
            return
        }
        if (requestCode == LogExport.REQUEST) {
            nativeExternalReturn()
            wakeCarouselRender()
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) {
                LogExport.write(this, uri, nativeJournal()) { saved ->
                    if (!isDestroyed) DSlotToast.makeText(this,
                        if (saved) "Logs saved." else "Couldn't save the logs.",
                        Toast.LENGTH_SHORT).show()
                }
            }
            return
        }
        if (requestCode in setOf(FOLDER_REQUEST, SAVE_REQUEST,
                THEME_REQUEST, WALLPAPER_REQUEST, LABEL_REQUEST, STUDIO_PICTURE_REQUEST)) {
            // A ROM folder chosen: back to the shelf, to see it fill.
            // Cancelled, or any other picker: back to its menu row.
            val chosen = resultCode == RESULT_OK && data?.data != null
            if (!forWizard) {
                if (chosen && requestCode == FOLDER_REQUEST) nativeExternalClose()
                else nativeExternalReturn()
            }
            wakeCarouselRender()
        }
        if (requestCode == STUDIO_PICTURE_REQUEST) {
            val cart = pendingStudioPictureUri
            pendingStudioPictureUri = null
            val picture = data?.data
            if (cart != null) {
                if (resultCode == RESULT_OK && picture != null) studioPicture(cart, picture)
                else nativeStudioArt(cart, null, null, 2, "")
            }
            return
        }
        if (requestCode == LABEL_REQUEST) {
            val selected = pendingCartLabelUri
            pendingCartLabelUri = null
            if (resultCode == RESULT_OK && selected != null) {
                data?.data?.let { importCartLabel(it, selected) }
            }
            return
        }
        if (requestCode == THEME_REQUEST || requestCode == WALLPAPER_REQUEST) {
            if (resultCode == RESULT_OK) data?.data?.let { importVisualFile(requestCode, it) }
            return
        }
        if (requestCode == FOLDER_REQUEST && (resultCode != RESULT_OK || data?.data == null)) {
            romm.folderCancelled()
        }
        if (requestCode !in setOf(FOLDER_REQUEST, SAVE_REQUEST) || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            val writable = requestCode == SAVE_REQUEST || requestCode == FOLDER_REQUEST
            val flags = if (writable) {
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            } else {
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            }
            try {
                contentResolver.takePersistableUriPermission(uri, flags)
            } catch (error: SecurityException) {
                // A ROM folder Android only lets slot. read still plays.
                if (requestCode != FOLDER_REQUEST) throw error
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            when (requestCode) {
                FOLDER_REQUEST -> {
                    val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
                    val same = prefs.getString(ROM_ROOT, null) == uri.toString()
                    prefs.edit().putString(ROM_ROOT, uri.toString()).apply()
                    // The same folder chosen again for RomM: only the right
                    // to write changed, the shelf stays as it is.
                    val forRomm = romm.folderChosen()
                    // From RomM the folder is often still empty: its own
                    // "games added" message speaks once the downloads land.
                    if (!(same && forRomm)) scanFolder(uri, quiet = forRomm, shown = true)
                }
                SAVE_REQUEST, STATE_REQUEST -> {
                    val key = if (requestCode == SAVE_REQUEST) SAVE_ROOT else STATE_ROOT
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putString(key, uri.toString()).apply()
                    val states = requestCode == STATE_REQUEST
                    val kind = if (states) "Save State" else "Save"
                    DSlotToast.makeText(this,
                        "Folder chosen. Copying ${if (states) "states" else "saves"}…",
                        Toast.LENGTH_LONG).show()
                    transferToFolder(uri, states)
                }
            }
        } catch (error: SecurityException) {
            if (requestCode == FOLDER_REQUEST) {
                nativeSetShelfStatus(shelfPermissionError)
            } else {
                DSlotToast.makeText(this, "Can't access folder. Select it again.", Toast.LENGTH_LONG).show()
            }
            DSlotLog.e(TAG, "Android folder permission error", error)
        }
    }

    /** A newly chosen save or state folder gets everything slot. keeps of
     *  that kind (RetroArchStorage.planTransfer / applyTransfer), on the game
     *  loader so no launch imports from or exports to the folder meanwhile.
     *  Where the folder already holds a different copy, the player chooses. */
    private fun transferToFolder(root: Uri, states: Boolean) {
        val noun = if (states) "state" else "save"
        gameLoader.execute {
            // Every game's copy to the folders first: the transfer sees
            // the saves as they are (3.2 perf, saveExports).
            awaitExports(null)
            val result = try {
                val plan = RetroArchStorage.planTransfer(applicationContext, root, states)
                val keepSlot = plan.different.isEmpty() ||
                    askTransferConflict(states, plan.different.map {
                        if (states) it.name.substringBefore(".state") else it.name.substringBeforeLast('.')
                    }.distinct().size)
                RetroArchStorage.applyTransfer(applicationContext, plan, keepSlot)
            } catch (error: Exception) {
                DSlotLog.e(TAG, "Folder transfer failed", error)
                null
            }
            val text = when {
                result == null -> "Couldn't copy ${noun}s. They're safe."
                result.copied + result.replaced + result.kept == 0 && result.failed == 0 ->
                    if (result.same > 0) "Your ${noun}s were already in the folder." else "No ${noun}s to copy yet."
                else -> buildString {
                    val moved = result.copied + result.replaced
                    append("Copied $moved file${if (moved == 1) "" else "s"} to the folder.")
                    if (result.replaced > 0) append(" The folder's old copies were kept as .before-transfer files.")
                    if (result.kept > 0) append(" The folder's ${noun}s were kept; D-Slot's are beside them as .slot files.")
                    if (result.failed > 0) append(" ${result.failed} couldn't be copied and stay in D-Slot.")
                }
            }
            uiHandler.post { DSlotToast.makeText(this, text, Toast.LENGTH_LONG).show() }
        }
    }

    /** Which copy a folder keeps for games it already holds differently:
     *  true for slot.'s. The other is always kept beside it. Called from the
     *  game loader, which waits while the UI thread shows the choice. */
    private fun askTransferConflict(states: Boolean, games: Int): Boolean {
        val ready = CountDownLatch(1)
        val keepSlot = java.util.concurrent.atomic.AtomicBoolean(false)
        val noun = if (states) "states" else "saves"
        runOnUiThread {
            if (isDestroyed || isFinishing) { ready.countDown(); return@runOnUiThread }
            try {
                val dialog = DSlotModalDialog(this, "${noun.uppercase()} ALREADY IN THIS FOLDER",
                    "$games game${if (games == 1) " has" else "s have"} different $noun in this folder " +
                        "than in D-Slot. Which should the folder keep? The other copy is kept beside it.",
                    onDismiss = { ready.countDown() })
                dialog.addButton("KEEP D-SLOT ${noun.uppercase()}") {
                    keepSlot.set(true)
                    dialog.dismiss()
                }
                dialog.addButton("KEEP FOLDER ${noun.uppercase()}") { dialog.dismiss() }
                dialog.show()
            } catch (error: Exception) {
                DSlotLog.e(TAG, "Cannot open the folder transfer choice", error)
                ready.countDown()
            }
        }
        // No answer keeps the folder's: nothing is lost either way.
        return ready.await(300L, TimeUnit.SECONDS) && keepSlot.get()
    }

    /** Read only a cache that belongs to this persisted SAF tree. */
    private fun cachedLibraryGames(root: Uri): String? {
        val file = File(filesDir, ROM_CACHE_NAME)
        if (!file.isFile || file.length() !in 1L..ROM_CACHE_MAX_BYTES.toLong()) return null
        return try {
            val metadata = JSONObject(file.readText(Charsets.UTF_8))
            if (metadata.optInt("schema") != ROM_CACHE_SCHEMA ||
                metadata.optString("root") != root.toString()) null
            else metadata.optJSONArray("games")?.toString()
        } catch (error: Exception) {
            DSlotLog.w(TAG, "Invalid ROM cache; scanning without replacing it first", error)
            null
        }
    }

    /** Reuse cached labels immediately without rescanning on the UI thread. */
    private fun restoreCachedLibrary(root: Uri): Boolean {
        val games = cachedLibraryGames(root) ?: return false
        return try {
            val count = setStudioOverrides(games)
            if (count < 0) return false
            nativeSetShelfStatus(if (count == 0) shelfEmpty else shelfNone)
            DSlotLog.i(TAG, "Restored $count cached ROMs without SAF rescan")
            true
        } catch (error: Exception) {
            DSlotLog.w(TAG, "Cached library unavailable; scanning", error)
            false
        }
    }

    /** AtomicFile retains the previous library if the write fails. */
    private fun storeCachedLibrary(root: Uri, json: String) {
        val payload = JSONObject()
            .put("schema", ROM_CACHE_SCHEMA)
            .put("root", root.toString())
            .put("games", JSONArray(json))
            .toString().toByteArray(Charsets.UTF_8)
        if (payload.size > ROM_CACHE_MAX_BYTES) {
            DSlotLog.w(TAG, "ROM library cache exceeds safe limit")
            return
        }
        val atomic = AtomicFile(File(filesDir, ROM_CACHE_NAME))
        val stream = atomic.startWrite()
        try {
            stream.write(payload)
            atomic.finishWrite(stream)
        } catch (error: Exception) {
            atomic.failWrite(stream)
            throw error
        }
    }

    /** The scanner never publishes directly. This method runs on the UI
     * thread only. Rust also rechecks the idle state at the exact GL swap,
     * guarding against a cartridge inserted between the two callbacks.
     */
    private fun publishPendingLibraryIfIdle() {
        val next = pendingLibraryIndex ?: return
        if (scanSerial.get() != next.serial) {
            pendingLibraryIndex = null
            libraryRefreshIndicator.hide()
            return
        }
        if (!resumed || !nativeCanRefreshLibrary()) return
        if (next.silent && (next.json.length to next.json.hashCode()) == lastPublishedIndex) {
            pendingLibraryIndex = null
            DSlotLog.i(TAG, "RomM: shelf already shows these games")
            return
        }
        // RomM's games while more are coming: a group every 2.5 s at most.
        if (next.silent && romm.downloading() &&
            SystemClock.uptimeMillis() - lastSilentPublishAt < SILENT_PUBLISH_MS) {
            if (!silentHeldLogged) { silentHeldLogged = true; DSlotLog.i(TAG, "RomM: games held for the next group") }
            return
        }
        if (next.silent) {
            silentHeldLogged = false
            DSlotLog.i(TAG, "RomM: group to the shelf (more coming: ${romm.downloading()})")
        }
        val saved = getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null)
        if (saved != next.root.toString()) {
            pendingLibraryIndex = null
            libraryRefreshIndicator.hide()
            return
        }
        pendingLibraryIndex = null
        if (!next.silent) libraryRefreshIndicator.show()
        else lastSilentPublishAt = SystemClock.uptimeMillis()
        lastPublishedIndex = next.json.length to next.json.hashCode()
        val count = try { nativeSetLibrary(next.prepared) } catch (error: Exception) {
            DSlotLog.e(TAG, "Changed ROM library could not be applied", error)
            -1
        }
        if (count < 0) {
            libraryRefreshIndicator.hide()
            nativeSetShelfStatus(shelfImportError)
            return
        }
        shelfCarts = count
        nativeSetShelfStatus(if (count == 0) shelfEmpty else shelfNone)
        // Index persistence remains on a background worker.
        scanner.execute {
            if (scanSerial.get() != next.serial) return@execute
            try {
                storeCachedLibrary(next.root, next.json)
                // RomM's games still coming: one search once they're all in.
                if (!(next.silent && romm.downloading())) {
                    if (next.refreshArtwork) requestArtworkRefresh() else startAutoCartLabels()
                }
            } catch (error: Exception) {
                DSlotLog.w(TAG, "ROM cache write failed; displayed shelf is intact", error)
            }
        }
        // No "0 cartridges ready.": an empty shelf already says so.
        if (next.partial && !next.silent) {
            // Even after a quiet scan: the player should know why some
            // games are missing (issue #122).
            DSlotToast.makeText(this,
                "Too many games: $count ready, rest skipped.",
                Toast.LENGTH_LONG).show()
        } else if (!next.quiet && !next.refreshArtwork && count > 0) {
            DSlotToast.makeText(this,
                if (count == 1) "1 cartridge ready." else "$count cartridges ready.",
                Toast.LENGTH_SHORT).show()
        }
        // Brief subtle spinner only for a changed library; never for
        // unchanged boot scans and never while a game is active.
        uiHandler.postDelayed({
            if (::libraryRefreshIndicator.isInitialized && !isDestroyed &&
                pendingLibraryIndex == null) libraryRefreshIndicator.hide()
        }, 700L)
    }

    /** `quiet`: no toast at the end. `shown`: its progress shows (top right
     *  over carts, centred on an empty shelf); only the scan behind the
     *  boot's cached shelf is hidden (RomM's show: Siham 2026-11-16). */
    private fun scanFolder(uri: Uri, quiet: Boolean = false, shown: Boolean = !quiet, refreshArtwork: Boolean = false) {
        val serial = scanSerial.incrementAndGet()
        pendingLibraryIndex = null
        if (::libraryRefreshIndicator.isInitialized) libraryRefreshIndicator.hide()
        if (shown) nativeSetShelfStatus(shelfScanning)
        // Refresh Library over a shelf of carts: the scan shows top right in
        // the task rail; on an empty shelf the renderer draws it centred.
        val inRail = shown && shelfCarts > 0
        if (inRail && ::libraryRefreshIndicator.isInitialized) libraryRefreshIndicator.showScan(0, 0)
        var lastReport = 0L
        val progress: ((Int, Int) -> Unit)? = if (!shown) null else { done, total ->
            val now = SystemClock.uptimeMillis()
            if (now - lastReport >= 100L || (total > 0 && done >= total)) {
                lastReport = now
                runOnUiThread {
                    if (!isDestroyed && scanSerial.get() == serial) {
                        nativeSetScanProgress(done, total)
                        if (inRail) libraryRefreshIndicator.showScan(done, total)
                    }
                }
            }
        }
        scansRunning.incrementAndGet()
        scanner.execute {
            try {
                val previous = cachedLibraryGames(uri)
                val result = RomLibrary.scan(this, uri, previous, progress,
                    shouldContinue = { !isDestroyed && scanSerial.get() == serial })
                if (scanSerial.get() != serial) return@execute
                // A bounded/incomplete SAF scan is not evidence that a ROM
                // was removed: RomLibrary kept every earlier cart. What it
                // found is added (issue #122: a fresh install with a folder
                // over the bounds kept its empty shelf); with nothing new,
                // the shelf stays as it is.
                val partial = result.truncated
                if (partial && (result.count == 0 ||
                        (previous != null && RomLibrary.sameIndex(previous, result.json)))) {
                    DSlotLog.w(TAG, "Incomplete SAF ROM listing: retaining existing index")
                    val gone = romFolderGone(uri)
                    runOnUiThread {
                        if (isDestroyed || scanSerial.get() != serial) return@runOnUiThread
                        if (gone) { showRomFolderGone(uri); return@runOnUiThread }
                        if (shown) {
                            libraryRefreshIndicator.hide()
                            nativeSetShelfStatus(shelfNone)
                        }
                        if (!quiet) DSlotToast.makeText(this,
                            "ROM folder too big: some games skipped.",
                            Toast.LENGTH_LONG).show()
                    }
                    return@execute
                }
                // RomM's labels for games this scan found (bug: lost when the
                // games came by a scan rather than an add).
                giveRommLabels(result.json)
                if (previous != null && RomLibrary.sameIndex(previous, result.json)) {
                    // Persist metadata-only migrations even without a shelf rebuild.
                    if (previous != result.json) storeCachedLibrary(uri, result.json)
                    DSlotLog.i(TAG, "ROM library unchanged: " + result.count +
                        " carts; no renderer rebuild")
                    if (refreshArtwork) requestArtworkRefresh()
                    runOnUiThread {
                        if (!isDestroyed && scanSerial.get() == serial && shown) {
                            libraryRefreshIndicator.hide()
                            nativeSetShelfStatus(if (result.count == 0) shelfEmpty else shelfNone)
                            if (!quiet && !refreshArtwork) DSlotToast.makeText(this, "Library is up to date.",
                                Toast.LENGTH_SHORT).show()
                        }
                    }
                    return@execute
                }
                // Process artwork metadata before handing a changed index
                // to the UI. No game/ROM bytes or state files are touched.
                val prepared = result.json
                runOnUiThread {
                    if (isDestroyed || scanSerial.get() != serial) return@runOnUiThread
                    pendingLibraryIndex = PendingLibraryIndex(
                        uri, result.json, prepared, serial, quiet, partial = partial, refreshArtwork = refreshArtwork)
                    publishPendingLibraryIfIdle()
                }
            } catch (_: java.util.concurrent.CancellationException) {
                DSlotLog.i(TAG, "ROM scan superseded")
            } catch (error: OutOfMemoryError) {
                // Last resort (issue #122's bigger bound): the scan's copies
                // are dropped with its frames; the shelf stays as it was
                // rather than slot. closing (RomM did, 2026-11-19).
                DSlotLog.e(TAG, "ROM scan ran out of memory; previous shelf retained", error)
                runOnUiThread {
                    if (isDestroyed || scanSerial.get() != serial) return@runOnUiThread
                    if (shown) {
                        libraryRefreshIndicator.hide()
                        nativeSetShelfStatus(if (shelfCarts == 0) shelfReadError else shelfNone)
                    }
                    DSlotToast.makeText(this, "ROM folder too big to read.",
                        Toast.LENGTH_LONG).show()
                }
            } catch (error: Exception) {
                DSlotLog.e(TAG, "SAF ROM scan failed; previous cache retained", error)
                val gone = romFolderGone(uri)
                runOnUiThread {
                    if (isDestroyed || scanSerial.get() != serial) return@runOnUiThread
                    if (gone) showRomFolderGone(uri)
                    else if (shown) {
                        libraryRefreshIndicator.hide()
                        nativeSetShelfStatus(shelfReadError)
                    }
                }
            } finally {
                // After the result above reached the UI thread.
                runOnUiThread {
                    if (scansRunning.decrementAndGet() == 0 && !isDestroyed) {
                        addAfterScan?.let { addAfterScan = null; addDownloadedGames(it) }
                    }
                }
            }
        }
    }

    /** The ROM folder was deleted: its storage is here (not a card taken
     *  out, nor Android's access taken back) but the folder isn't. Off the
     *  UI thread. Unsure answers are false: the carts stay. */
    private fun romFolderGone(tree: Uri): Boolean = try {
        if (tree.authority != "com.android.externalstorage.documents") false
        else {
            val doc = android.provider.DocumentsContract.getTreeDocumentId(tree)
            val volume = doc.substringBefore(':', "")
            val mounted = volume == "primary" ||
                getSystemService(android.os.storage.StorageManager::class.java).storageVolumes.any {
                    it.uuid.equals(volume, ignoreCase = true) && it.state == android.os.Environment.MEDIA_MOUNTED
                }
            mounted && try {
                contentResolver.query(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, doc),
                    arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
                    ?.use { !it.moveToFirst() } ?: false
            } catch (_: java.io.FileNotFoundException) { true
            } catch (error: IllegalArgumentException) {
                // ExternalStorageProvider: "Missing file for primary:Roms".
                (error.message ?: "").contains("Missing", ignoreCase = true) ||
                    error.cause is java.io.FileNotFoundException
            }
        }
    } catch (_: SecurityException) { false } catch (_: Exception) { false }

    /** The deleted ROM folder's carts go; saves, states, labels, favourites
     *  and settings stay for when the games come back (Siham 2026-11-16). */
    private fun showRomFolderGone(tree: Uri) {
        DSlotLog.w(TAG, "ROM folder no longer exists: the shelf empties")
        libraryRefreshIndicator.hide()
        if (!resumed || !nativeCanRefreshLibrary()) {
            // At boot or with a game on: once the shelf is free, while the
            // same folder is still the chosen one.
            uiHandler.postDelayed({
                val saved = getSharedPreferences(PREFS, MODE_PRIVATE).getString(ROM_ROOT, null)
                if (!isDestroyed && saved == tree.toString()) showRomFolderGone(tree)
            }, 1_000L)
            return
        }
        if (nativeSetLibrary("[]") >= 0) shelfCarts = 0
        nativeSetShelfStatus(shelfFolderGone)
        scanner.execute { try { storeCachedLibrary(tree, "[]") } catch (_: Exception) {} }
    }

    override fun onDestroy() {
        if (::lidCover.isInitialized) lidCover.onDestroy()
        getSystemService(InputManager::class.java)?.unregisterInputDeviceListener(controllerListener)
        labelsConnectivity?.let { manager ->
            try { manager.unregisterNetworkCallback(labelsConnectivityCallback) }
            catch (_: Exception) { /* Callback may have already been removed. */ }
        }
        labelsConnectivity = null
        scanSerial.incrementAndGet()
        pendingLibraryIndex = null
        if (::libraryRefreshIndicator.isInitialized) libraryRefreshIndicator.hide()
        scanner.shutdownNow()
        gameLoader.shutdownNow()
        // A save's copy under way finishes: never cut in the middle.
        saveExports.shutdown()
        autoLabelsWorker.shutdownNow()
        uiHandler.removeCallbacks(pulse)
        if (::shelfStatus.isInitialized) shelfStatus.close()
        if (::view.isInitialized) view.close()
        cartSounds.release()
        // D-Slot closing takes its second-screen content with it.
        secondScreen.stop()
        if (isFinishing) GuideActivity.closeAll()
        super.onDestroy()
    }

    /** The cart sent to another emulator, still in its slot on the shelf
     *  until D-Slot is back (main thread only). */
    private var externalGame: String? = null

    /** The game's emulator is gone: its cart ejects on the shelf. */
    private fun endExternalGame() {
        uiHandler.removeCallbacks(externalGameFallback)
        val uri = externalGame ?: return
        externalGame = null
        externalSavesAfter()
        externalPlayEnded()
        nativeGameError(uri, "quiet:Played in another emulator")
    }

    /** The game played in another emulator and when it left (main thread
     *  only): its play time is the time until D-Slot is back (PlayStats). */
    private var externalPlay: Pair<String, Long>? = null
    private val playStatsWorker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "dslot-play-stats").apply { isDaemon = true }
    }

    /** A game left for its emulator: last played now, one more launch. */
    private fun externalPlayStarted(rawUri: String) {
        externalPlay = rawUri to SystemClock.elapsedRealtime()
        PlaySession.start(this, rawUri)
        val now = System.currentTimeMillis()
        val dir = filesDir
        playStats { PlayStats.update(dir, GameKeys.name(rawUri)) { PlayStats.launched(it, now) } }
    }

    /** D-Slot is back: the session's time is added (not when absurd). */
    private fun externalPlayEnded() {
        val (rawUri, since) = externalPlay ?: return
        externalPlay = null
        // The screen-off time (the handheld asleep) left out (PlaySession).
        val played = if (PlaySession.active() && PlaySession.uri == rawUri) PlaySession.end()
            else SystemClock.elapsedRealtime() - since
        val dir = filesDir
        // The day it ended on too, for the profile's week and streak.
        val now = System.currentTimeMillis()
        val began = now - (SystemClock.elapsedRealtime() - since)
        playStats {
            PlayStats.update(dir, GameKeys.name(rawUri)) { PlayStats.ended(it, played) }
            PlayDays.add(dir, played, now, java.time.ZoneId.systemDefault())
            // When it played, for its screenshots (ScreenshotGallery).
            PlaySessions.add(dir, PlaySessions.Session(GameKeys.name(rawUri), began, now))
        }
    }

    private fun playStats(work: () -> Unit) {
        try {
            playStatsWorker.execute {
                try { work() } catch (error: Exception) { DSlotLog.w(TAG, "Play stats not kept", error) }
            }
        } catch (error: Exception) {
            DSlotLog.w(TAG, "Play stats not queued", error)
        }
    }

    /** The game in RetroArch whose save syncs with RomM when D-Slot is
     *  back (main thread only; RommExternalSaves). */
    private var externalSaveGame: RommExternalSaves.Game? = null

    /** Sync Saves with RomM before a game leaves for RetroArch: the check
     *  starts here, on its own thread; the launch waits on it briefly
     *  (RommExternalSaves.await). Null when this game's save isn't synced. */
    private fun externalSavesBefore(rawUri: String, source: Uri, name: String,
                                    platform: String): Pair<RommExternalSaves.Game, RommExternalSaves.Launch>? = try {
        RommExternalSaves.game(this, rawUri, name, RetroArchLaunch.pathFor(source, this), platform,
            nativeCoreForUri(rawUri), getSharedPreferences(PREFS, MODE_PRIVATE).getString(SAVE_ROOT, null))
            ?.let { game -> game to RommExternalSaves.beforeLaunch(this, game) { note -> externalSaveNote(note) } }
    } catch (error: Exception) {
        DSlotLog.w(TAG, "RomM save check not started", error)
        null
    }

    /** Back from RetroArch: the game's save goes up if it changed. */
    private fun externalSavesAfter() {
        val game = externalSaveGame ?: return
        externalSaveGame = null
        RommExternalSaves.afterGame(this, game) { note -> externalSaveNote(note) }
    }

    private fun externalSaveNote(note: String) {
        runOnUiThread {
            if (!isDestroyed) DSlotToast.makeText(this@MainActivity, note, Toast.LENGTH_SHORT).show()
        }
    }

    /** An emulator that never covered D-Slot (it closed at once, or opened
     *  on the other screen): the cart doesn't wait in its slot for good. */
    private val externalGameFallback = Runnable { if (resumed) endExternalGame() }

    /** Paused by the Home Android sends for the RG Rotate's held middle
     *  button, which slot. (the home app) answers itself: no suspend, the
     *  eject carries on as smoothly as SELECT + START. */
    private var homeHoldPause = false

    override fun onPause() {
        // Let go of a second display, so an emulator slot. hands a game to
        // (melonDS, Azahar, RetroArch) can draw on both screens.
        secondScreen.stop()
        if (RgRotate.device && rotateMiddleDown) {
            homeHoldPause = true
            DSlotLog.i(TAG, "Rotate: middle button Home; light pause")
            super.onPause()
            return
        }
        suspendForPause()
        uiHandler.removeCallbacks(slotFolderPush)
        slotFolder.sync(pull = false)
        super.onPause()
    }

    override fun onStop() {
        // Home really took slot. away: the suspend the light pause skipped.
        if (homeHoldPause) {
            homeHoldPause = false
            suspendForPause()
        }
        super.onStop()
    }

    private fun suspendForPause() {
        resumed = false
        uiHandler.removeCallbacks(pulse)
        carouselDozing = false
        if (::shelfStatus.isInitialized) shelfStatus.onPause()
        if (::autoLabelIndicator.isInitialized) autoLabelIndicator.hide()
        cartSounds.pause()
        // The engine lets go of its keys while the GL context is still current.
        val complete = CountDownLatch(1)
        view.queueEvent { try { nativeSuspend() } finally { complete.countDown() } }
        try {
            if (!complete.await(2, TimeUnit.SECONDS)) DSlotLog.w(TAG, "Suspend save timed out")
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        view.onPause()
        nativeResetInput()
    }

    private var slotFolderPullDeferred = false

    override fun onResume() {
        super.onResume()
        reportTouchscreen()
        // Back from a game played in another emulator: its cart ejects, and
        // the guide opened beside it goes, so both screens show the shelf.
        endExternalGame()
        GuideActivity.closeBesideGame()
        secondScreen.start()
        // Labels from an ES-DE install's media, for carts added since.
        if (!esdeLabelsChecked && EsdeMedia.tree(this) != null) {
            esdeLabelsChecked = true
            val app = applicationContext
            Thread({ EsdeMedia.fillLabels(app) { uri -> nativeReloadCartLabel(uri) } }, "dslot-esde-labels").start()
        }
        pendingUpdate?.let { apk ->
            pendingUpdate = null
            if (apk.isFile) uiHandler.post { startUpdateInstaller(apk) }
        }
        if (updateAfterPermission) {
            updateAfterPermission = false
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()) {
                uiHandler.post { installUpdate() }
            }
        }
        if (homeHoldPause) {
            homeHoldPause = false
            if (::lidCover.isInitialized) lidCover.onResume()
            wakeCarouselRender()
            immersive()
            return
        }
        if (returnFromSlotChild) {
            // Release the external-page guard, retaining the menu and its row.
            // A tool tile in Apps keeps it for its window, which releases it
            // when it closes.
            returnFromSlotChild = false
            when (AppsActivity.takePendingWindow()) {
                AppsActivity.EMULATORS_WINDOW -> uiHandler.post { openEmulatorsWindow() }
                AppsActivity.GET_APPS_WINDOW -> uiHandler.post { openGetAppsWindow() }
                else -> nativeExternalReturn()
            }
        }
        resumed = true
        AppStore.noteInstalls(this)
        // The slot. folder: what another handheld changed comes in (B2),
        // out of a game only.
        uiHandler.removeCallbacks(slotFolderPush)
        val canPullFolder = nativeCanRefreshLibrary()
        slotFolderPullDeferred = !canPullFolder
        slotFolder.sync(pull = canPullFolder)
        bench.maybeStart()
        // Controllers may have come or gone while slot. was away.
        pushControllers()
        carouselDozing = false
        view.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        uiHandler.removeCallbacks(pulse)
        uiHandler.post(pulse)
        if (::shelfStatus.isInitialized) shelfStatus.onResume()
        if (::lidCover.isInitialized) lidCover.onResume()
        startAutoCartLabels()
        slotUpdater.onForeground()
        lastStatusPoll = -15000L
        cartSounds.resume()
        view.onResume()
        view.queueEvent { nativePresentationResume() }
        wakeCarouselRender()
        immersive()
    }

    private fun immersive() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        )
    }
}
