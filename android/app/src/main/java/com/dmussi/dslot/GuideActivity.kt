package com.dmussi.dslot

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.lang.ref.WeakReference
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

/**
 * A game's guides (D-Slot), in the manner of Pixel Guide: each game keeps
 * its own saved guides, and opening the Guide shows the selected game's
 * last-read one at once, where the player left it, offline.
 *
 * A game with none opens on finding one: its GameFAQs page (the first
 * result of a search for its name and system there), Neoseeker, or a web
 * search. Opening one of GameFAQs' guides saves it for the game: its own
 * text (every page of it), not the website, read in D-Slot's reader. A
 * Neoseeker or any other page is saved the same way with Save guide; a
 * page that can't be read as a guide stays the web page, and says so.
 *
 * The reader: plain text reflowed to the screen (its ASCII art and tables
 * kept in monospace), a dark page, Contents (the guide's sections), Find,
 * text size, images within the screen. A game can keep several guides and
 * web addresses as shortcuts, listed under Guides.
 *
 * Nothing here waits on the UI thread: the web views are made once the
 * window is up, and files are read, converted and written on a thread of
 * the Guide's own, with "Opening…" shown meanwhile.
 *
 * On a dual-screen handheld it opens on the second screen, in a task of its
 * own beside D-Slot or the emulator. It is touch only there: its window
 * never takes the input focus (but while typing), so the controller keeps
 * driving the shelf or the game on the main screen.
 */
class GuideActivity : Activity() {
    private enum class Mode { READER, BROWSER, LIST }

    private lateinit var reader: WebView
    private lateinit var browser: WebView
    private lateinit var stage: FrameLayout
    private lateinit var listView: LinearLayout
    private lateinit var listScroll: ScrollView
    private lateinit var contentsView: LinearLayout
    private lateinit var contentsScroll: ScrollView
    private lateinit var bar: FlowRow
    private lateinit var help: TextView
    private lateinit var status: TextView
    private lateinit var inputRow: LinearLayout
    private lateinit var input: EditText
    private lateinit var font: Typeface
    private lateinit var store: GuideStore
    private val main = Handler(Looper.getMainLooper())
    /** Files: read, converted and written here, never on the UI thread. */
    private val io = Executors.newSingleThreadExecutor { task ->
        Thread(task, "dslot-guide").apply { isDaemon = true }
    }
    private var mode = Mode.LIST
    private var ready = false
    private var game = ""
    private var system = ""
    private var key = ""
    /** The guide in the reader. */
    private var reading: GuideStore.Guide? = null
    private var headings: List<GuideText.Heading> = emptyList()
    /** What the input row is for: Find in the guide, or a web address. */
    private var inputForFind = true
    private var onSecondScreen = false
    /** Opened with a game sent to an emulator (closed when D-Slot is back). */
    private var besideGame = false
    /** Beside a game: the tabs over the guide (Guide, Game, Achievements,
     *  and Controls for a game in RetroArch), and the game they are about. */
    private enum class Tab { GUIDE, GAME, CONTROLS, ACHIEVEMENTS }
    private var tab = Tab.GUIDE
    private var gameUri = ""
    private var gamePlatform = ""
    private var inRetroArch = false
    private var guideStarted = false
    private var gameShown = false
    private var guidePane: View? = null
    private var gamePane: View? = null
    private var controlsPane: View? = null
    private var achievementsPane: View? = null
    private var controlsStatus: TextView? = null
    private val tabButtons = HashMap<Tab, TextView>()
    private var pad = 0
    /** Bumped by every opening, so a slow one finishing late is dropped. */
    private var opening = 0

    /** A guide being saved, page after page. */
    private class SaveJob(val first: String, val title: String) {
        var kind = ""
        val parts = StringBuilder()
        var pages = 0
        val seen = HashSet<String>()
        /** The page loading, whose text is read once it has finished. */
        var awaiting: String? = null
    }
    private var job: SaveJob? = null
    /** Finding a guide: GameFAQs' list of the game's guides opens its first. */
    private var autoPick = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = WeakReference(this)
        game = intent.getStringExtra(EXTRA_GAME).orEmpty()
        system = intent.getStringExtra(EXTRA_SYSTEM).orEmpty()
        key = intent.getStringExtra(EXTRA_KEY).orEmpty().ifBlank { keyOf(game) }
        // The screen D-Slot isn't on (either, on the AYANEO Pocket DS).
        onSecondScreen = (display?.displayId ?: Display.DEFAULT_DISPLAY) != launcherDisplay
        besideGame = intent.getBooleanExtra(EXTRA_BESIDE_GAME, false)
        gameUri = intent.getStringExtra(EXTRA_URI).orEmpty()
        gamePlatform = intent.getStringExtra(EXTRA_PLATFORM).orEmpty()
        inRetroArch = intent.getBooleanExtra(EXTRA_RETROARCH, false)
        val tabbed = besideGame && gameUri.isNotBlank()
        tab = if (!tabbed) Tab.GUIDE
            else Tab.values().firstOrNull { it.name == intent.getStringExtra(EXTRA_TAB) }
                ?.takeIf { it != Tab.CONTROLS || inRetroArch } ?: Tab.GAME
        if (onSecondScreen) takeKeys(false)
        font = DSlotUi.font(this)
        pad = DSlotUi.dp(this, 6)

