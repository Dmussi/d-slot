package com.dmussi.dslot

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

/**
 * Dual-screen handhelds (AYN Thor, Retroid Pocket Dual and any Android with
 * a second display, Dmussi fork): while the shelf is up, the other screen
 * shows the selected cart's label large, its title and its system.
 *
 * The screen is let go whenever slot. pauses, so melonDS, Azahar or
 * RetroArch can draw both screens of a game they were handed.
 */
internal class SecondScreen(
    private val activity: Activity,
    private val selected: () -> String?,
    /** A photo of a system's console by its shelf key, or null. */
    private val photo: (String) -> ByteArray?,
    /** A system's controller picture with its logo and year under it (PNG). */
    private val console: (String) -> ByteArray?,
) : DisplayManager.DisplayListener {
    private val displays = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val handler = Handler(Looper.getMainLooper())
    private var panel: Panel? = null
    private var shown: String? = null
    private var running = false
    /** When Android last took the picture away itself, and how many times
     *  in a row: it comes back after a pause, never at once (a display that
     *  dismisses each new presentation would otherwise keep the UI thread
     *  making them, and D-Slot stops answering). */
    private var lostAt = 0L
    private var lostInARow = 0
    /** When the Guide page opened the guide (it takes a moment to start). */
    private var guideOpenedAt = 0L

    private fun guideUp(): Boolean = GuideActivity.onSecondScreen() ||
        SystemClock.uptimeMillis() - guideOpenedAt < GUIDE_START_MS

    private val poll = object : Runnable {
        override fun run() {
            if (!running) return
            refresh()
            handler.postDelayed(this, POLL_MS)
        }
    }

    fun start() {
        if (running || !enabled(activity)) return
        running = true
        lostAt = 0L
        lostInARow = 0
        displays.registerDisplayListener(this, handler)
        attach()
        handler.post(poll)
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacks(poll)
        displays.unregisterDisplayListener(this)
        detach()
    }

    /** The screen D-Slot isn't on. Not "any but Android's first": on the
     *  AYANEO Pocket DS D-Slot can be on either (its Dual-Screen settings
     *  move apps between them), and the picture went to the screen D-Slot
     *  itself was on, so the other stayed dark (Diego 2026-12-10). */
    private fun secondDisplay(): Display? = otherDisplay(activity, displays)

    private fun attach() {
        if (panel != null || guideUp()) return
        // D-Slot moved to the screen its picture was on: the picture goes
        // to the other one.
        if (lostAt != 0L) {
            val wait = if (lostInARow >= 3) LOST_GIVE_UP_MS else LOST_WAIT_MS
            if (SystemClock.uptimeMillis() - lostAt < wait) return
        }
        val display = secondDisplay()
        activity.logDisplays(display)
        if (display == null) return
        // A screen Android lets presentations on (most dual-screen
        // handhelds) gets the picture as one; another (the AYANEO Pocket
        // DS's lower screen, no "presentation" screen to Android) through
        // a small activity of D-Slot's there, SecondScreenHost (Diego
        // 2026-12-10).
        val context: Context = if (presentable(display) && !hostOnly()) {
            activity.createDisplayContext(display)
                .createWindowContext(TYPE_PRESENTATION, null)
        } else {
            val host = SecondScreenHost.on(display.displayId)
            if (host == null) {
                SecondScreenHost.open(activity, display.displayId) { if (running) handler.post { attach() } }
                return
            }
            host
        }
        panel = try {
            Panel(context, display, presentable(display) && !hostOnly(), photo, console) { cart ->
                // The picture goes first (Android draws a presentation above
                // any activity on its display: the guide opened under it,
                // hidden), and stays away while the guide is up.
                guideOpenedAt = SystemClock.uptimeMillis()
                handler.post {
                    detach()
                    GuideActivity.open(activity, SecondScreenArt.gameName(cart.uri), cart.system)
                }
            }
                .also { made ->
                    // Android dismisses a presentation itself when its display
                    // goes or changes: it is made again after a pause, not
                    // kept with its loader shut down.
                    made.setOnDismissListener {
                        if (panel === made) {
                            panel = null
                            shown = null
                            val now = SystemClock.uptimeMillis()
                            lostInARow = if (now - lostAt < LOST_GIVE_UP_MS) lostInARow + 1 else 1
                            lostAt = now
                            DSlotLog.i(TAG, "Second screen's picture dismissed by Android ($lostInARow in a row)")
                        }
                    }
                    made.show()
                    DSlotLog.i(TAG, "Second screen's picture on display ${display.displayId}")
                }
        } catch (error: WindowManager.InvalidDisplayException) {
            DSlotLog.e(TAG, "Second display went away", error); null
        } catch (error: Exception) {
            DSlotLog.e(TAG, "Cannot show on the second display", error); null
        }
        shown = null
    }

    private fun detach() {
        // Let go of it first: this dismissal is D-Slot's, not Android's.
        val gone = panel
        panel = null
        shown = null
        try { gone?.dismiss() } catch (_: Exception) { }
        if (gone != null && !gone.presentation) SecondScreenHost.close()
    }

    private fun refresh() {
        if (guideUp()) { if (panel != null) detach(); return }
        // D-Slot was moved to the screen its picture was on (the Pocket
        // DS's Dual-Screen switch): the picture goes to the one left.
        if (panel?.shownOn?.displayId == ownDisplayId(activity)) detach()
        val view = panel ?: run { attach(); panel } ?: return
        // The setup wizard is open: D-Slot and the library so far.
        setupLine?.let { setup ->
            val line = "setup:$setup"
            if (line == shown) return
            shown = line
            view.showSetup(setup)
            return
        }
        val line = try { selected() } catch (_: Throwable) { null }
        Selection.parse(line)?.takeIf { !line.orEmpty().startsWith("@") }?.let { lastCart = it }
        // A window's card (Get Apps, Emulators) over the game last on the shelf.
        windowCard?.let { card ->
            val key = "card:$card"
            if (key == shown) return
            shown = key
            view.showCard(card, lastCart)
            return
        }
        if (line == shown) return
        shown = line
        MenuSelection.parse(line)?.let { menu ->
            if (menu.card.body.isBlank()) view.show(menu.behind ?: lastCart)
            else view.showCard(menu.card, menu.behind ?: lastCart)
            return
        }
        val shelf = SystemSelection.parse(line)
        if (shelf != null) view.showSystem(shelf) else view.show(Selection.parse(line))
    }

    override fun onDisplayAdded(displayId: Int) { if (running) attach() }
    override fun onDisplayRemoved(displayId: Int) {
        if (panel?.shownOn?.displayId == displayId) detach()
    }
    /** A second screen switched off (a lid closed) lets its picture go; the
     *  poll brings it back once the screen is on again. Nothing is made
     *  here: display changes come in bursts. */
    override fun onDisplayChanged(displayId: Int) {
        if (!running) return
        if (panel?.shownOn?.displayId == displayId &&
            displays.getDisplay(displayId)?.state == Display.STATE_OFF) detach()
    }



    /** The shelf's selected cart, as dslot-android publishes it (its shelf
     *  key last, since the second screen's pages). */
    data class Selection(val system: String, val title: String, val uri: String, val platform: String = "") {
        companion object {
            fun parse(line: String?): Selection? {
                val parts = line?.split('\t') ?: return null
                if (parts.size !in 3..4 || parts[2].isBlank()) return null
                return Selection(parts[0], parts[1], parts[2], parts.getOrElse(3) { "" })
            }
        }
    }

    /** A glass card over the bottom screen (Diego 2026-12-18): a menu row
     *  and what it does, or what a window has selected (Get Apps, Emulators). */
    data class Card(val title: String, val subtitle: String, val body: String)

    /** A menu page's highlighted row, as dslot-android publishes it:
     *  "@menu", the page, the row, what it does, then the shelf's cart
     *  line when there is one. */
    data class MenuSelection(val card: Card, val behind: Selection?) {
        companion object {
            fun parse(line: String?): MenuSelection? {
                val parts = line?.split('\t') ?: return null
                if (parts.size < 4 || parts[0] != "@menu") return null
                val behind = if (parts.size > 4) Selection.parse(parts.drop(4).joinToString("\t")) else null
                return MenuSelection(Card(parts[2], parts[1], parts[3]), behind)
            }
        }
    }

    /** The shelves page's highlighted shelf, as dslot-android publishes it:
     *  "@system", its name, its key ("PSX"; none for Recents and
     *  Favorites), its games, and what it is. */
    data class SystemSelection(val name: String, val dir: String, val games: Int, val kind: String) {
        companion object {
            fun parse(line: String?): SystemSelection? {
                val parts = line?.split('\t') ?: return null
                if (parts.size != 5 || parts[0] != "@system") return null
                return SystemSelection(parts[1], parts[2], parts[3].toIntOrNull() ?: 0, parts[4])
            }
        }
    }

    /** The pages a swipe on the second screen turns, in order. */
    enum class Page(val title: String, val art: SecondScreenArt.Kind?) {
        BOX("BOX ART", SecondScreenArt.Kind.BOX),
        SCREENSHOT("SCREENSHOT", SecondScreenArt.Kind.SCREENSHOT),
        TITLE("TITLE SCREEN", SecondScreenArt.Kind.TITLE),
        LOGO("LOGO", SecondScreenArt.Kind.LOGO),
        INFO("GAME INFO", null),
        /** Tap to open the game's guide (GuideActivity); with this page up, a
         *  game sent to a one-screen emulator opens its guide beside it. */
        GUIDE("GUIDE", null);

        fun next(step: Int): Page = values()[Math.floorMod(ordinal + step, values().size)]
    }

    /** The picture: a presentation's window on a presentation screen
     *  ([context] a window context there), else a dialog over
     *  SecondScreenHost ([context] the host). */
    private class Panel(
        context: Context, val shownOn: Display, val presentation: Boolean,
        private val photo: (String) -> ByteArray?,
        private val console: (String) -> ByteArray?,
        private val openGuide: (Selection) -> Unit,
    ) : Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen) {
        init {
            window?.let { w ->
                if (presentation) w.setType(TYPE_PRESENTATION)
                w.setGravity(android.view.Gravity.FILL)
                w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
            }
            setCanceledOnTouchOutside(false)
            setCancelable(false)
        }
        /** The shelves page's system: its picture beside its facts. */
        private lateinit var systemRow: LinearLayout
        private lateinit var systemPicture: ImageView
        private lateinit var systemLogo: ImageView
        private lateinit var systemFacts: TextView
        private var shelf: SystemSelection? = null
        private lateinit var picture: ImageView
        private lateinit var facts: TextView
        private lateinit var infoShot: ImageView
        private lateinit var factsScroll: android.widget.ScrollView
        private lateinit var title: TextView
        private lateinit var system: TextView
        private lateinit var dots: TextView
        private lateinit var hint: TextView
        private lateinit var column: LinearLayout
        /** Frosted glass under the bottom screen (Diego 2026-12-19: the black
         *  looked off): the game's picture, tiny and blurred, behind a tint
         *  of the theme's ground, under a glass panel like the windows'. */
        private lateinit var backdrop: ImageView
        private lateinit var frost: View
        private var backdropFrom: android.graphics.Bitmap? = null
        /** The glass card over the stage (Diego 2026-12-18). */
        private lateinit var cardView: LinearLayout
        private lateinit var cardSub: TextView
        private lateinit var cardTitle: TextView
        private lateinit var cardBody: TextView
        private var card: Card? = null
        private var cart: Selection? = null
        private var page = Page.BOX
        /** Bumped by every change, so a late answer for another cart or page is dropped. */
        @Volatile private var token = 0
        private val loader = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
            Thread(task, "dslot-second-screen").apply { isDaemon = true }
        }
        private val main = Handler(Looper.getMainLooper())

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            // Touches only: the window never takes the input focus, so the
            // controller keeps driving the shelf on the main screen after a
            // tap or a swipe here.
            window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            page = savedPage(context)
            val font: Typeface = DSlotUi.font(context)
            val pad = DSlotUi.dp(context, 20)
            picture = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
            }
            facts = TextView(context).apply {
                typeface = font; textSize = 15f; setTextColor(DSlotUi.ink)
                setLineSpacing(0f, 1.15f)
            }
            // GAME INFO: the game's screenshot over its play record and
            // facts (Diego 2026-12-16, after Cocoon's info screen).
            infoShot = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                maxHeight = (context.resources.displayMetrics.heightPixels * 0.42f).toInt()
                visibility = View.GONE
            }
            factsScroll = android.widget.ScrollView(context).apply {
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(infoShot, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = pad / 2 })
                    addView(facts)
                })
                visibility = View.GONE
            }
            systemPicture = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
            }
            systemLogo = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
            }
            // The console's photo over its logo and year.
            val systemArt = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(systemPicture, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 2.4f))
                addView(systemLogo, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                    .apply { topMargin = pad / 2 })
            }
            systemFacts = TextView(context).apply {
                typeface = font; textSize = 15f; setTextColor(DSlotUi.ink)
                setLineSpacing(0f, 1.15f)
            }
            // Side by side on a wide screen, one above the other on a tall one.
            val wide = context.resources.displayMetrics.let { it.widthPixels >= it.heightPixels }
            systemRow = LinearLayout(context).apply {
                orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                visibility = View.GONE
                val scroll = android.widget.ScrollView(context).apply { addView(systemFacts) }
                if (wide) {
                    addView(systemArt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                    addView(scroll, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.2f)
                        .apply { leftMargin = pad })
                } else {
                    addView(systemArt, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
                    addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.2f)
                        .apply { topMargin = pad / 2 })
                }
            }
            cardSub = TextView(context).apply {
                typeface = font; textSize = 12f; letterSpacing = .15f
            }
            cardTitle = TextView(context).apply {
                typeface = font; textSize = 22f; maxLines = 2
            }
            cardBody = TextView(context).apply {
                typeface = font; textSize = 15f; setLineSpacing(0f, 1.2f)
            }
            cardView = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad * 3 / 4, pad, pad)
                visibility = View.GONE
                addView(cardSub)
                addView(cardTitle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = pad / 6 })
                addView(cardBody, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = pad / 2 })
            }
            val stage = android.widget.FrameLayout(context).apply {
                addView(picture, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
                addView(factsScroll, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
                addView(systemRow, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
                addView(cardView, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            }
            title = TextView(context).apply {
                typeface = font; textSize = 20f; setTextColor(DSlotUi.ink)
                gravity = Gravity.CENTER; maxLines = 2
            }
            system = TextView(context).apply {
                typeface = font; textSize = 14f; setTextColor(DSlotUi.accent)
                gravity = Gravity.CENTER
            }
            dots = TextView(context).apply {
                typeface = font; textSize = 13f; setTextColor(DSlotUi.muted)
                gravity = Gravity.CENTER
            }
            hint = TextView(context).apply {
                typeface = font; textSize = 15f; setTextColor(DSlotUi.muted)
                gravity = Gravity.CENTER
            }
            column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(pad, pad, pad, pad / 2)
                setBackgroundColor(DSlotUi.background)
                addView(stage, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(hint)
                addView(title, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = pad / 2 })
                addView(system)
                addView(dots, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = pad / 3 })
            }
            // A sideways swipe anywhere turns the page.
            val slop = DSlotUi.dp(context, 48)
            var downX = 0f
            var downY = 0f
            val swipe = View.OnTouchListener { _, event ->
                // The system page has no pages to turn; its text scrolls.
                if (shelf != null) return@OnTouchListener false
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y }
                    android.view.MotionEvent.ACTION_UP -> {
                        val dx = event.x - downX
                        val dy = event.y - downY
                        if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                            turn(if (dx < 0) 1 else -1)
                        } else if (page == Page.GUIDE && Math.abs(dx) < slop && Math.abs(dy) < slop) {
                            val selected = cart
                            if (selected == null) {
                                hint.text = "Choose a game on the shelf first."
                                hint.visibility = View.VISIBLE
                            } else {
                                hint.text = "Opening the guide…"
                                openGuide(selected)
                                main.postDelayed({ render() }, 3_000L)
                            }
                        }
                    }
                }
                // The info page's text still scrolls up and down.
                event.actionMasked == android.view.MotionEvent.ACTION_DOWN && page != Page.INFO
            }
            column.setOnTouchListener(swipe)
            factsScroll.setOnTouchListener(swipe)
            backdrop = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                val soft = DSlotUi.dp(context, 36).toFloat()
                setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                    soft, soft, android.graphics.Shader.TileMode.CLAMP))
            }
            frost = View(context)
            val edge = DSlotUi.dp(context, 10)
            val root = android.widget.FrameLayout(context).apply {
                addView(backdrop, android.widget.FrameLayout.LayoutParams(-1, -1))
                addView(frost, android.widget.FrameLayout.LayoutParams(-1, -1))
                addView(column, android.widget.FrameLayout.LayoutParams(-1, -1).apply {
                    setMargins(edge, edge, edge, edge)
                })
            }
            setContentView(root)
            setBackdrop(null)
            paint()
            render()
        }

        /** The theme's colours (Diego 2026-12-16: the bottom screen stayed
         *  dark on Light): its ground and text, as the menus take them
         *  (DSlotUi.updateMenuPalette). Again on every change, so a theme
         *  picked later reaches it. */
        private fun paint() {
            val ground = DSlotUi.menuBackground
            val ink = DSlotUi.menuInk
            val lightGround = ink != DSlotUi.ink
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(ground))
            // Glass: the art shows through the tint, the panel's rim and
            // sheen over it, as in the windows on the top screen.
            if (::frost.isInitialized) frost.setBackgroundColor(DSlotUi.withAlpha(ground, if (lightGround) .5f else .45f))
            column.background = DSlotUi.glassPanel(context, blurred = true)
            for (view in listOf(facts, systemFacts, title)) view.setTextColor(ink)
            for (view in listOf(dots, hint)) view.setTextColor(DSlotUi.menuMuted)
            if (::cardView.isInitialized) {
                cardView.background = DSlotUi.glassPanel(context, blurred = true)
                cardTitle.setTextColor(ink)
                cardBody.setTextColor(ink)
                cardSub.setTextColor(DSlotUi.menuMuted)
            }
            // The gold is too pale on a light ground: drawn deeper there.
            system.setTextColor(if (lightGround) android.graphics.Color.rgb(150, 112, 30) else DSlotUi.accent)
        }

        /** The glass's colours from [from], the picture on show (the shelf's
         *  last snapshot with none yet). Shrunk to a few pixels first, so the
         *  blur is cheap and only the colours stay; a new one fades in. */
        private fun setBackdrop(from: android.graphics.Bitmap?) {
            if (!::backdrop.isInitialized) return
            val source = from ?: (if (backdrop.drawable == null) lastShelf else null) ?: return
            if (source === backdropFrom) return
            backdropFrom = source
            val wide = 48
            val high = (wide * source.height / source.width.coerceAtLeast(1)).coerceIn(8, 96)
            val small = try {
                android.graphics.Bitmap.createScaledBitmap(source, wide, high, true)
            } catch (_: Throwable) { return }
            val next = android.graphics.drawable.BitmapDrawable(context.resources, small)
            val before = backdrop.drawable.let { (it as? android.graphics.drawable.TransitionDrawable)?.getDrawable(1) ?: it }
            if (before == null) { backdrop.setImageDrawable(next); return }
            val fade = android.graphics.drawable.TransitionDrawable(arrayOf(before, next))
            fade.isCrossFadeEnabled = true
            backdrop.setImageDrawable(fade)
            fade.startTransition(350)
        }

        override fun onStop() {
            loader.shutdownNow()
            super.onStop()
        }


        fun show(selection: Selection?) {
            setup = null
            shelf = null
            card = null
            cart = selection
            if (::picture.isInitialized) render()
        }

        /** A glass card over the game behind it, dimmed (Diego 2026-12-18). */
        fun showCard(shown: Card, behind: Selection?) {
            setup = null
            shelf = null
            card = shown
            val same = behind == cart
            cart = behind
            if (!::picture.isInitialized) return
            // The game's page loads once; the card changes over it.
            if (!same || picture.drawable == null) render() else applyCard()
        }

        private fun applyCard() {
            val shownCard = card
            if (shownCard == null) {
                cardView.visibility = View.GONE
                for (view in listOf(picture, factsScroll, systemRow)) view.alpha = 1f
                return
            }
            cardSub.text = shownCard.subtitle.uppercase(java.util.Locale.ROOT)
            cardTitle.text = shownCard.title
            cardBody.text = shownCard.body
            cardBody.visibility = if (shownCard.body.isBlank()) View.GONE else View.VISIBLE
            cardView.visibility = View.VISIBLE
            hint.visibility = View.GONE
            for (view in listOf(picture, factsScroll, systemRow)) view.alpha = .3f
        }

        /** The setup wizard's line under D-Slot's name (SetupWizard). */
        private var setup: String? = null
        fun showSetup(line: String) {
            card = null
            setup = line
            if (::picture.isInitialized) render()
        }

        fun showSystem(selection: SystemSelection) {
            card = null
            setup = null
            shelf = selection
            cart = null
            if (::picture.isInitialized) render()
        }

        /** The shelves page's highlighted shelf: a photo of its console
         *  beside its numbers and what the system is. */
        private fun renderSystem(current: SystemSelection, mine: Int) {
            picture.visibility = View.GONE
            factsScroll.visibility = View.GONE
            hint.visibility = View.GONE
            systemRow.visibility = View.VISIBLE
            val facts = SystemFacts.of(current.dir)
            title.text = current.name
            system.text = SystemFacts.headline(facts).uppercase(java.util.Locale.ROOT)
            dots.text = when (current.kind) {
                "recents" -> "RECENTLY PLAYED"
                "favorites" -> "FAVORITES"
                else -> "SYSTEM"
            }
            systemPicture.setImageDrawable(null)
            systemLogo.setImageDrawable(null)
            systemLogo.visibility = View.GONE
            systemPicture.visibility = if (current.dir.isEmpty()) View.GONE else View.VISIBLE
            systemFacts.text = if (current.games == 1) "1 game" else "${current.games} games"
            if (current.dir.isEmpty()) return
            val app = context.applicationContext
            try {
                loader.execute {
                    // Let the highlight settle on a shelf first.
                    try { Thread.sleep(150L) } catch (_: InterruptedException) { return@execute }
                    if (mine != token) return@execute
                    // The console's photo over the logo and year cut from
                    // its controller picture; with no photo, that picture
                    // whole (it carries the logo itself).
                    fun decode(bytes: ByteArray?) = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                    val shot = try { decode(photo(current.dir)) } catch (_: Throwable) { null }
                    val tile = try { decode(console(current.dir)) } catch (_: Throwable) { null }
                    val bitmap = shot ?: tile
                    val logo = if (shot != null) tile?.let { lettering(it) } else null
                    val played = systemPlayed(app, current.dir)
                    val format = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                    val text = SystemFacts.text(facts, current.games, played) { at ->
                        format.format(java.util.Date(at))
                    }
                    main.post {
                        if (mine != token) return@post
                        systemPicture.setImageBitmap(bitmap)
                        setBackdrop(bitmap)
                        systemLogo.setImageBitmap(logo)
                        systemLogo.visibility = if (logo != null) View.VISIBLE else View.GONE
                        systemFacts.text = text
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) { }
        }

        private fun turn(step: Int) {
            page = page.next(step)
            savePage(context, page)
            render()
        }

        private fun render() {
            paint()
            renderPage()
            applyCard()
        }

        private fun renderPage() {
            val mine = ++token
            setup?.let { line ->
                systemRow.visibility = View.GONE
                factsScroll.visibility = View.GONE
                picture.setImageDrawable(null)
                dots.text = ""
                hint.visibility = View.GONE
                title.text = "D-SLOT"
                system.text = line
                return
            }
            shelf?.let { renderSystem(it, mine); return }
            systemRow.visibility = View.GONE
            val current = cart
            dots.text = Page.values().joinToString("  ") { if (it == page) "●" else "○" } + "\n" + page.title
            if (current == null) {
                picture.setImageDrawable(null)
                factsScroll.visibility = View.GONE
                title.text = ""
                system.text = ""
                hint.text = "D-Slot"
                hint.visibility = View.VISIBLE
                return
            }
            hint.visibility = View.GONE
            title.text = plainName(current.title)
            system.text = current.system.uppercase(java.util.Locale.ROOT)
            picture.setImageDrawable(null)
            if (page == Page.GUIDE) {
                factsScroll.visibility = View.GONE
                picture.visibility = View.GONE
                val name = SecondScreenArt.gameName(current.uri)
                hint.text = if (GuideActivity.hasGuide(context, name))
                    "Tap to open this game's guide.\nIt also opens here beside the game when you play."
                else "Tap to find this game's guide.\nSwipe left or right for the other pages."
                hint.visibility = View.VISIBLE
                return
            }
            val info = page == Page.INFO
            factsScroll.visibility = if (info) View.VISIBLE else View.GONE
            picture.visibility = if (info) View.GONE else View.VISIBLE
            if (info) { facts.text = "…"; infoShot.setImageDrawable(null); infoShot.visibility = View.GONE }
            val app = context.applicationContext
            val shown = page
            try {
                loader.execute {
                    // Let the carousel settle before asking the network.
                    try { Thread.sleep(350L) } catch (_: InterruptedException) { return@execute }
                    if (mine != token) return@execute
                    val result: Any? = try {
                        when {
                            shown == Page.INFO ->
                                SecondScreenArt.info(app, current.platform, current.uri)
                            else -> shown.art?.let { SecondScreenArt.picture(app, it, current.platform, current.uri) }
                        }
                    } catch (_: Exception) { null }
                    // D-Slot's own record of the game's play (PlayStats).
                    val played = if (shown == Page.INFO) playedText(app, current.uri) else null
                    val shot = if (shown != Page.INFO) null else try {
                        SecondScreenArt.picture(app, SecondScreenArt.Kind.SCREENSHOT, current.platform, current.uri)
                            ?.let { BitmapFactory.decodeFile(it.absolutePath) }
                    } catch (_: Exception) { null }
                    val bitmap = (result as? File)?.let { BitmapFactory.decodeFile(it.absolutePath) }
                    main.post {
                        if (mine != token) return@post
                        if (shown == Page.INFO) {
                            facts.text = infoText(result as? SecondScreenArt.Info, played)
                            infoShot.setImageBitmap(shot)
                            setBackdrop(shot)
                            infoShot.visibility = if (shot != null) View.VISIBLE else View.GONE
                        } else {
                            picture.setImageBitmap(bitmap)
                            setBackdrop(bitmap)
                            if (bitmap == null) {
                                hint.text = "No ${shown.title.lowercase(java.util.Locale.ROOT)} found"
                                hint.visibility = View.VISIBLE
                            }
                        }
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) { }
        }

        private fun infoText(info: SecondScreenArt.Info?, played: String?): CharSequence {
            factsScroll.scrollTo(0, 0)
            val text = android.text.SpannableStringBuilder()
            fun section(label: String, body: String?) {
                if (body.isNullOrBlank()) return
                if (text.isNotEmpty()) text.append("\n\n")
                val start = text.length
                text.append(label)
                val flags = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                text.setSpan(android.text.style.ForegroundColorSpan(DSlotUi.accent), start, text.length, flags)
                text.setSpan(android.text.style.RelativeSizeSpan(.86f), start, text.length, flags)
                text.append('\n').append(body)
            }
            val details = info?.takeUnless { it.isEmpty() }
            if (details != null) {
                section("GAME DETAILS", detailLines(details, title.text.toString()))
            }
            section("YOUR PLAY HISTORY", played)
            if (details == null) section("GAME INFO", gameInfoText(context, null, null))
            else section("ABOUT", details.synopsis)
            return if (text.isEmpty()) info?.name.orEmpty() else text
        }
    }

    companion object {
        internal fun detailLines(info: SecondScreenArt.Info, title: String): String = buildList {
            if (info.name.isNotBlank() && !info.name.equals(title, ignoreCase = true)) add(info.name)
            val meta = listOf(info.year, info.genre).filter { it.isNotBlank() }
            if (meta.isNotEmpty()) add(meta.joinToString(" · "))
            if (info.players.isNotBlank()) add("Players: ${info.players}")
            if (info.developer.isNotBlank()) add("Developer: ${info.developer}")
            if (info.publisher.isNotBlank() && info.publisher != info.developer) add("Publisher: ${info.publisher}")
        }.joinToString("\n")

        /** A game's play record, then what ScreenScraper says of it. */
        internal fun gameInfoText(context: Context, info: SecondScreenArt.Info?, played: String?): String {
            val head = played?.let { it + "\n\n" }.orEmpty()
            if (info == null || info.isEmpty()) {
                return head + "No game details found. Check Settings > Artwork or try SELECT > Find Art."
            }
            return head + buildString {
                if (info.name.isNotBlank()) appendLine(info.name)
                listOf(info.year, info.genre).filter { it.isNotBlank() }.joinToString(" · ")
                    .takeIf { it.isNotBlank() }?.let { appendLine(it) }
                if (info.developer.isNotBlank()) appendLine("Developer: ${info.developer}")
                if (info.publisher.isNotBlank() && info.publisher != info.developer) appendLine("Publisher: ${info.publisher}")
                if (info.players.isNotBlank()) appendLine("Players: ${info.players}")
                if (info.synopsis.isNotBlank()) { appendLine(); append(info.synopsis) }
            }
        }

        /** Last played, play time and launches of a game played from
         *  D-Slot, or null (off the UI thread: it may read the file). */
        internal fun playedText(context: Context, uri: String): String? = try {
            val format = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,
                java.text.DateFormat.SHORT)
            PlayStats.lines(PlayStats.get(context.filesDir, GameKeys.name(uri))) { at ->
                format.format(java.util.Date(at))
            }
        } catch (_: Exception) { null }

        /** The logo and year under a controller picture (assets/consoles):
         *  what lies below the widest clear band of its lower two thirds,
         *  without its margins. Null when there is no such band. */
        internal fun lettering(tile: android.graphics.Bitmap): android.graphics.Bitmap? = try {
            val w = tile.width
            val h = tile.height
            val row = IntArray(w)
            val left = IntArray(h) { w }
            val right = IntArray(h) { -1 }
            for (y in 0 until h) {
                tile.getPixels(row, 0, w, 0, y, w, 1)
                for (x in 0 until w) if ((row[x] ushr 24) > 16) {
                    if (x < left[y]) left[y] = x
                    right[y] = x
                }
            }
            var best = 0
            var top = h
            var run = 0
            for (y in h / 3 until h) {
                if (right[y] < 0) { run++; if (run > best) { best = run; top = y + 1 } } else run = 0
            }
            var bottom = h - 1
            while (bottom > top && right[bottom] < 0) bottom--
            val x0 = (top..bottom).minOfOrNull { left[it] } ?: w
            val x1 = (top..bottom).maxOfOrNull { right[it] } ?: -1
            if (best < 2 || top >= bottom || x1 <= x0) null
            else android.graphics.Bitmap.createBitmap(tile, x0, top, x1 - x0 + 1, bottom - top + 1)
        } catch (_: Exception) { null }

        /** A shelf's play record: its games in the library file, each
         *  one's PlayStats (off the UI thread: it reads files). Kept until
         *  the library or the play record changes. */
        @Volatile private var playedCache: Triple<String, Long, SystemFacts.Played>? = null

        internal fun systemPlayed(context: Context, dir: String): SystemFacts.Played? = try {
            val file = File(context.filesDir, "rom-library-cache-v1.json")
            val stamp = file.lastModified() xor File(context.filesDir, "play-stats.json").lastModified()
            val kept = playedCache
            if (kept != null && kept.first == dir && kept.second == stamp) kept.third
            else if (!file.isFile || file.length() !in 1..(32L * 1024 * 1024)) null
            else {
                val rows = org.json.JSONObject(file.readText(Charsets.UTF_8)).optJSONArray("games")
                var sum = SystemFacts.Played()
                if (rows != null) for (i in 0 until rows.length().coerceAtMost(RomLibrary.MAX_ROMS)) {
                    val row = rows.optJSONObject(i) ?: continue
                    val uri = row.optString("uri")
                    if (row.optString("platform") != dir || uri.isBlank()) continue
                    val name = row.optString("title").ifBlank { SecondScreenArt.gameName(uri) }
                    sum = SystemFacts.add(sum, name, PlayStats.get(context.filesDir, GameKeys.name(uri)))
                }
                playedCache = Triple(dir, stamp, sum)
                sum
            }
        } catch (_: Exception) { null }

        private const val TAG = "SecondScreen"
        private const val POLL_MS = 200L
        private const val LOST_WAIT_MS = 2_000L
        private const val GUIDE_START_MS = 3_000L
        private const val LOST_GIVE_UP_MS = 60_000L
        private const val PREFS = "dslot_second_screen"
        private const val KEY_ON = "on"
        private const val KEY_PAGE = "page"

        private fun savedPage(context: Context): Page =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PAGE, null)
                ?.let { name -> Page.values().firstOrNull { it.name == name } } ?: Page.BOX

        private fun savePage(context: Context, page: Page) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_PAGE, page.name).apply()
        }

        /** The Guide page is up: a game going to a one-screen emulator
         *  opens its guide on this screen beside it. */
        fun guideWanted(context: Context): Boolean = enabled(context) && savedPage(context) == Page.GUIDE

        /** While the setup wizard is open, its line for this screen. */
        @Volatile var setupLine: String? = null

        /** What a window over the menu has selected, shown as a glass card
         *  on the bottom screen (Get Apps, Emulators); null when none is up. */
        @Volatile var windowCard: Card? = null

        /** The game last selected on the shelf, behind a card. */
        @Volatile private var lastCart: Selection? = null

        fun enabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, true)

        fun setEnabled(context: Context, on: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
        }

        /** WindowManager.LayoutParams.TYPE_PRESENTATION (hidden from apps;
         *  android.app.Presentation's own window type). */
        private const val TYPE_PRESENTATION = 2037

        /** The screens as Android tells them, in the log once a change
         *  (a second screen that stays dark can be told from it). */
        private var loggedDisplays = ""
        private fun Activity.logDisplays(chosen: Display?) {
            val all = (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).displays
            val line = "on ${ownDisplayId(this)}, picture to ${chosen?.displayId}; " + all.joinToString("; ") {
                "${it.displayId} '${it.name}' flags=${Integer.toHexString(it.flags)} rot=${it.rotation} state=${it.state}" }
            if (line != loggedDisplays) {
                loggedDisplays = line
                DSlotLog.i(TAG, "Screens: $line")
            }
        }

        /** AYANEO's two-screen handhelds turn their upper screen for
         *  activities, not for presentations: a presentation there was
         *  upside down (Pocket DS, Diego 2026-12-10). The picture goes over
         *  D-Slot's own activity there instead. */
        fun hostOnly(): Boolean =
            android.os.Build.MANUFACTURER.contains("ayaneo", ignoreCase = true) ||
                android.os.Build.BRAND.contains("ayaneo", ignoreCase = true)

        /** A game's name alone, as the list view shows it (Diego 2026-12-10:
         *  "Super Mario Odyssey [0100000000010000][v0] (5.23 GB)" reads
         *  "Super Mario Odyssey"): no [ids], (regions) or (sizes), a sorted
         *  article back in front ("Legend of Zelda, The" reads "The Legend
         *  of Zelda"). */
        fun plainName(title: String): String {
            val out = StringBuilder()
            var depth = 0
            for (c in title) when {
                c == '(' || c == '[' -> depth++
                (c == ')' || c == ']') && depth > 0 -> depth--
                depth == 0 -> out.append(c)
            }
            val plain = out.toString().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
                .trimEnd(' ', '-', ',')
            if (plain.isEmpty()) return title.trim()
            val at = plain.indexOf(" - ")
            val head = if (at >= 0) plain.substring(0, at) else plain
            val tail = if (at >= 0) plain.substring(at) else ""
            for (article in listOf("The", "A", "An")) {
                if (head.endsWith(", $article")) return "$article ${head.dropLast(article.length + 2)}$tail"
            }
            return plain
        }

        /** Android lets a presentation on it. */
        fun presentable(display: Display): Boolean =
            (display.flags and Display.FLAG_PRESENTATION) != 0 && (display.flags and Display.FLAG_PRIVATE) == 0

        fun available(context: Context): Boolean =
            context is Activity &&
                otherDisplay(context, context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager) != null ||
            (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
                .getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .any { it.displayId != Display.DEFAULT_DISPLAY }

        /** The display an activity is on (Android's first before Android 11). */
        fun ownDisplayId(activity: Activity): Int = try {
            if (android.os.Build.VERSION.SDK_INT >= 30) activity.display?.displayId ?: Display.DEFAULT_DISPLAY
            else @Suppress("DEPRECATION") activity.windowManager.defaultDisplay.displayId
        } catch (_: Exception) { Display.DEFAULT_DISPLAY }

        /** A built-in or presentation screen other than the activity's, on:
         *  presentation screens first, then any other (Android's first
         *  included, when the activity was moved off it). */
        fun otherDisplay(activity: Activity, displays: DisplayManager): Display? {
            val own = ownDisplayId(activity)
            val usable = { d: Display -> d.displayId != own && d.state != Display.STATE_OFF &&
                (d.flags and Display.FLAG_PRIVATE) == 0 }
            return displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull(usable)
                ?: displays.displays.firstOrNull(usable)
        }
    }
}
