package com.dmussi.dslot

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.DateFormat
import java.util.Date

/**
 * Quick Settings, after Cocoon's status panel (Diego 2026-12-16, from its
 * launch video): a card at the screen's top right, over the shelf. Its top
 * line is the status (the button that opens it, notifications, Wi-Fi,
 * battery, the time); under it a row of toggles drawn as little cartridges
 * (Wi-Fi, Bluetooth, Do Not Disturb, Swap Screens, Settings), the
 * brightness and volume bars, and Android's notifications as cards.
 *
 * L3 on the shelf, a tap on the shelf's status corner, a pull down from
 * the top edge, or Main menu > Quick Settings opens it. The D-pad moves, A
 * picks, left/right slides a bar, X clears a notification, B (or L3)
 * closes. Colours are the theme's (DSlotUi.menu*).
 *
 * Android lets an app turn Wi-Fi on or off only through its own panel, so
 * that tile opens it. Bluetooth, Do Not Disturb, system brightness and
 * notifications each ask once for leave.
 */
internal object QuickPanel {
    @Volatile private var open: Dialog? = null

    fun isOpen(): Boolean = open?.isShowing == true

    fun open(activity: Activity, onClose: () -> Unit) {
        if (isOpen()) { onClose(); return }
        Panel(activity, onClose).also { open = it }.show()
    }

    /** Where the focus goes: the tiles, then a row per bar, then the
     *  notification cards. */
    internal object Nav {
        const val TILES = 5
        const val BARS = 2
        fun down(at: Int, rows: Int = 0): Int =
            if (at < TILES) TILES else (at + 1).coerceAtMost(TILES + BARS + rows - 1)
        fun up(at: Int, lastTile: Int): Int = when {
            at < TILES -> at
            at == TILES -> lastTile
            else -> at - 1
        }
        fun side(at: Int, delta: Int): Int = if (at < TILES) (at + delta).coerceIn(0, TILES - 1) else at
    }

    /** "now", "12m", "5h", "3d". */
    internal fun ago(then: Long, now: Long): String {
        val m = (now - then).coerceAtLeast(0L) / 60_000L
        return when {
            m < 1 -> "now"
            m < 60 -> "${m}m"
            m < 60 * 24 -> "${m / 60}h"
            else -> "${m / (60 * 24)}d"
        }
    }