        listView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad * 2, pad, pad * 2, pad) }
        listScroll = ScrollView(this).apply { addView(listView); setBackgroundColor(DSlotUi.background) }
        contentsView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad * 2, pad, pad * 2, pad) }
        contentsScroll = ScrollView(this).apply {
            addView(contentsView)
            setBackgroundColor(DSlotUi.background)
            visibility = View.GONE
        }
        stage = FrameLayout(this).apply {
            addView(listScroll, fill())
            addView(contentsScroll, fill())
        }
        val title = text(16f, DSlotUi.accent).apply {
            text = listOf(searchName(game).ifBlank { "Guide" }, system).filter { it.isNotBlank() }.joinToString("  ·  ")
            setPadding(pad * 2, pad, pad * 2, 0)
            maxLines = 1
        }
        help = text(12f, DSlotUi.muted).apply { setPadding(pad * 2, 0, pad * 2, 0) }
        // The buttons wrap onto a second row on a narrow screen: all of
        // them in sight, Close always first.
        bar = FlowRow(this, pad).apply {
            setPadding(pad, pad, pad, pad)
            addView(button("✕ Close") { finish() })
        }
        input = EditText(this).apply {
            textSize = 14f
            setTextColor(DSlotUi.ink)
            setHintTextColor(DSlotUi.muted)
            isSingleLine = true
            setOnEditorActionListener { _, _, _ -> submitInput(); true }
        }
        inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(pad, 0, pad, 0)
        }
        status = text(12f, DSlotUi.muted).apply {
            maxLines = 2
            setPadding(pad * 2, 0, pad * 2, pad)
            text = "Opening the guide…"
        }
        val guide = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(help)
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(inputRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(status)
            addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        guidePane = guide
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(DSlotUi.background)
            if (tabbed) {
                val panes = FrameLayout(this@GuideActivity)
                addView(makeTabs(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT))
                panes.addView(guide, fill())
                makeGamePane().also { gamePane = it; panes.addView(it, fill()) }
                makeAchievementsPane().also { achievementsPane = it; panes.addView(it, fill()) }
                if (inRetroArch) makeControlsPane().also { controlsPane = it; panes.addView(it, fill()) }
                addView(panes, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            } else {
                addView(guide, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            }
        }
        setContentView(root)
        // Opened over the shelf: the shelf's screen gets the controller back
        // (see giveBackFocus). Beside a game, the emulator started after us.
        if (onSecondScreen && !besideGame) root.postDelayed({ giveBackFocus() }, 300L)
        // The window first, with its "Opening…"; the web views (whose first
        // making loads the browser engine) once it is up.
        root.post {
            if (isFinishing || isDestroyed) return@post
            if (tabbed) showTab(tab) else startGuide()
        }
    }

    /** The guide's web views and its opening, the first time it is wanted
     *  (beside a game, only once its tab is up). */
    private fun startGuide() {
        if (guideStarted || isFinishing || isDestroyed) return
        guideStarted = true
        makeWebViews()
        ready = true
        open()
    }

    // ------------------------------------------------- beside a game ---

    private fun rounded(fill: Int, radius: Int, stroke: Int? = null) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(fill)
            cornerRadius = DSlotUi.dp(this@GuideActivity, radius).toFloat()
            if (stroke != null) setStroke(DSlotUi.dp(this@GuideActivity, 1), stroke)
        }

    /** A card that lights up under the finger. */
    private fun pressable(radius: Int, edge: Int = DSlotUi.rule) =
        android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), rounded(RAISED, radius, DSlotUi.accent))
            addState(intArrayOf(), rounded(DSlotUi.surface, radius, edge))
        }

    /** The tabs: one strip, the open tab raised in it. */
    private fun makeTabs(): View {
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(DSlotUi.surface, 16)
            val inset = DSlotUi.dp(this@GuideActivity, 4)
            setPadding(inset, inset, inset, inset)
        }
        val tabs = listOfNotNull(Tab.GAME to "Game", Tab.GUIDE to "Guide",
            Tab.ACHIEVEMENTS to "Achievements", (Tab.CONTROLS to "Controls").takeIf { inRetroArch })
        for ((which, label) in tabs) {
            // Four tabs share the strip: a little smaller, on one line.
            val view = text(if (tabs.size > 3) 13.5f else 15f, DSlotUi.muted).apply {
                text = label
                maxLines = 1
                gravity = Gravity.CENTER
                minHeight = DSlotUi.dp(this@GuideActivity, 42)
                setOnClickListener { showTab(which) }
            }
            tabButtons[which] = view
            strip.addView(view, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return FrameLayout(this).apply {
            setPadding(pad * 2, pad * 2, pad * 2, pad)
            addView(strip, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun showTab(next: Tab) {
        tab = next
        guidePane?.visibility = if (next == Tab.GUIDE) View.VISIBLE else View.GONE
        gamePane?.visibility = if (next == Tab.GAME) View.VISIBLE else View.GONE
        controlsPane?.visibility = if (next == Tab.CONTROLS) View.VISIBLE else View.GONE
        achievementsPane?.visibility = if (next == Tab.ACHIEVEMENTS) View.VISIBLE else View.GONE
        for ((which, view) in tabButtons) {
            view.setTextColor(if (which == next) DSlotUi.accent else DSlotUi.muted)
            view.background = if (which == next) rounded(RAISED, 12) else null
        }
        prefs(this).edit().putString(KEY_TAB, next.name).apply()
        when (next) {
            Tab.GUIDE -> startGuide()
            Tab.GAME -> fillGame()
            Tab.CONTROLS -> checkRetroArch()
            Tab.ACHIEVEMENTS -> loadAchievements()
        }
    }

    private var achievementsSummary: TextView? = null
    private var achievementsNote: TextView? = null
    private var achievementsList: LinearLayout? = null
    @Volatile private var achievementsAsking = false

    /** The Achievements tab: the game's RetroAchievements set and which of
     *  it the player's account has, asked again every minute while the tab
     *  is up, so an unlock in the game shows here (RetroAchievements.track). */
    private fun makeAchievementsPane(): View {
        val summary = text(16f, DSlotUi.ink).apply { text = "Looking…" }
        val note = text(12.5f, DSlotUi.muted).apply {
            setLineSpacing(0f, 1.15f)
            setPadding(0, pad, 0, 0)
            visibility = View.GONE
        }
        achievementsSummary = summary
        achievementsNote = note
        val status = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(DSlotUi.surface, 16)
            setPadding(pad * 3, pad * 2, pad * 3, pad * 2)
            addView(summary)
            addView(note)
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        achievementsList = list
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad * 2, pad, pad * 2, pad * 2)
            addView(status)
            addView(list)
        }
        return ScrollView(this).apply { addView(column); visibility = View.GONE }
    }

    private val achievementsAgain = Runnable { if (!isDestroyed && tab == Tab.ACHIEVEMENTS) loadAchievements() }

    private fun loadAchievements() {
        main.removeCallbacks(achievementsAgain)
        if (achievementsAsking) return
        achievementsAsking = true
        val app = applicationContext
        val platform = gamePlatform
        val title = game
        Thread({
            val tracked = try { RetroAchievements.track(app, platform, title) }
                catch (_: Exception) { RetroAchievements.Tracked.Failed("Couldn't reach RetroAchievements.") }
            achievementsAsking = false
            main.post {
                if (isDestroyed) return@post
                showAchievements(tracked)
                // With an account and a game there is something to follow.
                if (tab == Tab.ACHIEVEMENTS && (tracked is RetroAchievements.Tracked.Ok ||
                        tracked is RetroAchievements.Tracked.Failed)) {
                    main.postDelayed(achievementsAgain, 60_000L)
                }
            }
        }, "slot-achievements").start()
    }

    private fun showAchievements(tracked: RetroAchievements.Tracked) {
        val summary = achievementsSummary ?: return
        val note = achievementsNote ?: return
        val list = achievementsList ?: return
        fun say(headline: String, more: String) {
            summary.text = headline
            note.text = more
            note.visibility = if (more.isBlank()) View.GONE else View.VISIBLE
        }
        when (tracked) {
            is RetroAchievements.Tracked.NoAccount -> {
                list.removeAllViews()
                say("No RetroAchievements account yet", "Add yours in D-Slot: the systems page, PROFILE, " +
                    "EDIT PROFILE. Achievements are still earned in the emulator, signed in there too.")
            }
            is RetroAchievements.Tracked.NoGame -> {
                list.removeAllViews()
                say("No achievements found for this game", "RetroAchievements has no set under this " +
                    "game's name and system, or the names are too different to match.")
            }
            // What was shown stays: the next look may get through.
            is RetroAchievements.Tracked.Failed -> say(
                if (list.childCount == 0) "RetroAchievements didn't answer" else summary.text.toString(), tracked.why)
            is RetroAchievements.Tracked.Ok -> {
                say(RetroAchievements.summary(tracked.game), "")
                list.removeAllViews()
                for (one in tracked.game.listed) list.addView(achievementRow(one),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = pad })
            }
        }
    }

    /** One achievement: a mark, its name and what it asks, its points. */
    private fun achievementRow(one: RetroAchievements.Achievement): View {
        val ink = if (one.earned) DSlotUi.muted else DSlotUi.ink
        val mark = text(15f, if (one.earned) DSlotUi.accent else DSlotUi.rule).apply {
            text = if (one.earned) "✓" else "○"
            gravity = Gravity.CENTER
        }
        val words = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(14f, ink).apply { text = one.title })
            if (one.description.isNotBlank()) addView(text(12f, DSlotUi.muted).apply {
                text = one.description
                setLineSpacing(0f, 1.1f)
            })
        }
        val points = text(13f, if (one.earned) DSlotUi.accent else DSlotUi.muted).apply {
            text = one.points.toString()
            gravity = Gravity.CENTER
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(DSlotUi.surface, 14)
            setPadding(pad * 2, pad * 2, pad * 3, pad * 2)
            val side = DSlotUi.dp(this@GuideActivity, 28)
            addView(mark, LinearLayout.LayoutParams(side, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = pad })
            addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(points, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = pad * 2 })
        }
    }

    private var gamePicture: android.widget.ImageView? = null
    private var sessionClock: TextView? = null
    private var sessionLabel: TextView? = null
    private val tick = object : Runnable {
        override fun run() {
            val clock = sessionClock ?: return
            val playing = PlaySession.active() && gameUri.isNotBlank() && PlaySession.uri == gameUri
            clock.visibility = if (playing) View.VISIBLE else View.GONE
            sessionLabel?.visibility = clock.visibility
            if (playing) clock.text = PlaySession.clock(PlaySession.elapsed())
            if (!isDestroyed) main.postDelayed(this, 1000L)
        }
    }
    private var gameFacts: TextView? = null

    /** The Game tab: the game's box beside what is known of it. */
    private fun makeGamePane(): View {
        val picture = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
        }
        val name = text(22f, DSlotUi.ink).apply { text = searchName(game) }
        val shelf = text(13f, DSlotUi.accent).apply {
            text = system.uppercase(Locale.ROOT)
            letterSpacing = 0.08f
            setPadding(0, pad / 2, 0, pad * 2)
            visibility = if (system.isBlank()) View.GONE else View.VISIBLE
        }
        val facts = text(14f, DSlotUi.muted).apply { setLineSpacing(0f, 1.2f) }
        // Now Playing: the session's live clock (PlaySession), paused while
        // the screen is off; hidden when the game isn't the one playing.
        val clock = text(28f, DSlotUi.ink).apply {
            typeface = android.graphics.Typeface.create(DSlotUi.font(this@GuideActivity), android.graphics.Typeface.BOLD)
            visibility = View.GONE
        }
        val clockLabel = text(12f, DSlotUi.accent).apply {
            text = "NOW PLAYING"
            letterSpacing = 0.1f
            visibility = View.GONE
        }
        sessionClock = clock
        sessionLabel = clockLabel
        gamePicture = picture
        gameFacts = facts
        val words = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(DSlotUi.surface, 16)
            setPadding(pad * 3, pad * 3, pad * 3, pad * 3)
            addView(clockLabel)
            addView(clock, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = pad * 2 })
            addView(name)
            addView(shelf)
            addView(ScrollView(this@GuideActivity).apply { addView(facts) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        val wide = resources.displayMetrics.let { it.widthPixels >= it.heightPixels }
        return LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(pad * 2, pad, pad * 2, pad * 2)
            visibility = View.GONE
            if (wide) {
                addView(picture, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.3f)
                    .apply { leftMargin = pad * 2 })
            } else {
                addView(picture, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(words, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.3f)
                    .apply { topMargin = pad * 2 })
            }
        }
    }

    private fun fillGame() {
        main.removeCallbacks(tick)
        main.post(tick)
        if (gameShown) return
        gameShown = true
        val app = applicationContext
        val uri = gameUri
        val platform = gamePlatform
        background {
            val box = try {
                SecondScreenArt.picture(app, SecondScreenArt.Kind.BOX, platform, uri)
                    ?.let { android.graphics.BitmapFactory.decodeFile(it.absolutePath) }
            } catch (_: Exception) { null }
            main.post { if (!isDestroyed) gamePicture?.setImageBitmap(box) }
            val words = try {
                SecondScreen.gameInfoText(app, SecondScreenArt.info(app, platform, uri),
                    SecondScreen.playedText(app, uri))
            } catch (_: Exception) { "" }
            main.post { if (!isDestroyed) gameFacts?.text = words }
        }
    }

    private enum class Link { LOOKING, ON, OFF }
    private var controlsDot: View? = null
    private var controlsFix: TextView? = null
    private var controlsNote: TextView? = null

    /** The Controls tab: RetroArch's own commands for the game playing on
     *  the other screen (RetroArchRemote), as cards under a status line. */
    private fun makeControlsPane(): View {
        val dot = View(this)
        val words = text(14f, DSlotUi.ink)
        controlsDot = dot
        controlsStatus = words
        val note = text(12f, DSlotUi.muted).apply {
            setLineSpacing(0f, 1.15f)
            setPadding(0, pad, 0, 0)
            visibility = View.GONE
        }
        controlsNote = note
        val fix = text(14f, DSlotUi.background).apply {
            gravity = Gravity.CENTER
            minHeight = DSlotUi.dp(this@GuideActivity, 44)
            setPadding(pad * 3, 0, pad * 3, 0)
            background = rounded(DSlotUi.accent, 12)
            visibility = View.GONE
            setOnClickListener { toggleFix() }
        }
        controlsFix = fix
        val status = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(DSlotUi.surface, 16)
            setPadding(pad * 3, pad * 2, pad * 3, pad * 2)
            addView(LinearLayout(this@GuideActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val size = DSlotUi.dp(this@GuideActivity, 10)
                addView(dot, LinearLayout.LayoutParams(size, size).apply { marginEnd = pad * 2 })
                addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
            addView(note)
            addView(fix, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = pad * 2 })
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad * 2, pad, pad * 2, pad * 2)
            addView(status)
        }
        var armed: TextView? = null
        for ((title, commands) in RetroArchRemote.SECTIONS) {
            column.addView(text(12f, DSlotUi.accent).apply {
                text = title
                letterSpacing = 0.1f
                setPadding(pad, pad * 3, pad, pad)
            })
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            commands.forEachIndexed { index, command ->
                val ink = if (command.confirm) DSlotUi.error else DSlotUi.ink
                val label = text(12.5f, ink).apply {
                    text = command.label
                    gravity = Gravity.CENTER
                    maxLines = 2
                }
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    isClickable = true
                    minimumHeight = DSlotUi.dp(this@GuideActivity, 78)
                    setPadding(pad, pad * 2, pad, pad * 2)
                    background = pressable(14, if (command.confirm) DSlotUi.error else DSlotUi.rule)
                    val size = DSlotUi.dp(this@GuideActivity, 28)
                    addView(android.widget.ImageView(this@GuideActivity).apply {
                        setImageDrawable(ControlIcon(command.command, ink))
                    }, LinearLayout.LayoutParams(size, size).apply { bottomMargin = pad })
                    addView(label)
                    setOnClickListener {
                        // Reset and Quit ask for a second tap.
                        if (command.confirm && armed !== label) {
                            armed?.let { it.text = it.tag as? String ?: it.text }
                            armed = label
                            label.text = "Tap again"
                            return@setOnClickListener
                        }
                        if (command.confirm) { label.text = command.label; armed = null }
                        sendToRetroArch(command)
                    }
                }
                label.tag = command.label
                line.addView(card, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { if (index > 0) leftMargin = pad })
            }
            column.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        return ScrollView(this).apply { addView(column); visibility = View.GONE }
    }

    /** The status card: what RetroArch answered, and when it didn't, the
     *  way to have D-Slot turn its Network Commands on. */
    private fun showLink(link: Link, words: String) {
        controlsStatus?.text = words
        val colour = when (link) {
            Link.LOOKING -> DSlotUi.muted
            Link.ON -> Color.rgb(134, 197, 140)
            Link.OFF -> DSlotUi.error
        }
        controlsDot?.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(colour)
        }
        val fixing = RetroArchLaunch.remoteFix(this)
        val last = RetroArchLaunch.remoteLast(this)
        val build = try {
            packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        } catch (_: Exception) { "" }
        controlsNote?.apply {
            visibility = if (link == Link.OFF) View.VISIBLE else View.GONE
            // What D-Slot can see for itself, on every "not answering".
            val seen = (if (portHeld) "Seen from D-Slot: something is listening on RetroArch's command " +
                "port, but it sent no answer. Try Save state: the buttons may still work."
                else "Seen from D-Slot: nothing is listening on RetroArch's command port (55355)." +
                    oldRetroArchNote()) + " (D-Slot $build)"
            text = when {
                !fixing -> "$FIX_OFFER_NOTE\n$seen"
                last == null -> "$FIX_ON_NOTE\n$seen"
                last.startsWith("!") -> "D-Slot couldn't make its settings file: ${last.drop(1)}. " +
                    "Turn on Settings > Network > Network Commands in RetroArch instead.\n$seen"
                else -> "This game started with D-Slot's settings file ($last).\n$seen"
            }
        }
        // Not answering: ask again in a while (a game still starting, or
        // Network Commands turned on in RetroArch's menu meanwhile).
        main.removeCallbacks(recheck)
        if (link == Link.OFF) main.postDelayed(recheck, 4_000L)
        controlsFix?.apply {
            visibility = if (link == Link.OFF) View.VISIBLE else View.GONE
            text = if (fixing) "Stop using D-Slot's file" else "Turn them on for me"
        }
    }

    /** While RetroArch isn't answering: whether anything holds its port. */
    @Volatile private var portHeld = false

    private val recheck = Runnable {
        if (isDestroyed || tab != Tab.CONTROLS) return@Runnable
        background {
            val found = RetroArchRemote.version()
            if (found == null) portHeld = RetroArchRemote.portHeld()
            main.post {
                if (isDestroyed || tab != Tab.CONTROLS) return@post
                if (found != null) showLink(Link.ON, "Connected to RetroArch $found")
                else showLink(Link.OFF, controlsStatus?.text?.toString() ?: NOT_ANSWERING)
            }
        }
    }

    /** RetroArch's release builds for Android up to 1.22.2 were made
     *  without the command interface (their Android.mk has HAVE_NETWORK_CMD
     *  but not HAVE_COMMAND): the switch is in the menu and does nothing. */
    private fun oldRetroArchNote(): String {
        val version = try {
            RetroArchLaunch.chosenPackage(this)?.let { packageManager.getPackageInfo(it, 0).versionName }
        } catch (_: Exception) { null } ?: return ""
        val parts = version.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val old = parts.getOrElse(0) { 0 } == 1 && parts.getOrElse(1) { 0 } <= 22
        return if (old) " Your RetroArch is $version: its release builds for Android leave Network " +
            "Commands out, so the switch does nothing. RetroArch's nightly build has them." else ""
    }

    private fun toggleFix() {
        val on = !RetroArchLaunch.remoteFix(this)
        RetroArchLaunch.setRemoteFix(this, on)
        showLink(Link.OFF, if (on) "Done. Quit this game and start it again from D-Slot."
            else "D-Slot's file is off: RetroArch starts with its own settings again.")
    }

    private fun sendToRetroArch(command: RetroArchRemote.Command) {
        background {
            val sent = RetroArchRemote.send(command.command)
            // A command RetroArch took leaves no answer: ask whether it is
            // listening at all, so a tap that did nothing says why.
            val listening = sent && (command.command == "QUIT" || RetroArchRemote.version() != null)
            if (!listening) portHeld = RetroArchRemote.portHeld()
            main.post {
                if (isDestroyed) return@post
                if (listening) showLink(Link.ON, "Sent: ${command.label}") else showLink(Link.OFF, NOT_ANSWERING)
            }
        }
    }

    private fun checkRetroArch() {
        showLink(Link.LOOKING, "Looking for RetroArch…")
        background {
            // The game may still be starting: a few tries.
            var version: String? = null
            for (attempt in 0 until 5) {
                version = RetroArchRemote.version()
                if (version != null || isDestroyed || tab != Tab.CONTROLS) break
                try { Thread.sleep(700L) } catch (_: InterruptedException) { break }
            }
            val found = version
            if (found == null) portHeld = RetroArchRemote.portHeld()
            main.post {
                if (isDestroyed || tab != Tab.CONTROLS) return@post
                if (found != null) showLink(Link.ON, "Connected to RetroArch $found")
                else showLink(Link.OFF, NOT_ANSWERING)
            }
        }
    }

    /** A task for the Guide's file thread (none once the Guide has closed). */
    private fun background(task: () -> Unit) {
        try { io.execute(task) } catch (_: java.util.concurrent.RejectedExecutionException) { }
    }

    private fun fill() = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun makeWebViews() {
        val zoom = textZoom(this)
        reader = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.textZoom = zoom
            setBackgroundColor(Color.rgb(23, 22, 26))
            visibility = View.GONE
            addJavascriptInterface(Bridge(), "Guide")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    // A link in a guide opens in the web view, the guide kept.
                    val scheme = request.url.scheme?.lowercase(Locale.ROOT)
                    if (scheme == "http" || scheme == "https") showBrowser(request.url.toString())
                    return true
                }
            }
            setFindListener { active, count, done ->
                if (done && mode == Mode.READER && inputRow.visibility == View.VISIBLE) {
                    status.text = if (count == 0) "Not in this guide." else "${active + 1} of $count"
                }
            }
        }
        browser = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.textZoom = zoom
            setBackgroundColor(Color.WHITE)
            visibility = View.GONE
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    // Web pages only: an app link would leave the guide.
                    val scheme = request.url.scheme?.lowercase(Locale.ROOT)
                    return scheme == null || scheme !in setOf("http", "https", "about", "data")
                }
                override fun onPageFinished(view: WebView, url: String) = browserLoaded(url)
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (!request.isForMainFrame) return
                    job = null
                    status.text = "Couldn't load the page (${error.description}). Check the connection."
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, progress: Int) {
                    if (progress < 100 && job == null && mode == Mode.BROWSER) status.text = "Loading… $progress%"
                }
            }
        }
        stage.addView(reader, 0, fill())
        stage.addView(browser, 1, fill())
    }

    // ------------------------------------------------------------ views ---

    private fun text(size: Float, colour: Int) = TextView(this).apply {
        typeface = font; textSize = size; setTextColor(colour)
    }

    private fun button(label: String, action: () -> Unit) = TextView(this).apply {
        text = label
        typeface = font
        textSize = 15f
        setTextColor(DSlotUi.ink)
        // Big enough for a finger.
        minHeight = DSlotUi.dp(this@GuideActivity, 40)
        gravity = Gravity.CENTER
        setPadding(pad * 3, pad, pad * 3, pad)
        background = DSlotUi.rowBackground(this@GuideActivity, false)
        isFocusable = true
        setOnClickListener { action() }
        setOnFocusChangeListener { v, focused -> v.background = DSlotUi.rowBackground(this@GuideActivity, focused) }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = pad }
    }

    /** The window takes the keys (and the keyboard), or leaves them to the
     *  main screen's D-Slot or emulator. */
    private fun takeKeys(take: Boolean) {
        if (take) window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        else window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
    }

    private fun show(next: Mode) {
        mode = next
        reader.visibility = if (next == Mode.READER) View.VISIBLE else View.GONE
        browser.visibility = if (next == Mode.BROWSER) View.VISIBLE else View.GONE
        listScroll.visibility = if (next == Mode.LIST) View.VISIBLE else View.GONE
        contentsScroll.visibility = View.GONE
        hideInput()
        bar.removeAllViews()
        bar.addView(button("✕ Close") { finish() })
        val count = store.list().size
        when (next) {
            Mode.READER -> {
                bar.addView(button("☰ Contents") { toggleContents() })
                bar.addView(button("Guides ($count)") { showList() })
                bar.addView(button("Find") { showInput(true) })
                bar.addView(button("A−") { zoom(-10) })
                bar.addView(button("A+") { zoom(10) })
                help.text = if (onSecondScreen) "Drag to scroll. ☰ Contents jumps to a section. Your place is kept."
                    else "Up / Down scroll, L1 / R1 a page, B closes. Your place is kept."
            }
            Mode.BROWSER -> {
                bar.addView(button("‹ Back") { if (browser.canGoBack()) browser.goBack() })
                bar.addView(button("⤓ Save guide") { startSave() })
                bar.addView(button("GameFAQs") { browser.loadUrl(gameFaqsPage(game, system)) })
                bar.addView(button("Neoseeker") { browser.loadUrl(neoseekerPage(game, system)) })
                bar.addView(button("Search") { browser.loadUrl(webSearch(game, system)) })
                if (count > 0) bar.addView(button("Guides ($count)") { showList() })
                help.text = "Open a guide: a GameFAQs guide is saved for this game at once; " +
                    "on another page tap ⤓ Save guide."
            }
            Mode.LIST -> {
                if (reading != null) bar.addView(button("‹ Reader") { reading?.let { openGuide(it) } })
                bar.addView(button("+ Find a guide") { findGuide() })
                bar.addView(button("+ Web address") { showInput(false) })
                help.text = "This game's guides. Tap one to read it."
            }
        }
    }

    private fun showInput(find: Boolean) {
        inputForFind = find
        inputRow.removeAllViews()
        input.setText("")
        input.hint = if (find) "Find in this guide" else "https://… a guide's web address"
        input.imeOptions = if (find) EditorInfo.IME_ACTION_SEARCH else EditorInfo.IME_ACTION_GO
        inputRow.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (find) {
            inputRow.addView(button("‹") { reader.findNext(false) })
            inputRow.addView(button("›") { reader.findNext(true) })
        } else {
            inputRow.addView(button("Add") { submitInput() })
        }
        inputRow.addView(button("✕") { hideInput() })
        inputRow.visibility = View.VISIBLE
        // Typing needs the window's focus (see hideInput).
        if (onSecondScreen) takeKeys(true)
        input.requestFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.showSoftInput(input, 0)
    }

    private fun hideInput() {
        if (inputRow.visibility != View.VISIBLE) return
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(input.windowToken, 0)
        inputRow.visibility = View.GONE
        if (ready) reader.clearMatches()
        // Over the shelf the main screen gets the keys back; beside a game
        // the guide keeps them until the player taps the game's screen,
        // never a focused screen without a window taking its keys.
        if (onSecondScreen && !besideGame) {
            takeKeys(false)
            giveBackFocus()
        }
    }

    /**
     * Starting here made the second screen Android's focused display, and
     * this window takes no keys there, so the controller's keys waited for
     * a window that never came: after 5 s Android said D-Slot isn't
     * responding. D-Slot's own task is brought back to the front on the main
     * screen, which makes that screen the focused one again; the guide stays
     * up on the second.
     */
    private fun giveBackFocus() {
        if (isFinishing || isDestroyed) return
        try {
            val tasks = getSystemService(android.app.ActivityManager::class.java)?.appTasks.orEmpty()
            tasks.firstOrNull { it.taskInfo?.baseActivity?.className == MainActivity::class.java.name }
                ?.moveToFront()
        } catch (error: Exception) {
            DSlotLog.w("GuideActivity", "Cannot give the controller back to the shelf", error)
        }
    }

    private fun submitInput() {
        val value = input.text.toString().trim()
        if (inputForFind) {
            if (value.isNotEmpty()) reader.findAllAsync(value)
            return
        }
        val url = if (value.startsWith("http://") || value.startsWith("https://")) value else "https://$value"
        if (!GuideText.isWebAddress(url)) {
            status.text = "That isn't a web address."
            return
        }
        hideInput()
        // A shortcut: the page read on the web, kept in this game's list.
        val name = url.removePrefix("https://").removePrefix("http://")
        val now = System.currentTimeMillis()
        background { runCatching { store.add(name, url, "link", null, now) } }
        status.text = "Added to this game's guides."
        showBrowser(url)
    }

    // ----------------------------------------------------------- guides ---

    /** Off the UI thread: this game's guides (the first Guide's kept page
     *  and offline copy among them), then the last-read one, else finding one. */
    private fun open() {
        if (game.isBlank()) {
            store = GuideStore(gameDir(this, "_"))
            show(Mode.LIST)
            status.text = "No game chosen. Choose one on the shelf, then open its guide."
            return
        }
        val app = applicationContext
        val dir = gameDir(app, key)
        val ticket = ++opening
        watchOpening(ticket)
        background {
            val loaded = GuideStore(dir)
            adoptOldGuide(app, loaded)
            main.post {
                if (isDestroyed || ticket != opening) return@post
                store = loaded
                val last = loaded.list().firstOrNull()
                if (last != null) openGuide(last) else findGuide()
            }
        }
    }

    /** The kept page and offline copy of the first Guide, as this game's guides. */
    private fun adoptOldGuide(context: Context, into: GuideStore) {
        val prefs = prefs(context)
        val url = prefs.getString("url_$key", null)
        val old = File(File(context.filesDir, "Guides"), "$key.mht")
        if (url == null && !old.isFile) return
        val now = System.currentTimeMillis()
        try {
            if (old.isFile) into.adopt("Saved page", url.orEmpty(), "mht", old, now)
            else if (url != null) into.add(url.removePrefix("https://"), url, "link", null, now)
            prefs.edit().remove("url_$key").remove("scroll_$key").apply()
        } catch (error: Exception) {
            DSlotLog.w("GuideActivity", "Cannot adopt the first Guide's page", error)
        }
    }

    /** A step that hasn't answered in 8 s says so, never a frozen screen. */
    private fun watchOpening(ticket: Int) {
        main.postDelayed({
            if (!isDestroyed && ticket == opening && status.text.startsWith("Opening")) {
                status.text = "This is taking long. Tap Guides, or Close and try again."
                if (::store.isInitialized) show(Mode.LIST)
            }
        }, 8_000L)
    }

    private fun findGuide() {
        autoPick = true
        show(Mode.BROWSER)
        status.text = "Finding guides for ${searchName(game)}…"
        browser.loadUrl(gameFaqsPage(game, system))
    }

    private fun showBrowser(url: String) {
        show(Mode.BROWSER)
        browser.loadUrl(url)
    }

    private fun openGuide(guide: GuideStore.Guide) {
        val ticket = ++opening
        val now = System.currentTimeMillis()
        if (guide.kind == "link") {
            reading = null
            background { runCatching { store.save(); store.opened(guide.id, now) } }
            showBrowser(guide.source)
            return
        }
        status.text = "Opening ${guide.title}…"
        watchOpening(ticket)
        background {
            runCatching { store.save(); store.opened(guide.id, now) }
            // The reader's page, made here: a long guide takes a moment.
            val made: Pair<GuideText.Page, String>? = if (guide.kind == "mht") null else try {
                val text = store.file(guide).readText()
                val page = if (guide.kind == "txt") GuideText.txt(text) else GuideText.html(text)
                page to GuideText.document(page, guide.title, guide.position)
            } catch (error: Exception) {
                DSlotLog.w("GuideActivity", "Cannot read the guide", error)
                Pair(GuideText.Page("", emptyList()), "")
            }
            main.post {
                if (isDestroyed || ticket != opening) return@post
                if (made != null && made.second.isEmpty()) {
                    status.text = "This guide's file is missing. Find it again, or remove it."
                    showList()
                    return@post
                }
                reading = guide
                headings = made?.first?.headings.orEmpty()
                show(Mode.READER)
                if (made == null) {
                    reader.loadUrl(Uri.fromFile(store.file(guide)).toString())
                } else {
                    val base = guide.source.takeIf { GuideText.isWebAddress(it) } ?: "https://gamefaqs.gamespot.com/"
                    reader.loadDataWithBaseURL(base, made.second, "text/html", "utf-8", null)
                }
                status.text = guide.title
            }
        }
    }

    private fun showList() {
        ++opening
        background { runCatching { store.save() } }
        show(Mode.LIST)
        listView.removeAllViews()
        val guides = store.list()
        if (guides.isEmpty()) {
            listView.addView(text(15f, DSlotUi.muted).apply {
                text = "No guides kept for this game yet. Tap + Find a guide."
            })
        }
        for (guide in guides) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, pad / 2, 0, pad / 2)
            }
            val what = when (guide.kind) { "link" -> "web page"; "mht" -> "saved page"; "txt" -> "text, offline"; else -> "offline" }
            row.addView(button("${guide.title}  ·  $what") { openGuide(guide) }.apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                maxLines = 2
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginEnd = pad }
            })
            // The page a saved guide came from, should it be wanted.
            if (guide.kind != "link" && GuideText.isWebAddress(guide.source)) {
                row.addView(button("Site") { showBrowser(guide.source) })
            }
            row.addView(button("Remove") {
                if (reading?.id == guide.id) reading = null
                background {
                    runCatching { store.remove(guide.id) }
                    main.post { if (!isDestroyed && mode == Mode.LIST) showList() }
                }
            })
            listView.addView(row)
        }
    }

    private fun toggleContents() {
        if (contentsScroll.visibility == View.VISIBLE) { contentsScroll.visibility = View.GONE; return }
        contentsView.removeAllViews()
        if (headings.isEmpty()) {
            status.text = "This guide has no sections to list: use Find."
            return
        }
        for (heading in headings) {
            contentsView.addView(text(15f, DSlotUi.ink).apply {
                text = heading.title
                setPadding(pad * (1 + 2 * (heading.level - 1).coerceIn(0, 3)), pad + pad / 2, pad, pad + pad / 2)
                isClickable = true
                setOnClickListener {
                    contentsScroll.visibility = View.GONE
                    reader.evaluateJavascript("go('${heading.id}')", null)
                }
            })
        }
        contentsScroll.visibility = View.VISIBLE
    }

    private fun zoom(step: Int) {
        val next = (reader.settings.textZoom + step).coerceIn(60, 240)
        reader.settings.textZoom = next
        browser.settings.textZoom = next
        prefs(this).edit().putInt(KEY_ZOOM, next).apply()
    }

    /** The reader page's place, reported as it scrolls. */
    private inner class Bridge {
        @JavascriptInterface
        fun position(at: Float) {
            main.post { reading?.let { store.position(it.id, at) } }
        }
    }

    // ------------------------------------------------------------ saving ---

    private fun browserLoaded(url: String) {
        val saving = job
        if (saving != null) {
            if (saving.awaiting != null) { saving.awaiting = null; readPage(saving) }
            return
        }
        status.text = browser.title?.takeIf { it.isNotBlank() } ?: url
        // A GameFAQs guide is saved for this game as soon as it opens.
        if (GAMEFAQS_GUIDE.containsMatchIn(url)) { autoPick = false; startSave(); return }
        // The game's list of guides, reached while finding one: its first
        // (GameFAQs lists the most complete first) opens; Back shows the list.
        if (autoPick && GAMEFAQS_LIST.containsMatchIn(url)) {
            autoPick = false
            browser.evaluateJavascript(PICK_JS) { raw ->
                val first = try { JSONTokener(raw).nextValue() as? String } catch (_: Exception) { null }
                if (!first.isNullOrBlank() && GAMEFAQS_GUIDE.containsMatchIn(first) && mode == Mode.BROWSER && job == null) {
                    status.text = "Opening the first guide for ${searchName(game)} (‹ Back shows them all)…"
                    browser.loadUrl(first)
                }
            }
        } else if (autoPick && GAMEFAQS_GAME.containsMatchIn(url)) {
            // The game's own page: on to its guides.
            browser.loadUrl(url.substringBefore('?').trimEnd('/') + "/faqs")
        } else if (url.contains("gamefaqs.gamespot.com")) autoPick = false
    }

    private fun startSave() {
        val url = browser.url ?: return
        if (!GuideText.isWebAddress(url)) {
            status.text = "Open a guide's page first."
            return
        }
        val title = browser.title.orEmpty().removeSuffix(" - GameFAQs").ifBlank { url }
        val saving = SaveJob(url, title)
        saving.seen += url
        job = saving
        status.text = "Saving this guide for ${searchName(game)}…"
        readPage(saving)
    }

    /** The page's guide text: GameFAQs' own FAQ body, else the page's main
     *  part; then the next page of the guide, until its last. */
    private fun readPage(saving: SaveJob) {
        browser.evaluateJavascript(EXTRACT_JS) { raw ->
            if (job !== saving) return@evaluateJavascript
            val found = try {
                JSONObject(JSONTokener(raw).nextValue() as String)
            } catch (_: Exception) { null }
            val kind = found?.optString("kind").orEmpty()
            val content = found?.optString("content").orEmpty()
            if (kind.isNotEmpty() && content.isNotBlank() && (saving.kind.isEmpty() || saving.kind == kind)) {
                saving.kind = kind
                if (saving.parts.isNotEmpty()) saving.parts.append(if (kind == "txt") "\n\n" else "\n<hr>\n")
                saving.parts.append(content)
                saving.pages++
            }
            val next = found?.optString("next").orEmpty()
            if (saving.pages in 1 until MAX_PAGES && next.isNotBlank() && next !in saving.seen && sameGuide(saving.first, next)) {
                saving.seen += next
                saving.awaiting = next
                status.text = "Saving this guide: page ${saving.pages + 1}…"
                browser.loadUrl(next)
                return@evaluateJavascript
            }
            finishSave(saving)
        }
    }

    private fun finishSave(saving: SaveJob) {
        job = null
        if (saving.parts.length < MIN_GUIDE_CHARS) {
            // Not readable as a guide: the web page stays, and says so.
            status.text = "Couldn't read this page as a guide, so it's shown as the web page. " +
                "+ Web address in Guides keeps it as a shortcut."
            return
        }
        val content = saving.parts.toString()
        val now = System.currentTimeMillis()
        status.text = "Saving this guide for ${searchName(game)}…"
        background {
            val guide = try {
                store.add(saving.title, saving.first, saving.kind, content, now)
            } catch (error: Exception) {
                DSlotLog.e("GuideActivity", "Cannot save the guide", error)
                null
            }
            main.post {
                if (isDestroyed) return@post
                if (guide == null) {
                    status.text = "Couldn't save this guide on the handheld."
                    return@post
                }
                openGuide(guide)
                main.postDelayed({
                    if (!isDestroyed && reading?.id == guide.id) status.text = "Saved for ${searchName(game)}" +
                        (if (saving.pages > 1) " (${saving.pages} pages)" else "") + ": it opens here next time, offline."
                }, 600L)
            }
        }
    }

    /** The next page belongs to the same guide: same site, same guide path. */
    private fun sameGuide(first: String, next: String): Boolean {
        val a = Uri.parse(first)
        val b = Uri.parse(next)
        if (a.host != b.host) return false
        val depth = if (a.host.orEmpty().contains("gamefaqs")) 4 else 2
        val path = a.pathSegments.take(depth)
        return path.isNotEmpty() && b.pathSegments.take(depth) == path
    }

    // ------------------------------------------------------------- life ---

    override fun onPause() {
        if (::store.isInitialized) background { runCatching { store.save() } }
        super.onPause()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // On the main screen a pad scrolls: up and down by a few lines, the
        // shoulders by a screen. Typing keeps its keys.
        if (currentFocus is EditText && keyCode != KeyEvent.KEYCODE_BACK) return super.onKeyDown(keyCode, event)
        if (keyCode == KeyEvent.KEYCODE_BUTTON_B || keyCode == KeyEvent.KEYCODE_BACK) {
            when {
                inputRow.visibility == View.VISIBLE -> hideInput()
                contentsScroll.visibility == View.VISIBLE -> contentsScroll.visibility = View.GONE
                ready && mode == Mode.BROWSER && browser.canGoBack() -> browser.goBack()
                ready && mode != Mode.READER && reading != null -> reading?.let { openGuide(it) }
                else -> finish()
            }
            return true
        }
        if (!ready) return super.onKeyDown(keyCode, event)
        val view = if (mode == Mode.BROWSER) browser else reader
        val page = (view.height * 0.85f).toInt()
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> view.scrollBy(0, DSlotUi.dp(this, 80))
            KeyEvent.KEYCODE_DPAD_UP -> view.scrollBy(0, -DSlotUi.dp(this, 80))
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_PAGE_DOWN -> view.scrollBy(0, page)
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_PAGE_UP -> view.scrollBy(0, -page)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        main.removeCallbacks(achievementsAgain)
        ++opening
        job = null
        if (::store.isInitialized) {
            val kept = store
            background { runCatching { kept.save() } }
        }
        io.shutdown()
        if (::reader.isInitialized) reader.destroy()
        if (::browser.isInitialized) browser.destroy()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_GAME = "game"
        private const val EXTRA_SYSTEM = "system"
        private const val EXTRA_KEY = "key"
        private const val EXTRA_BESIDE_GAME = "beside_game"
        private const val EXTRA_URI = "uri"
        private const val EXTRA_PLATFORM = "platform"
        private const val EXTRA_RETROARCH = "retroarch"
        private const val EXTRA_TAB = "tab"
        private const val KEY_TAB = "beside_tab"
        /** The open tab and a pressed card: the same on every theme. */
        private val RAISED = 0xFF3C3C44.toInt() // Color.rgb(60, 60, 68), which unit tests can't call
        private const val NOT_ANSWERING = "RetroArch isn't answering"
        private const val FIX_OFFER_NOTE = "Its Network Commands are off. D-Slot can turn them on: it " +
            "starts RetroArch with a small settings file of its own (dslot-retroarch.cfg, in your ROM " +
            "folder) that switches them on and then loads your retroarch.cfg. Settings you change while " +
            "playing from D-Slot are saved in that file. Or do it yourself in RetroArch: Settings > " +
            "Network > Network Commands."
        private const val FIX_ON_NOTE = "D-Slot's settings file is on, and takes effect when a game " +
            "starts: quit this one and start it again from D-Slot. If it stays like this, turn on " +
            "Settings > Network > Network Commands in RetroArch."

        /** The tab the in-game screen opens on: the Guide when the shelf's
         *  second screen was on its Guide page, else the one used last. */
        fun besideTab(context: Context, guidePage: Boolean): String =
            if (guidePage) Tab.GUIDE.name else prefs(context).getString(KEY_TAB, null) ?: Tab.GAME.name
        private const val PREFS = "dslot_guides"
        private const val KEY_ZOOM = "text_zoom"
        private const val MAX_PAGES = 80
        private const val MIN_GUIDE_CHARS = 400
        /** One of GameFAQs' guides: /<system>/<game>/faqs/<number>. */
        private val GAMEFAQS_GUIDE = Regex("""^https://gamefaqs\.gamespot\.com/[^/]+/[^/]+/faqs/\d+""")
        /** A game's list of guides on GameFAQs: /<system>/<game>/faqs. */
        private val GAMEFAQS_LIST = Regex("""^https://gamefaqs\.gamespot\.com/[^/]+/[^/]+/faqs/?(\?.*)?$""")

        /** A game's page on GameFAQs: /<system>/<game>. */
        private val GAMEFAQS_GAME = Regex("""^https://gamefaqs\.gamespot\.com/[^/]+/\d+-[^/?]+/?(\?.*)?$""")

        /** The first guide on a GameFAQs list of the game's guides. */
        private const val PICK_JS = """(function(){var base=location.pathname.replace(/\/faqs\/?$/,'');
var as=document.querySelectorAll('a[href]');for(var i=0;i<as.length;i++){try{var u=new URL(as[i].href);
if(u.hostname==location.hostname&&u.pathname.indexOf(base+'/faqs/')==0&&/\/faqs\/\d+$/.test(u.pathname))return u.href;}catch(e){}}
return '';})()"""

        /**
         * Reads a guide page in the web view (with its own session, which
         * GameFAQs serves as a browser): GameFAQs' FAQ text (its <pre>
         * spans), else its HTML guide's sections, else the page's main part,
         * without scripts, frames or ads, its pictures and links made
         * absolute; and the guide's next page, if it has one.
         */
        private val EXTRACT_JS = """
(function(){
 function clean(n){var c=n.cloneNode(true);
  c.querySelectorAll('script,style,iframe,noscript,form,ins,button,nav,aside,.ad,.ads,[class*="advert"],[id*="advert"]').forEach(function(e){e.remove();});
  c.querySelectorAll('img').forEach(function(i){var s=i.getAttribute('data-src')||i.getAttribute('src');
   if(s){try{i.setAttribute('src',new URL(s,location.href).href);}catch(e){}}
   i.removeAttribute('srcset');i.removeAttribute('width');i.removeAttribute('height');i.removeAttribute('style');});
  c.querySelectorAll('a[href]').forEach(function(a){a.setAttribute('href',a.href);});
  return c.innerHTML;}
 var r={title:document.title,kind:'',content:'',next:''};
 var pres=document.querySelectorAll('#faqwrap pre, #faqtext pre, .faqtext pre, .ftext pre, pre[id^="faqspan"]');
 if(!pres.length){var big=null;document.querySelectorAll('pre').forEach(function(p){
  if((p.innerText||'').length>1500&&(!big||p.innerText.length>big.innerText.length))big=p;});if(big)pres=[big];}
 if(pres.length){var t=[];pres.forEach(function(p){t.push(p.innerText);});r.kind='txt';r.content=t.join('\n');}
 else{var parts=document.querySelectorAll('#faqwrap .ffaq, div.ffaq');
  if(parts.length){var h='';parts.forEach(function(p){h+=clean(p);});r.kind='html';r.content=h;}
  else{var m=document.querySelector('#faqwrap, .guide-content, .guide_content, [itemprop="articleBody"], article, main');
   if(m){r.kind='html';r.content=clean(m);}}}
 var nx=document.querySelector('a[rel="next"], link[rel="next"]');
 if(!nx){var as=document.querySelectorAll('a');for(var i=0;i<as.length;i++){var s=(as[i].innerText||'').trim();
  if(/^next(\s+page)?\s*[›»>]*$/i.test(s)){nx=as[i];break;}}}
 if(nx&&nx.href)r.next=nx.href;
 return JSON.stringify(r);
})()
"""

        /** The guide open now, to close with D-Slot or after its game. */
        @Volatile private var current: WeakReference<GuideActivity>? = null

        private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        private fun textZoom(context: Context): Int = prefs(context).getInt(KEY_ZOOM, 100)
        private fun gameDir(context: Context, key: String) = File(File(context.filesDir, "Guides"), key.ifBlank { "_" })

        private val TAGS = Regex("""\([^)]*\)|\[[^\]]*\]""")

        /** A game's guides are filed under its name, lower case, letters and digits. */
        fun keyOf(game: String): String =
            game.lowercase(Locale.ROOT).replace(TAGS, "").filter { it.isLetterOrDigit() }

        /**
         * The game's name as the guide sites write it: no region or dump
         * tags, No-Intro's "Legend of Zelda, The - A Link to the Past" as
         * "The Legend of Zelda A Link to the Past", underscores as spaces.
         */
        fun searchName(game: String): String {
            val plain = game.replace(TAGS, " ").replace('_', ' ').replace(Regex("""\s+"""), " ").trim()
            val parts = plain.split(" - ").map { part ->
                val t = part.trim()
                if (t.endsWith(", The", ignoreCase = true)) "The " + t.dropLast(5).trim() else t
            }
            return parts.joinToString(" ").replace(Regex("""\s+"""), " ").trim()
        }

        private fun enc(text: String) = URLEncoder.encode(text, "UTF-8")

        private fun query(vararg words: String) = words.filter { it.isNotBlank() }.joinToString(" ")

        /** The game's GameFAQs page: DuckDuckGo's first result ("\" query) for
         *  its name and system on GameFAQs, where its guides are listed. */
        fun gameFaqsPage(game: String, system: String): String =
            "https://duckduckgo.com/?q=" + enc("\\ " + query(searchName(game), system, "guides site:gamefaqs.gamespot.com"))

        /** The game's walkthrough on Neoseeker, found the same way. */
        fun neoseekerPage(game: String, system: String): String =
            "https://duckduckgo.com/?q=" + enc("\\ " + query(searchName(game), system, "walkthrough site:neoseeker.com"))

        /** A web search for the game's guides, by its name and system. */
        fun webSearch(game: String, system: String): String =
            "https://duckduckgo.com/?q=" + enc(query(searchName(game), system, "walkthrough guide"))

        /** The game has a guide kept (a file's size: cheap on the UI thread). */
        fun hasGuide(context: Context, game: String): Boolean {
            val key = keyOf(game)
            if (key.isBlank()) return false
            return File(gameDir(context, key), "guides.json").let { it.isFile && it.length() > 2 } ||
                File(File(context.filesDir, "Guides"), "$key.mht").isFile
        }

        /**
         * Opens the guide of [game] ([system] its shelf's name): on a second
         * screen when the handheld has one (in its own task, so it stays
         * beside a game), else over D-Slot. [besideGame]: opened with a game
         * sent to an emulator, and closed when D-Slot comes back.
         */
        fun open(activity: Activity, game: String, system: String = "", besideGame: Boolean = false,
                 uri: String = "", platform: String = "", retroArch: Boolean = false, tab: String = "") {
            if (keyOf(game).isBlank()) {
                DSlotToast.makeText(activity, "Choose a game on the shelf first.", Toast.LENGTH_SHORT).show()
                return
            }
            val intent = Intent(activity, GuideActivity::class.java)
                .putExtra(EXTRA_GAME, game)
                .putExtra(EXTRA_SYSTEM, system)
                .putExtra(EXTRA_KEY, keyOf(game))
                .putExtra(EXTRA_BESIDE_GAME, besideGame)
                .putExtra(EXTRA_URI, uri)
                .putExtra(EXTRA_PLATFORM, platform)
                .putExtra(EXTRA_RETROARCH, retroArch)
                .putExtra(EXTRA_TAB, tab)
                // One guide task, replaced by the next game's guide: a new task
                // each time piled up a WebView per game played.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            launcherDisplay = SecondScreen.ownDisplayId(activity)
            val second = SecondScreen.otherDisplay(activity,
                activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
            if (second != null) {
                try {
                    val options = ActivityOptions.makeBasic().setLaunchDisplayId(second.displayId)
                    activity.startActivity(intent, options.toBundle())
                    return
                } catch (error: Exception) {
                    DSlotLog.e("GuideActivity", "Cannot open the guide on the second screen", error)
                }
            }
            try {
                activity.startActivity(intent)
            } catch (error: Exception) {
                DSlotLog.e("GuideActivity", "Cannot open the guide", error)
                DSlotToast.makeText(activity, "Couldn't open the guide.", Toast.LENGTH_SHORT).show()
            }
        }

        /** D-Slot is back from the emulator: the guide that opened beside the
         *  game goes, so the second screen shows the shelf's cart again. */
        fun closeBesideGame() {
            val guide = current?.get() ?: return
            if (guide.intent.getBooleanExtra(EXTRA_BESIDE_GAME, false)) guide.finishAndRemoveTask()
        }

        /** The guide is up on the second screen. The second screen's own
         *  picture (a presentation, which Android draws above any activity
         *  on that display) stays away meanwhile, or it hid the guide. */
        fun onSecondScreen(): Boolean =
            current?.get()?.let { it.onSecondScreen && !it.isFinishing && !it.isDestroyed } == true

        /** A guide for [game] is up already (kept when its game starts). */
        fun isOpenFor(game: String): Boolean =
            current?.get()?.let { !it.isFinishing && !it.isDestroyed && it.key == keyOf(game) } == true

        /** D-Slot is closing: its guide goes with it. */
        fun closeAll() {
            current?.get()?.finishAndRemoveTask()
        }

        /** The screen D-Slot was on when it last opened a guide. */
        @Volatile private var launcherDisplay = Display.DEFAULT_DISPLAY
    }
}

/** Children left to right, onto a new row when the next doesn't fit. */
private class FlowRow(context: Context, private val gap: Int) : ViewGroup(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = View.MeasureSpec.getSize(widthMeasureSpec)
        val room = (width - paddingLeft - paddingRight).coerceAtLeast(1)
        var x = 0
        var y = 0
        var line = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            child.measure(View.MeasureSpec.makeMeasureSpec(room, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + child.measuredWidth > room) { x = 0; y += line + gap; line = 0 }
            x += child.measuredWidth + gap
            line = maxOf(line, child.measuredHeight)
        }
        setMeasuredDimension(width, y + line + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val room = (r - l - paddingLeft - paddingRight).coerceAtLeast(1)
        var x = 0
        var y = 0
        var line = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            if (x > 0 && x + child.measuredWidth > room) { x = 0; y += line + gap; line = 0 }
            child.layout(paddingLeft + x, paddingTop + y,
                paddingLeft + x + child.measuredWidth, paddingTop + y + child.measuredHeight)
            x += child.measuredWidth + gap
            line = maxOf(line, child.measuredHeight)
        }
    }
}
