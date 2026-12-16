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
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import java.text.DateFormat
import java.util.Date

/**
 * Quick Settings as a panel that slides down over the shelf (Diego
 * 2026-12-16: "like Cocoon, not in a hidden menu, fluid and dynamic").
 * L3 on the shelf, a pull down from the top edge, or Main menu > Quick
 * Settings opens it. Tiles for Wi-Fi, Bluetooth and Do Not Disturb show
 * their state as it changes; brightness and volume are bars that move as
 * the D-pad or a finger moves them. A toggles, B (or L3, or a swipe up)
 * closes.
 *
 * Android lets an app turn Wi-Fi on or off only through its own panel, so
 * that tile opens it. Bluetooth asks once for leave to toggle; Do Not
 * Disturb and system brightness ask once for theirs (until then the
 * brightness bar dims D-Slot alone).
 */
internal object QuickPanel {
    @Volatile private var open: Dialog? = null

    fun isOpen(): Boolean = open?.isShowing == true

    fun open(activity: Activity, onClose: () -> Unit) {
        if (isOpen()) { onClose(); return }
        Panel(activity, onClose).also { open = it }.show()
    }

    /** Where the focus goes (pure, for the tests): tiles 0..TILES-1 on the
     *  top row, then one row per bar. */
    internal object Nav {
        const val TILES = 5
        const val BARS = 2
        /** `rows`: the notification rows under the bars. */
        fun down(at: Int, rows: Int = 0): Int =
            if (at < TILES) TILES else (at + 1).coerceAtMost(TILES + BARS + rows - 1)
        fun up(at: Int, lastTile: Int): Int = when {
            at < TILES -> at
            at == TILES -> lastTile
            else -> at - 1
        }
        fun side(at: Int, delta: Int): Int = if (at < TILES) (at + delta).coerceIn(0, TILES - 1) else at
    }

