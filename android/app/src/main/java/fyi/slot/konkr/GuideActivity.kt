package fyi.slot.konkr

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
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.lang.ref.WeakReference
import java.net.URLEncoder
import java.util.Locale

/**
 * A game's guide (Dmussi fork), like Pixel Guide: it opens on the selected
 * game's own guide page, the player keeps the walkthrough they like with
 * ★ Keep (reopened next time at the same place), and Save offline keeps a
 * copy for reading with no connection. Nothing is fetched behind the
 * player's back.
 *
 * A first opening lands on the game's GameFAQs page (the first result of a
 * search for its title and system there), never on a site's home page;
 * Search shows a web search's results for the title and system.
 *
 * On a dual-screen handheld it opens on the second screen in a task of its
 * own, beside D-Slot or the emulator on the first. It is touch only there:
 * its window never takes the input focus (but while typing in Find), so the
 * controller keeps driving the shelf or the game.
 */
class GuideActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var status: TextView
    private lateinit var keep: TextView
    private lateinit var findRow: LinearLayout
    private lateinit var find: EditText
    private var game = ""
    private var system = ""
    private var key = ""
    private var restoreScroll = -1
    /** On another display than the main one: touch only. */
    private var onSecondScreen = false
    /** Opened with a game sent to an emulator (closed when D-Slot is back). */
    private var besideGame = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = WeakReference(this)
        game = intent.getStringExtra(EXTRA_GAME).orEmpty()
        system = intent.getStringExtra(EXTRA_SYSTEM).orEmpty()
        key = intent.getStringExtra(EXTRA_KEY).orEmpty().ifBlank { keyOf(game) }
        onSecondScreen = (display?.displayId ?: Display.DEFAULT_DISPLAY) != Display.DEFAULT_DISPLAY
        besideGame = intent.getBooleanExtra(EXTRA_BESIDE_GAME, false)
        if (onSecondScreen) takeKeys(false)
        val font = SlotUi.font(this)
        val pad = SlotUi.dp(this, 6)

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.textZoom = textZoom(this@GuideActivity)
            setBackgroundColor(Color.WHITE)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    // Web pages only: an app link (intent:, market:) would
                    // leave the guide for another app.
                    val scheme = request.url.scheme?.lowercase(Locale.ROOT)
                    return scheme == null || scheme !in setOf("http", "https", "about", "data", "file")
                }
                override fun onPageFinished(view: WebView, url: String) {
                    showPlace(view.title?.takeIf { it.isNotBlank() && !url.startsWith(it) })
                    if (restoreScroll > 0 && url == savedUrl(this@GuideActivity, key)) {
                        val y = restoreScroll
                        restoreScroll = -1
                        view.postDelayed({ view.scrollTo(0, y) }, 400)
                    }
                }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (!request.isForMainFrame) return
                    val offline = offlineFile(this@GuideActivity, key)
                    if (offline.isFile) {
                        status.text = "No connection: showing the copy saved for offline reading."
                        view.loadUrl(Uri.fromFile(offline).toString())
                    } else {
                        status.text = "Couldn't load the guide (${error.description}). Check the connection, then tap Search."
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, progress: Int) {
                    if (progress < 100) status.text = "Loading… $progress%"
                }
            }
        }
        status = text(font, 12f, SlotUi.muted).apply {
            maxLines = 2
            setPadding(pad * 2, 0, pad * 2, pad)
        }

        keep = button(font, pad, "★ Keep") { keepThisGuide() }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(button(font, pad, "✕ Close") { finish() })
            addView(button(font, pad, "‹ Back") { if (web.canGoBack()) web.goBack() })
            addView(keep)
            addView(button(font, pad, "Search") { web.loadUrl(webSearch(game, system)) })
            addView(button(font, pad, "Find") { toggleFind() })
            addView(button(font, pad, "A−") { zoom(-10) })
            addView(button(font, pad, "A+") { zoom(10) })
            addView(button(font, pad, "Save offline") { saveOffline() })
        }
        find = EditText(this).apply {
            hint = "Find in this page"
            textSize = 14f
            setTextColor(SlotUi.ink)
            setHintTextColor(SlotUi.muted)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ ->
                web.findAllAsync(text.toString()); true
            }
        }
        findRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(pad, 0, pad, 0)
            addView(find, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(button(font, pad, "Next") { web.findNext(true) })
        }
        val title = text(font, 16f, SlotUi.accent).apply {
            text = listOf(searchName(game).ifBlank { "Guide" }, system).filter { it.isNotBlank() }
                .joinToString("  ·  ")
            setPadding(pad * 2, pad, pad * 2, 0)
            maxLines = 1
        }
        val help = text(font, 12f, SlotUi.muted).apply {
            text = if (onSecondScreen) {
                "Drag to scroll, pinch to zoom. ★ Keep: this page opens next time, where you left it."
            } else {
                "Up / Down scroll, L1 / R1 a page, B back. ★ Keep: this page opens next time."
            }
            setPadding(pad * 2, 0, pad * 2, 0)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SlotUi.background)
            addView(title)
            addView(help)
            addView(HorizontalScrollView(this@GuideActivity).apply {
                isHorizontalScrollBarEnabled = false
                addView(bar)
            })
            addView(findRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(status)
            addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        setContentView(root)
        showKept()
        // Opened over the shelf: the shelf's screen gets the controller back
        // (see giveBackFocus). Beside a game, the emulator started after us.
        if (onSecondScreen && !besideGame) root.postDelayed({ giveBackFocus() }, 300L)
        open()
    }

    private fun text(font: Typeface, size: Float, colour: Int) = TextView(this).apply {
        typeface = font; textSize = size; setTextColor(colour)
    }

    private fun button(font: Typeface, pad: Int, label: String, action: () -> Unit) = TextView(this).apply {
        text = label
        typeface = font
        textSize = 15f
        setTextColor(SlotUi.ink)
        // Big enough for a finger.
        minHeight = SlotUi.dp(this@GuideActivity, 40)
        gravity = Gravity.CENTER
        setPadding(pad * 3, pad, pad * 3, pad)
        background = SlotUi.rowBackground(this@GuideActivity, false)
        isFocusable = true
        setOnClickListener { action() }
        setOnFocusChangeListener { v, focused ->
            v.background = SlotUi.rowBackground(this@GuideActivity, focused)
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = pad }
    }

    /** The window takes the keys (and the keyboard), or leaves them to the
     *  main screen's D-Slot or emulator. */
    private fun takeKeys(take: Boolean) {
        if (take) window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        else window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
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
            SlotLog.w("GuideActivity", "Cannot give the controller back to the shelf", error)
        }
    }

    /** The kept guide, else the offline copy, else the game's GameFAQs page. */
    private fun open() {
        if (game.isBlank()) {
            status.text = "No game chosen. Choose one on the shelf, then open its guide."
            return
        }
        val saved = savedUrl(this, key)
        val offline = offlineFile(this, key)
        restoreScroll = savedScroll(this, key)
        when {
            saved != null && offline.isFile && !online() -> web.loadUrl(Uri.fromFile(offline).toString())
            saved != null -> web.loadUrl(saved)
            offline.isFile -> web.loadUrl(Uri.fromFile(offline).toString())
            else -> { restoreScroll = -1; web.loadUrl(gameFaqsPage(game, system)) }
        }
    }

    private fun online(): Boolean = try {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        cm.activeNetwork != null
    } catch (_: Exception) { true }

    private fun showPlace(title: String?) {
        val url = web.url
        val kept = url != null && url == savedUrl(this, key)
        status.text = (if (kept) "★ This game's guide. " else "") + (title ?: url.orEmpty())
    }

    private fun showKept() {
        keep.text = if (savedUrl(this, key) != null) "★ Keep this page" else "★ Keep"
    }

    private fun keepThisGuide() {
        val url = web.url ?: return
        if (url.startsWith("file:")) {
            status.text = "This is the offline copy: it is kept already."
            return
        }
        prefs(this).edit().putString("url_$key", url).putInt("scroll_$key", web.scrollY).apply()
        status.text = "★ Kept: this page opens next time you open this game's guide."
        showKept()
    }

    private fun saveOffline() {
        val url = web.url
        if (url == null || url.startsWith("file:")) {
            status.text = "Open a guide page first."
            return
        }
        val target = offlineFile(this, key)
        target.parentFile?.mkdirs()
        web.saveWebArchive(target.absolutePath, false) { path ->
            status.text = if (path != null) "Saved for offline reading." else "Couldn't save this page."
        }
        if (savedUrl(this, key) == null) keepThisGuide()
    }

    private fun toggleFind() {
        val show = findRow.visibility != View.VISIBLE
        findRow.visibility = if (show) View.VISIBLE else View.GONE
        // Typing needs the window's focus. Over the shelf it is given back
        // when Find closes; beside a game the window keeps it (the player
        // taps the game's screen to play), never a focused screen without
        // a window taking keys.
        if (onSecondScreen && (show || !besideGame)) {
            takeKeys(show)
            if (!show) giveBackFocus()
        }
        val ime = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        if (show) {
            find.requestFocus()
            ime?.showSoftInput(find, 0)
        } else {
            ime?.hideSoftInputFromWindow(find.windowToken, 0)
            web.clearMatches()
        }
    }

    private fun zoom(step: Int) {
        val next = (web.settings.textZoom + step).coerceIn(60, 220)
        web.settings.textZoom = next
        prefs(this).edit().putInt(KEY_ZOOM, next).apply()
    }

    override fun onPause() {
        // The reading place, on the kept guide only (not another page browsed to).
        if (::web.isInitialized) {
            val url = web.url
            if (url != null && url == savedUrl(this, key)) {
                prefs(this).edit().putInt("scroll_$key", web.scrollY).apply()
            }
        }
        super.onPause()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // On the main screen a pad scrolls the guide: up and down by a few
        // lines, the shoulders by a screen. Typing in Find keeps its keys.
        if (currentFocus is EditText && keyCode != KeyEvent.KEYCODE_BACK) return super.onKeyDown(keyCode, event)
        val page = (web.height * 0.85f).toInt()
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> web.scrollBy(0, SlotUi.dp(this, 80))
            KeyEvent.KEYCODE_DPAD_UP -> web.scrollBy(0, -SlotUi.dp(this, 80))
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_PAGE_DOWN -> web.scrollBy(0, page)
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_PAGE_UP -> web.scrollBy(0, -page)
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> when {
                findRow.visibility == View.VISIBLE -> toggleFind()
                web.canGoBack() -> web.goBack()
                else -> finish()
            }
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        if (::web.isInitialized) web.destroy()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_GAME = "game"
        private const val EXTRA_SYSTEM = "system"
        private const val EXTRA_KEY = "key"
        private const val EXTRA_BESIDE_GAME = "beside_game"
        private const val PREFS = "slot_guides"
        private const val KEY_ZOOM = "text_zoom"

        /** The guide open now, to close with D-Slot or after its game. */
        @Volatile private var current: WeakReference<GuideActivity>? = null

        private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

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

        /** The game's GameFAQs page: DuckDuckGo's first result ("\" query) for
         *  its name and system on GameFAQs, where its guides are listed. */
        fun gameFaqsPage(game: String, system: String): String =
            "https://duckduckgo.com/?q=" +
                enc("\\ " + listOf(searchName(game), system, "guides site:gamefaqs.gamespot.com")
                    .filter { it.isNotBlank() }.joinToString(" "))

        /** A web search for the game's guides, by its name and system. */
        fun webSearch(game: String, system: String): String =
            "https://duckduckgo.com/?q=" +
                enc(listOf(searchName(game), system, "walkthrough guide").filter { it.isNotBlank() }.joinToString(" "))

        fun savedUrl(context: Context, key: String): String? =
            key.takeIf { it.isNotBlank() }?.let { prefs(context).getString("url_$it", null) }
        private fun savedScroll(context: Context, key: String): Int = prefs(context).getInt("scroll_$key", -1)
        private fun textZoom(context: Context): Int = prefs(context).getInt(KEY_ZOOM, 100)
        fun offlineFile(context: Context, key: String) = File(File(context.filesDir, "Guides"), "$key.mht")

        /** The game has a guide kept (online or saved). */
        fun hasGuide(context: Context, game: String): Boolean =
            keyOf(game).let { it.isNotBlank() && (savedUrl(context, it) != null || offlineFile(context, it).isFile) }

        /**
         * Opens the guide of [game] ([system] its shelf's name): on a second
         * screen when the handheld has one (in its own task, so it stays
         * beside a game), else over D-Slot. [besideGame]: opened with a game
         * sent to an emulator, and closed when D-Slot comes back.
         */
        fun open(activity: Activity, game: String, system: String = "", besideGame: Boolean = false) {
            if (keyOf(game).isBlank()) {
                SlotToast.makeText(activity, "Choose a game on the shelf first.", Toast.LENGTH_SHORT).show()
                return
            }
            val intent = Intent(activity, GuideActivity::class.java)
                .putExtra(EXTRA_GAME, game)
                .putExtra(EXTRA_SYSTEM, system)
                .putExtra(EXTRA_KEY, keyOf(game))
                .putExtra(EXTRA_BESIDE_GAME, besideGame)
                // One guide task, replaced by the next game's guide: a new task
                // each time piled up a WebView per game played.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val second = secondDisplay(activity)
            if (second != null) {
                try {
                    val options = ActivityOptions.makeBasic().setLaunchDisplayId(second.displayId)
                    activity.startActivity(intent, options.toBundle())
                    return
                } catch (error: Exception) {
                    SlotLog.e("GuideActivity", "Cannot open the guide on the second screen", error)
                }
            }
            try {
                activity.startActivity(intent)
            } catch (error: Exception) {
                SlotLog.e("GuideActivity", "Cannot open the guide", error)
                SlotToast.makeText(activity, "Couldn't open the guide.", Toast.LENGTH_SHORT).show()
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

        private fun secondDisplay(context: Context): Display? =
            (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
                .getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }
    }
}
