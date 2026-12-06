package fyi.slot.konkr

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.net.URLEncoder
import java.util.Locale

/**
 * A game's guide (Dmussi fork), like Pixel Guide: the player browses
 * GameFAQs or Neoseeker inside it, picks the walkthrough once, and slot.
 * keeps it for that game with the reading place; Save keeps a copy for
 * reading offline. Nothing is fetched behind the player's back.
 *
 * On a dual-screen handheld it opens on the second screen in a task of
 * its own, so it stays there while RetroArch plays on the first.
 */
class GuideActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var status: TextView
    private lateinit var find: EditText
    private var game = ""
    private var key = ""
    private var restoreScroll = -1

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        game = intent.getStringExtra(EXTRA_GAME).orEmpty()
        key = intent.getStringExtra(EXTRA_KEY).orEmpty().ifBlank { keyOf(game) }
        val font = SlotUi.font(this)
        val pad = SlotUi.dp(this, 6)

        fun button(label: String, action: () -> Unit) = TextView(this).apply {
            text = label
            typeface = font
            textSize = 14f
            setTextColor(SlotUi.ink)
            setPadding(pad * 2, pad, pad * 2, pad)
            background = SlotUi.rowBackground(this@GuideActivity, false)
            isFocusable = true
            setOnClickListener { action() }
            setOnFocusChangeListener { v, focused ->
                v.background = SlotUi.rowBackground(this@GuideActivity, focused)
            }
        }

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.textZoom = textZoom(this@GuideActivity)
            setBackgroundColor(Color.WHITE)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false
                override fun onPageFinished(view: WebView, url: String) {
                    status.text = view.title ?: url
                    if (restoreScroll > 0) {
                        val y = restoreScroll
                        restoreScroll = -1
                        view.postDelayed({ view.scrollTo(0, y) }, 400)
                    }
                }
            }
        }
        status = TextView(this).apply {
            typeface = font; textSize = 12f; setTextColor(SlotUi.muted)
            maxLines = 1; setPadding(pad * 2, 0, pad * 2, pad)
        }
        find = EditText(this).apply {
            hint = "Find in guide"
            textSize = 14f
            setTextColor(SlotUi.ink)
            setHintTextColor(SlotUi.muted)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            visibility = View.GONE
            setOnEditorActionListener { _, _, _ ->
                web.findAllAsync(text.toString()); true
            }
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(button("GameFAQs") { web.loadUrl(gameFaqsSearch(game)) })
            addView(button("Neoseeker") { web.loadUrl(neoseekerSearch(game)) })
            addView(button("★ Use this guide") { useThisGuide() })
            addView(button("Save offline") { saveOffline() })
            addView(button("Find") {
                find.visibility = if (find.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                if (find.visibility == View.VISIBLE) find.requestFocus() else web.clearMatches()
            })
            addView(button("Next") { web.findNext(true) })
            addView(button("A−") { zoom(-10) })
            addView(button("A+") { zoom(10) })
            addView(button("Back") { if (web.canGoBack()) web.goBack() })
            addView(button("Close") { finish() })
        }
        val title = TextView(this).apply {
            text = game.ifBlank { "Guide" }
            typeface = font; textSize = 16f; setTextColor(SlotUi.accent)
            setPadding(pad * 2, pad, pad * 2, 0)
            maxLines = 1
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SlotUi.background)
            addView(title)
            addView(HorizontalScrollView(this@GuideActivity).apply {
                isHorizontalScrollBarEnabled = false
                addView(bar)
            })
            addView(status)
            addView(find, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        setContentView(root)
        open()
    }

    /** The game's own guide, offline when it has no connection, else its search. */
    private fun open() {
        val saved = savedUrl(this, key)
        val offline = offlineFile(this, key)
        restoreScroll = savedScroll(this, key)
        when {
            saved != null && offline.isFile && !online() -> web.loadUrl(Uri.fromFile(offline).toString())
            saved != null -> web.loadUrl(saved)
            offline.isFile -> web.loadUrl(Uri.fromFile(offline).toString())
            else -> { restoreScroll = -1; web.loadUrl(gameFaqsSearch(game)) }
        }
    }

    private fun online(): Boolean = try {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        cm.activeNetwork != null
    } catch (_: Exception) { true }

    private fun useThisGuide() {
        val url = web.url ?: return
        if (url.startsWith("file:")) return
        prefs(this).edit().putString("url_$key", url).putInt("scroll_$key", web.scrollY).apply()
        status.text = "Saved as this game's guide"
    }

    private fun saveOffline() {
        val target = offlineFile(this, key)
        target.parentFile?.mkdirs()
        web.saveWebArchive(target.absolutePath, false) { path ->
            status.text = if (path != null) "Saved for offline reading" else "Couldn't save this page"
        }
        if (savedUrl(this, key) == null) useThisGuide()
    }

    private fun zoom(step: Int) {
        val next = (web.settings.textZoom + step).coerceIn(60, 220)
        web.settings.textZoom = next
        prefs(this).edit().putInt(KEY_ZOOM, next).apply()
    }

    override fun onPause() {
        // The reading place, for the guide this game uses.
        if (savedUrl(this, key) != null && ::web.isInitialized) {
            prefs(this).edit().putInt("scroll_$key", web.scrollY).apply()
        }
        super.onPause()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // A pad scrolls the guide: up and down by a few lines, the
        // shoulders by a screen.
        val page = (web.height * 0.85f).toInt()
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> web.scrollBy(0, SlotUi.dp(this, 80))
            KeyEvent.KEYCODE_DPAD_UP -> web.scrollBy(0, -SlotUi.dp(this, 80))
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_PAGE_DOWN -> web.scrollBy(0, page)
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_PAGE_UP -> web.scrollBy(0, -page)
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                if (web.canGoBack()) web.goBack() else finish()
            }
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onDestroy() {
        if (::web.isInitialized) web.destroy()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_GAME = "game"
        private const val EXTRA_KEY = "key"
        private const val PREFS = "slot_guides"
        private const val KEY_ZOOM = "text_zoom"

        private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        /** A game's guides are filed under its name, lower case, letters and digits. */
        fun keyOf(game: String): String =
            game.lowercase(Locale.ROOT).replace(Regex("""\([^)]*\)|\[[^\]]*\]"""), "")
                .filter { it.isLetterOrDigit() }

        /** The game's name without its tags, for the sites' searches. */
        fun searchName(game: String): String =
            game.replace(Regex("""\([^)]*\)|\[[^\]]*\]"""), " ").replace(Regex("""\s+"""), " ").trim()

        fun gameFaqsSearch(game: String): String =
            "https://gamefaqs.gamespot.com/search?game=" + URLEncoder.encode(searchName(game), "UTF-8")

        fun neoseekerSearch(game: String): String =
            "https://www.neoseeker.com/search/?q=" + URLEncoder.encode(searchName(game) + " walkthrough", "UTF-8")

        fun savedUrl(context: Context, key: String): String? = prefs(context).getString("url_$key", null)
        private fun savedScroll(context: Context, key: String): Int = prefs(context).getInt("scroll_$key", -1)
        private fun textZoom(context: Context): Int = prefs(context).getInt(KEY_ZOOM, 100)
        fun offlineFile(context: Context, key: String) = File(File(context.filesDir, "Guides"), "$key.mht")

        /** The game has a guide picked (online or saved). */
        fun hasGuide(context: Context, game: String): Boolean =
            keyOf(game).let { savedUrl(context, it) != null || offlineFile(context, it).isFile }

        /**
         * Opens the guide: on a second screen when the handheld has one (in
         * its own task, so it stays beside a game), else over slot.
         */
        fun open(activity: Activity, game: String) {
            val intent = Intent(activity, GuideActivity::class.java)
                .putExtra(EXTRA_GAME, game)
                .putExtra(EXTRA_KEY, keyOf(game))
                // One guide task, replaced by the next game's guide: a new task
                // each time piled up a WebView per game played.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val second = secondDisplay(activity)
            try {
                if (second != null) {
                    val options = ActivityOptions.makeBasic().setLaunchDisplayId(second.displayId)
                    activity.startActivity(intent, options.toBundle())
                } else {
                    activity.startActivity(intent)
                }
            } catch (error: Exception) {
                SlotLog.e("GuideActivity", "Cannot open the guide on the second screen", error)
                try { activity.startActivity(intent) } catch (_: Exception) { }
            }
        }

        private fun secondDisplay(context: Context): Display? =
            (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
                .getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
    }
}