    private class Panel(val activity: Activity, val onClose: () -> Unit) :
        Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar) {
        private val font = DSlotUi.font(activity)
        private val audio = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        private val notes = activity.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        private val wifi = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        private val bluetooth: BluetoothAdapter? =
            (activity.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        private var focus = 0
        private var lastTile = 0
        private var closing = false
        private lateinit var card: LinearLayout
        private lateinit var clock: TextView
        private lateinit var battery: TextView
        private lateinit var hint: TextView
        private lateinit var notesTitle: TextView
        private lateinit var notesList: LinearLayout
        private lateinit var notesScroll: android.widget.ScrollView
        /** The rows under the bars: a notification each, or the one that
         *  asks for access. */
        private val rows = ArrayList<Pair<View, DSlotNotifications.Note?>>()
        private val tiles = ArrayList<Tile>()
        private val bars = ArrayList<Bar>()
        private fun dp(v: Int) = DSlotUi.dp(activity, v)

        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                card.post { refresh() }
            }
        }

        override fun onCreate(savedInstanceState: android.os.Bundle?) {
            super.onCreate(savedInstanceState)
            window?.let { w ->
                w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                w.setGravity(Gravity.TOP)
                w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                w.setDimAmount(0.45f)
                w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            }
            val ground = DSlotUi.menuBackground
            val ink = DSlotUi.menuInk
            clock = text(15f, ink)
            battery = text(15f, DSlotUi.menuMuted).apply { gravity = Gravity.END }
            val top = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(clock, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(battery, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            tiles += Tile("WI-FI") { toggleWifi() }
            tiles += Tile("BLUETOOTH") { toggleBluetooth() }
            tiles += Tile("DO NOT DISTURB") { toggleQuiet() }
            tiles += Tile("SWAP SCREENS") { swap() }
            tiles += Tile("SETTINGS") { go(Intent(Settings.ACTION_SETTINGS)) }
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                tiles.forEachIndexed { i, tile ->
                    addView(tile.view, LinearLayout.LayoutParams(0, dp(76), 1f).apply {
                        if (i > 0) leftMargin = dp(10)
                    })
                    tile.view.setOnClickListener { focus = i; lastTile = i; tile.press(); paint() }
                }
            }
            bars += Bar("BRIGHTNESS", { brightness() }, { setBrightness(it) })
            bars += Bar("VOLUME", { volume() }, { setVolume(it) })
            notesTitle = text(12f, DSlotUi.menuMuted).apply { text = "NOTIFICATIONS" }
            notesList = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            // At most a third of the screen; the rest scrolls.
            val most = (activity.resources.displayMetrics.heightPixels * 0.32f).toInt()
            notesScroll = object : android.widget.ScrollView(activity) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(most, View.MeasureSpec.AT_MOST))
                }
            }.apply { addView(notesList); isVerticalScrollBarEnabled = true }
            hint = text(13f, DSlotUi.menuMuted).apply {
                gravity = Gravity.CENTER
                text = "A  SELECT      ◀ ▶  ADJUST      B  CLOSE"
            }
            card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22), dp(14), dp(22), dp(12))
                background = GradientDrawable().apply {
                    setColor(ground)
                    val r = dp(22).toFloat()
                    setCornerRadii(floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r))
                }
                elevation = dp(12).toFloat()
                addView(top)
                addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
                bars.forEachIndexed { i, bar ->
                    addView(bar.view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54))
                        .apply { topMargin = dp(if (i == 0) 14 else 6) })
                }
                addView(notesTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
                addView(notesScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
                addView(hint, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
                isClickable = true
            }
            // A finger pulling the card up closes it; a tap below it too.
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
            val shade = android.widget.FrameLayout(activity).apply {
                addView(card, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))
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
            // Slides down from above the screen.
            card.visibility = View.INVISIBLE
            card.post {
                card.translationY = -card.height.toFloat()
                card.visibility = View.VISIBLE
                card.animate().translationY(0f).setDuration(230).setInterpolator(DecelerateInterpolator(2f)).start()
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
            card.animate().translationY(-card.height.toFloat()).setDuration(180)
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
                // X or Y clears the notification chosen.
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
            val level = activity.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let {
                val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val charging = it.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                if (l >= 0 && s > 0) "${l * 100 / s}%" + if (charging) "  CHARGING" else "" else ""
            }.orEmpty()
            battery.text = level
            tiles[0].set(wifi.isWifiEnabled, if (wifi.isWifiEnabled) "On" else "Off")
            val bt = runCatching { bluetooth?.isEnabled == true }.getOrDefault(false)
            tiles[1].set(bt, if (bluetooth == null) "None" else if (bt) "On" else "Off")
            tiles[2].set(quiet(), if (quiet()) "On" else "Off")
            val twoScreens = (activity as? MainActivity)?.canSwapScreens() == true
            tiles[3].set(false, if (twoScreens) "Move" else "One screen")
            tiles[4].set(false, "Open")
            bars.forEach { it.view.invalidate() }
            fillNotes()
            paint()
        }

        /** The notifications on show now, or the row that asks for access. */
        private fun fillNotes() {
            notesList.removeAllViews()
            rows.clear()
            fun row(top: String, under: String, note: DSlotNotifications.Note?) {
                val first = text(13f, DSlotUi.menuInk).apply {
                    text = top; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                }
                val second = text(12f, DSlotUi.menuMuted).apply {
                    text = under; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    visibility = if (under.isEmpty()) View.GONE else View.VISIBLE
                }
                val view = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    addView(first); addView(second)
                    setOnClickListener { openRow(note) }
                    setOnLongClickListener { note?.let { clearRow(it) }; true }
                }
                notesList.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
                rows += view to note
            }
            if (!DSlotNotifications.allowed(activity)) {
                row("Show your notifications here", "A to allow notification access", null)
            } else {
                val notes = DSlotNotifications.notes(activity)
                if (notes.isEmpty()) notesTitle.text = "NO NOTIFICATIONS"
                else {
                    notesTitle.text = "NOTIFICATIONS  ·  A OPEN   X CLEAR"
                    notes.take(20).forEach { n ->
                        row(if (n.title.isBlank()) n.app else "${n.app}  ·  ${n.title}", n.text, n)
                    }
                }
            }
            focus = focus.coerceAtMost(Nav.TILES + Nav.BARS + rows.size - 1)
        }

        private fun openRow(note: DSlotNotifications.Note?) {
            if (note == null) {
                go(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                return
            }
            val sent = runCatching { note.open?.send(); note.open != null }.getOrDefault(false)
            if (sent) close() else hint.text = "That notification has nothing to open."
        }

        private fun clearRow(note: DSlotNotifications.Note) {
            if (!note.clearable) { hint.text = "That one can't be cleared."; return }
            DSlotNotifications.clear(note.key)
            card.postDelayed({ refresh() }, 150)
        }

        private fun swap() {
            val main = activity as? MainActivity
            if (main == null || !main.canSwapScreens()) { hint.text = "There's only one screen here."; return }
            dismiss()
            main.swapScreens()
        }

        private fun paint() {
            rows.forEachIndexed { i, (view, _) ->
                val chosen = focus == Nav.TILES + Nav.BARS + i
                view.background = GradientDrawable().apply {
                    setColor(if (chosen) DSlotUi.selected else DSlotUi.menuSurface)
                    setCornerRadius(dp(10).toFloat())
                }
                if (chosen) notesScroll.post { notesScroll.smoothScrollTo(0, (view.top - dp(4)).coerceAtLeast(0)) }
            }
            tiles.forEachIndexed { i, t -> t.paint(i == focus) }
            bars.forEachIndexed { i, b -> b.focused = focus == Nav.TILES + i; b.view.invalidate() }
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
                hint.text = "Allow D-Slot to turn Bluetooth on and off, then press A again."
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
                hint.text = "Allow D-Slot to change Do Not Disturb, then come back."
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
                hint.text = "Brightness here only. A on the bar lets it change Android's."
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

        private fun text(size: Float, colour: Int) = TextView(activity).apply {
            typeface = font; textSize = size; setTextColor(colour)
        }

        /** A toggle: its name over its state, filled while on. */
        private inner class Tile(name: String, val action: () -> Unit) {
            val label = text(13f, DSlotUi.menuInk).apply { text = name; maxLines = 2; gravity = Gravity.CENTER }
            val state = text(12f, DSlotUi.menuMuted).apply { gravity = Gravity.CENTER }
            val view = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(6), dp(6), dp(6))
                addView(label); addView(state)
            }
            private var on = false
            fun set(on: Boolean, words: String) { this.on = on; state.text = words }
            fun press() { action(); card.postDelayed({ refresh() }, 250) }
            fun paint(focused: Boolean) {
                val fill = if (on) DSlotUi.accent else DSlotUi.menuSurface
                val inkOn = Color.rgb(30, 28, 24)
                label.setTextColor(if (on) inkOn else DSlotUi.menuInk)
                state.setTextColor(if (on) inkOn else DSlotUi.menuMuted)
                view.background = GradientDrawable().apply {
                    setColor(fill)
                    setCornerRadius(dp(14).toFloat())
                    if (focused) setStroke(dp(3), DSlotUi.menuInk)
                }
                view.animate().scaleX(if (focused) 1.04f else 1f).scaleY(if (focused) 1.04f else 1f)
                    .setDuration(120).start()
            }
        }

        /** A bar the D-pad or a finger slides, its fill and number live. */
        private inner class Bar(val name: String, val read: () -> Float, val write: (Float) -> Unit) {
            var focused = false
            private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font }
            val view: View = object : View(activity) {
                override fun onDraw(canvas: Canvas) {
                    val v = read().coerceIn(0f, 1f)
                    val h = height.toFloat()
                    val w = width.toFloat()
                    pen.textSize = dp(13).toFloat()
                    pen.color = if (focused) DSlotUi.menuInk else DSlotUi.menuMuted
                    canvas.drawText(name, 0f, h * 0.36f, pen)
                    val number = "${Math.round(v * 100)}%"
                    canvas.drawText(number, w - pen.measureText(number), h * 0.36f, pen)
                    val top = h * 0.56f
                    val track = RectF(0f, top, w, top + dp(12))
                    val r = dp(6).toFloat()
                    pen.color = DSlotUi.menuSurface
                    canvas.drawRoundRect(track, r, r, pen)
                    pen.color = if (focused) DSlotUi.accent else DSlotUi.menuMuted
                    canvas.drawRoundRect(RectF(0f, top, maxOf(w * v, r * 2), top + dp(12)), r, r, pen)
                    if (focused) {
                        pen.color = DSlotUi.menuInk
                        canvas.drawCircle((w * v).coerceIn(r, w - r), top + dp(6), dp(9).toFloat(), pen)
                    }
                }
            }.apply {
                setOnTouchListener { v, e ->
                    if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
                        v.parent.requestDisallowInterceptTouchEvent(true)
                        focus = Nav.TILES + bars.indexOf(this@Bar)
                        write((e.x / v.width).coerceIn(0f, 1f))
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
                if (name == "BRIGHTNESS" && !Settings.System.canWrite(activity)) {
                    go(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${activity.packageName}")))
                }
            }
        }
    }
}