    private class Panel(val activity: Activity, val onClose: () -> Unit) :
        Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar) {
        private val font = DSlotUi.font(activity)
        private val bold = Typeface.create(font, Typeface.BOLD)
        private val audio = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        private val notes = activity.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        private val wifi = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        private val bluetooth: BluetoothAdapter? =
            (activity.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        private val lightGround = DSlotUi.menuInk != DSlotUi.ink
        private var focus = 0
        private var lastTile = 0
        private var closing = false
        private lateinit var card: CappedColumn
        private lateinit var clock: TextView
        private lateinit var batteryText: TextView
        private lateinit var batteryGlyph: GlyphView
        private lateinit var wifiGlyph: GlyphView
        private lateinit var bellCount: TextView
        private lateinit var bellGlyph: GlyphView
        private lateinit var hint: TextView
        private lateinit var notesList: LinearLayout
        private lateinit var notesScroll: ScrollView
        private val tiles = ArrayList<Tile>()
        private val bars = ArrayList<Bar>()
        /** The cards under the bars: a notification each, or the one that
         *  asks for access. */
        private val rows = ArrayList<Pair<View, DSlotNotifications.Note?>>()
        private fun dp(v: Int) = DSlotUi.dp(activity, v)
        private fun dpf(v: Float) = v * activity.resources.displayMetrics.density

        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                card.post { refresh() }
            }
        }

        /** The card: as tall as it needs, never taller than the screen;
         *  the notifications give way and scroll. */
        private inner class CappedColumn : LinearLayout(activity) {
            var cap = Int.MAX_VALUE
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                notesMax = Int.MAX_VALUE / 4
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                if (measuredHeight > cap) {
                    notesMax = (notesScroll.measuredHeight - (measuredHeight - cap)).coerceAtLeast(dp(56))
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                }
            }
        }
        private var notesMax = Int.MAX_VALUE / 4

        override fun onCreate(savedInstanceState: android.os.Bundle?) {
            super.onCreate(savedInstanceState)
            window?.let { w ->
                w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                w.setDimAmount(0.4f)
            }
            val metrics = activity.resources.displayMetrics
            val ink = DSlotUi.menuInk
            val muted = DSlotUi.menuMuted

            // The status line, as the shelf's corner shows it.
            val badge = text(10f, muted, bold).apply {
                text = "L3"
                setPadding(dp(6), dp(1), dp(6), dp(1))
                background = GradientDrawable().apply { setColor(DSlotUi.menuSurface); setCornerRadius(dp(6).toFloat()) }
            }
            bellGlyph = GlyphView(activity, Glyph.BELL, DSlotUi.accent)
            bellCount = text(14f, DSlotUi.accent, bold)
            wifiGlyph = GlyphView(activity, Glyph.WIFI, ink)
            batteryGlyph = GlyphView(activity, Glyph.BATTERY, ink)
            batteryText = text(13f, muted)
            clock = text(16f, ink, bold)
            val status = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                fun gap(v: View, size: Int? = null, left: Int = 8) = addView(v, LinearLayout.LayoutParams(
                    size?.let { dp(it) } ?: ViewGroup.LayoutParams.WRAP_CONTENT,
                    size?.let { dp(it) } ?: ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(left) })
                gap(badge, left = 0)
                gap(bellGlyph, 20, 12); gap(bellCount, left = 2)
                gap(wifiGlyph, 20, 10)
                gap(batteryGlyph, 24, 10); gap(batteryText, left = 3)
                gap(clock, left = 10)
            }

            // The cartridges.
            tiles += Tile(Glyph.WIFI, "Wi-Fi") { toggleWifi() }
            tiles += Tile(Glyph.BLUETOOTH, "Bluetooth") { toggleBluetooth() }
            tiles += Tile(Glyph.QUIET, "Do Not Disturb") { toggleQuiet() }
            tiles += Tile(Glyph.SWAP, "Swap Screens") { swap() }
            tiles += Tile(Glyph.GEAR, "Android Settings") { go(Intent(Settings.ACTION_SETTINGS)) }
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                clipChildren = false
                tiles.forEachIndexed { i, tile ->
                    addView(tile.view, LinearLayout.LayoutParams(0, dp(70), 1f))
                    tile.view.setOnClickListener { focus = i; lastTile = i; tile.press(); paint() }
                }
            }
            hint = text(12f, muted).apply { gravity = Gravity.CENTER; maxLines = 2 }

            bars += Bar(Glyph.SUN_LOW, Glyph.SUN_HIGH, "Brightness", { brightness() }, { setBrightness(it) })
            bars += Bar(Glyph.SOUND_LOW, Glyph.SOUND_HIGH, "Volume", { volume() }, { setVolume(it) })

            notesList = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            notesScroll = object : ScrollView(activity) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(notesMax, View.MeasureSpec.AT_MOST))
                }
            }.apply { addView(notesList); isVerticalScrollBarEnabled = false; isFillViewport = false }

            card = CappedColumn().apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                clipToPadding = false
                cap = metrics.heightPixels - dp(24)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                background = GradientDrawable().apply {
                    setColor(DSlotUi.menuBackground)
                    setCornerRadius(dp(22).toFloat())
                }
                elevation = dp(16).toFloat()
                addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28)))
                addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
                addView(hint, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
                bars.forEach { bar ->
                    addView(bar.view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36))
                        .apply { topMargin = dp(4) })
                }
                addView(notesScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
                isClickable = true
            }
            // A finger pulling the card up closes it.
            var downY = 0f
            card.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> downY = e.rawY
                    MotionEvent.ACTION_MOVE -> card.translationY = (e.rawY - downY).coerceAtMost(0f)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        if (e.rawY - downY < -dp(48)) close() else card.animate().translationY(0f).setDuration(140).start()
                }
                true
            }
            // At the top right, as wide as it reads well: about half a
            // landscape screen, never under 300dp nor over the screen.
            val width = (metrics.widthPixels * 0.48f).toInt().coerceIn(dp(300), metrics.widthPixels - dp(24))
            val shade = FrameLayout(activity).apply {
                clipChildren = false
                addView(card, FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.END).apply { setMargins(dp(12), dp(12), dp(12), dp(12)) })
                setOnClickListener { close() }
            }
            setContentView(shade)
            DSlotNotifications.listener = { card.post { refresh() } }
            setOnDismissListener {
                DSlotNotifications.listener = null
                runCatching { activity.unregisterReceiver(receiver) }
                if (open === this) open = null
                onClose()
            }
            val filter = IntentFilter().apply {
                addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
                addAction("android.media.VOLUME_CHANGED_ACTION")
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_TIME_TICK)
            }
            runCatching { activity.registerReceiver(receiver, filter) }
            refresh()
            // Grows out of the top-right corner, where the status sits.
            card.alpha = 0f
            card.post {
                card.pivotX = card.width.toFloat()
                card.pivotY = 0f
                card.scaleX = 0.9f; card.scaleY = 0.9f
                card.translationY = -dpf(10f)
                card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setDuration(200).setInterpolator(DecelerateInterpolator(2f)).start()
            }
        }

        /** Back from Android's own panel or a permission page: state again. */
        override fun onWindowFocusChanged(hasFocus: Boolean) {
            super.onWindowFocusChanged(hasFocus)
            if (hasFocus && ::card.isInitialized) refresh()
        }

        fun close() {
            if (closing) return
            closing = true
            card.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).translationY(-dpf(10f)).setDuration(150)
                .withEndAction { runCatching { dismiss() } }.start()
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return true
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> focus = Nav.down(focus, rows.size)
                KeyEvent.KEYCODE_DPAD_UP -> focus = Nav.up(focus, lastTile)
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val delta = if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                    if (focus < Nav.TILES) focus = Nav.side(focus, delta)
                    else if (focus < Nav.TILES + Nav.BARS) bars[focus - Nav.TILES].nudge(delta)
                }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> when {
                    focus < Nav.TILES -> tiles[focus].press()
                    focus < Nav.TILES + Nav.BARS -> bars[focus - Nav.TILES].press()
                    else -> rows.getOrNull(focus - Nav.TILES - Nav.BARS)?.let { openRow(it.second) }
                }
                KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y ->
                    rows.getOrNull(focus - Nav.TILES - Nav.BARS)?.second?.let { clearRow(it) }
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_THUMBL,
                KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_ESCAPE -> close()
                KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> return super.dispatchKeyEvent(event)
                else -> return true
            }
            if (focus < Nav.TILES) lastTile = focus
            paint()
            return true
        }

        private fun refresh() {
            clock.text = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
            activity.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let {
                val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val charging = it.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                if (l >= 0 && s > 0) {
                    batteryGlyph.level = l / s.toFloat()
                    batteryText.text = "${l * 100 / s}%" + if (charging) "+" else ""
                }
            }
            val wifiOn = wifi.isWifiEnabled
            wifiGlyph.set(if (wifiOn) Glyph.WIFI else Glyph.WIFI_OFF, if (wifiOn) DSlotUi.menuInk else DSlotUi.menuMuted)
            tiles[0].set(wifiOn, if (wifiOn) "On" else "Off")
            tiles[0].view.glyphNow = if (wifiOn) Glyph.WIFI else Glyph.WIFI_OFF
            val bt = runCatching { bluetooth?.isEnabled == true }.getOrDefault(false)
            tiles[1].set(bt, if (bluetooth == null) "None here" else if (bt) "On" else "Off")
            tiles[2].set(quiet(), if (quiet()) "On" else "Off")
            val twoScreens = (activity as? MainActivity)?.canSwapScreens() == true
            tiles[3].set(false, if (twoScreens) "Move the shelf to the other screen" else "One screen here")
            tiles[4].set(false, "Open")
            bars.forEach { it.view.invalidate() }
            fillNotes()
            paint()
        }

        /** Android's notifications as cards, or the one that asks for access. */
        private fun fillNotes() {
            notesList.removeAllViews()
            rows.clear()
            val allowed = DSlotNotifications.allowed(activity)
            val list = if (allowed) DSlotNotifications.notes(activity) else emptyList()
            bellCount.text = if (allowed) list.size.toString() else ""
            bellGlyph.visibility = if (allowed) View.VISIBLE else View.GONE
            val now = System.currentTimeMillis()
            fun card(pkg: String?, top: String, under: String, time: String, note: DSlotNotifications.Note?) {
                val icon = ImageView(activity).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    if (pkg != null) runCatching { setImageDrawable(activity.packageManager.getApplicationIcon(pkg)) }
                    else setImageDrawable(null)
                }
                val first = text(14f, DSlotUi.menuInk, bold).apply {
                    text = top; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                }
                val second = text(12f, DSlotUi.menuMuted).apply {
                    text = under; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    visibility = if (under.isEmpty()) View.GONE else View.VISIBLE
                }
                val words = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(first); addView(second)
                }
                val when_ = text(12f, DSlotUi.menuMuted).apply { text = time }
                val view = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(12), dp(8))
                    if (pkg != null) addView(icon, LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(10) })
                    addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(when_, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8) })
                    setOnClickListener { openRow(note) }
                    setOnLongClickListener { note?.let { clearRow(it) }; true }
                }
                notesList.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
                rows += view to note
            }
            when {
                !allowed -> card(null, "See your notifications here", "A to allow notification access", "", null)
                list.isEmpty() -> card(null, "No notifications", "", "", null)
                else -> list.take(30).forEach { n ->
                    card(n.pkg, if (n.title.isBlank()) n.app else n.title,
                        if (n.title.isBlank()) n.text else n.text.ifBlank { n.app }, ago(n.time, now), n)
                }
            }
            focus = focus.coerceAtMost(Nav.TILES + Nav.BARS + rows.size - 1)
        }

        private fun openRow(note: DSlotNotifications.Note?) {
            if (note == null) {
                if (!DSlotNotifications.allowed(activity))
                    go(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                return
            }
            val sent = runCatching { note.open?.send(); note.open != null }.getOrDefault(false)
            if (sent) close() else say("That notification has nothing to open.")
        }

        private fun clearRow(note: DSlotNotifications.Note) {
            if (!note.clearable) { say("That one can't be cleared."); return }
            DSlotNotifications.clear(note.key)
            card.postDelayed({ refresh() }, 150)
        }

        private fun swap() {
            val main = activity as? MainActivity
            if (main == null || !main.canSwapScreens()) { say("There's only one screen here."); return }
            dismiss()
            main.swapScreens()
        }

        /** The chosen item drawn so; its name and state under the tiles. */
        private fun paint() {
            tiles.forEachIndexed { i, t -> t.view.chosen = i == focus }
            bars.forEachIndexed { i, b -> b.chosen = focus == Nav.TILES + i; b.view.invalidate() }
            rows.forEachIndexed { i, (view, _) ->
                val chosen = focus == Nav.TILES + Nav.BARS + i
                view.background = GradientDrawable().apply {
                    setColor(if (chosen) DSlotUi.selected else DSlotUi.menuSurface)
                    setCornerRadius(dp(14).toFloat())
                    if (chosen) setStroke(dp(2), DSlotUi.accent)
                }
                if (chosen) notesScroll.post {
                    notesScroll.smoothScrollTo(0, (view.top - dp(6)).coerceAtLeast(0))
                }
            }
            if (android.os.SystemClock.uptimeMillis() < holdUntil) return
            if (focus < Nav.TILES) {
                val t = tiles[focus]
                hint.text = "${t.name}  ·  ${t.state}"
            } else hint.text = when {
                focus < Nav.TILES + Nav.BARS -> {
                    val bar = bars[focus - Nav.TILES]
                    val percent = Math.round(bar.read().coerceIn(0f, 1f) * 100)
                    if (bar.low == Glyph.SUN_LOW && !Settings.System.canWrite(activity))
                        "Brightness $percent%  ·  D-Slot only  ·  A for system access"
                    else "${bar.name}  ·  ◀ $percent% ▶"
                }
                else -> rows.getOrNull(focus - Nav.TILES - Nav.BARS)?.second?.let {
                    when {
                        it.open != null && it.clearable -> "A open   ·   X clear"
                        it.open != null -> "A open"
                        it.clearable -> "X clear"
                        else -> ""
                    }
                }.orEmpty()
            }
        }
        /** A message in the hint line stays a few seconds. */
        private var holdUntil = 0L
        private fun say(message: String) {
            holdUntil = android.os.SystemClock.uptimeMillis() + 3500L
            hint.text = message
        }

        private fun go(intent: Intent) {
            runCatching { activity.startActivity(intent) }
                .onFailure { DSlotLog.w("QuickPanel", "Cannot open ${intent.action}", it) }
        }

        private fun toggleWifi() = go(Intent(Settings.Panel.ACTION_WIFI))

        @Suppress("DEPRECATION", "MissingPermission")
        private fun toggleBluetooth() {
            val adapter = bluetooth ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                activity.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 7352)
                say("Allow D-Slot to turn Bluetooth on and off, then press A again.")
                return
            }
            val done = runCatching { if (adapter.isEnabled) adapter.disable() else adapter.enable() }.getOrDefault(false)
            if (!done) go(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }

        private fun quiet(): Boolean = notes.currentInterruptionFilter.let {
            it == NotificationManager.INTERRUPTION_FILTER_PRIORITY || it == NotificationManager.INTERRUPTION_FILTER_NONE ||
                it == NotificationManager.INTERRUPTION_FILTER_ALARMS
        }

        private fun toggleQuiet() {
            if (!notes.isNotificationPolicyAccessGranted) {
                say("Allow D-Slot to change Do Not Disturb, then come back.")
                go(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                return
            }
            notes.setInterruptionFilter(if (quiet()) NotificationManager.INTERRUPTION_FILTER_ALL
                else NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            refresh()
        }

        /** 0..1. Android's own, or D-Slot's window's while it may not. */
        private fun brightness(): Float {
            val own = activity.window.attributes.screenBrightness
            if (!Settings.System.canWrite(activity) && own >= 0f) return own
            return runCatching { Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }
                .getOrDefault(0.5f)
        }

        private fun setBrightness(to: Float) {
            val v = to.coerceIn(0.02f, 1f)
            if (Settings.System.canWrite(activity)) {
                runCatching {
                    Settings.System.putInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    Settings.System.putInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (v * 255).toInt())
                }.onFailure { DSlotLog.w("QuickPanel", "Cannot set the brightness", it) }
            } else {
                // Until Android allows it, D-Slot's own screen dims.
                activity.window.attributes = activity.window.attributes.apply { screenBrightness = v }
            }
        }

        private fun volume(): Float {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            return audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
        }

        private fun setVolume(to: Float) {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(to.coerceIn(0f, 1f) * max), 0) }
                .onFailure { DSlotLog.w("QuickPanel", "Cannot set the volume", it) }
        }

        private fun text(size: Float, colour: Int, face: Typeface = font) = TextView(activity).apply {
            typeface = face; textSize = size; setTextColor(colour); includeFontPadding = false
        }

        /** A cartridge toggle with its name and state for the hint line. */
        private inner class Tile(glyph: Glyph, val name: String, val action: () -> Unit) {
            val view = CartTile(activity, glyph)
            var state = ""
            fun set(on: Boolean, words: String) { view.on = on; state = words }
            fun press() { action(); card.postDelayed({ refresh() }, 250) }
        }

        /** A bar between its two glyphs, slid by the D-pad or a finger. */
        private inner class Bar(val low: Glyph, val high: Glyph, val name: String,
                                val read: () -> Float, val write: (Float) -> Unit) {
            var chosen = false
            private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
            val view: View = object : View(activity) {
                override fun onDraw(canvas: Canvas) {
                    val accent = barAccent
                    val v = read().coerceIn(0f, 1f)
                    val h = height.toFloat()
                    val w = width.toFloat()
                    val g = h * 0.62f
                    val ink = if (chosen) DSlotUi.menuInk else DSlotUi.menuMuted
                    Glyphs.draw(canvas, low, 0f, (h - g) / 2, g, ink)
                    Glyphs.draw(canvas, high, w - g, (h - g) / 2, g, ink)
                    val left = g + dpf(10f)
                    val right = w - g - dpf(10f)
                    val thick = dpf(if (chosen) 8f else 6f)
                    val mid = h / 2
                    pen.color = DSlotUi.menuSurface
                    canvas.drawRoundRect(RectF(left, mid - thick / 2, right, mid + thick / 2), thick, thick, pen)
                    pen.color = if (chosen) accent else shadeOf(accent)
                    val at = left + (right - left) * v
                    canvas.drawRoundRect(RectF(left, mid - thick / 2, maxOf(at, left + thick), mid + thick / 2), thick, thick, pen)
                    // The knob: a ring of the ground round the accent.
                    val r = dpf(if (chosen) 11f else 9f)
                    if (chosen) {
                        pen.color = Color.argb(70, Color.red(accent), Color.green(accent), Color.blue(accent))
                        canvas.drawCircle(at, mid, r * 1.7f, pen)
                    }
                    pen.color = DSlotUi.menuBackground
                    canvas.drawCircle(at, mid, r, pen)
                    pen.color = accent
                    canvas.drawCircle(at, mid, r * 0.62f, pen)
                }
            }.apply {
                setOnTouchListener { v, e ->
                    if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
                        v.parent.requestDisallowInterceptTouchEvent(true)
                        focus = Nav.TILES + bars.indexOf(this@Bar)
                        val h = v.height * 0.62f + dpf(10f)
                        write(((e.x - h) / (v.width - 2 * h)).coerceIn(0f, 1f))
                        this@Panel.paint()
                        invalidate()
                    }
                    true
                }
            }
            fun nudge(delta: Int) {
                write((read() + delta * 0.05f).coerceIn(0f, 1f))
                view.invalidate()
            }
            /** A on the brightness bar: Android's leave to change its own. */
            fun press() {
                if (low == Glyph.SUN_LOW && !Settings.System.canWrite(activity)) {
                    go(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${activity.packageName}")))
                }
            }
        }

        /** The bars' gold: deeper on a light ground, where the pale one fades. */
        private val barAccent: Int = if (lightGround) Color.rgb(176, 136, 52) else DSlotUi.accent

        /** The accent, quieter: a bar not chosen. */
        private fun shadeOf(c: Int): Int = Color.argb(150, Color.red(c), Color.green(c), Color.blue(c))
    }
}
