package fyi.slot.konkr

import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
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
) : DisplayManager.DisplayListener {
    private val displays = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val handler = Handler(Looper.getMainLooper())
    private var panel: Panel? = null
    private var shown: String? = null
    private var running = false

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

    private fun secondDisplay(): Display? =
        displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }

    private fun attach() {
        if (panel != null) return
        val display = secondDisplay() ?: return
        panel = try {
            Panel(activity, display).also { it.show() }
        } catch (error: WindowManager.InvalidDisplayException) {
            SlotLog.e(TAG, "Second display went away", error); null
        } catch (error: Exception) {
            SlotLog.e(TAG, "Cannot show on the second display", error); null
        }
        shown = null
    }

    private fun detach() {
        try { panel?.dismiss() } catch (_: Exception) { }
        panel = null
        shown = null
    }

    private fun refresh() {
        val view = panel ?: run { attach(); panel } ?: return
        val line = try { selected() } catch (_: Throwable) { null }
        if (line == shown) return
        shown = line
        view.update(Selection.parse(line), activity.filesDir)
    }

    override fun onDisplayAdded(displayId: Int) { if (running) attach() }
    override fun onDisplayRemoved(displayId: Int) {
        if (panel?.display?.displayId == displayId) detach()
    }
    override fun onDisplayChanged(displayId: Int) { }

    /** The shelf's selected cart, as slot-android publishes it. */
    data class Selection(val system: String, val title: String, val uri: String) {
        companion object {
            fun parse(line: String?): Selection? {
                val parts = line?.split('\t') ?: return null
                if (parts.size != 3 || parts[2].isBlank()) return null
                return Selection(parts[0], parts[1], parts[2])
            }
        }
    }

    private class Panel(context: Context, display: Display) : Presentation(context, display) {
        private lateinit var label: ImageView
        private lateinit var title: TextView
        private lateinit var system: TextView
        private lateinit var hint: TextView

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            val font: Typeface = SlotUi.font(context)
            val pad = SlotUi.dp(context, 24)
            label = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
            }
            title = TextView(context).apply {
                typeface = font; textSize = 22f; setTextColor(SlotUi.ink)
                gravity = Gravity.CENTER; maxLines = 2
            }
            system = TextView(context).apply {
                typeface = font; textSize = 15f; setTextColor(SlotUi.accent)
                gravity = Gravity.CENTER
            }
            hint = TextView(context).apply {
                typeface = font; textSize = 15f; setTextColor(SlotUi.muted)
                gravity = Gravity.CENTER; text = "slot."
            }
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(pad, pad, pad, pad)
                setBackgroundColor(SlotUi.background)
                addView(label, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(title, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = pad / 2 })
                addView(system)
                addView(hint)
            }
            setContentView(column)
            update(null, context.filesDir)
        }

        fun update(cart: Selection?, filesDir: File) {
            if (!::label.isInitialized) return
            if (cart == null) {
                label.setImageDrawable(null)
                title.text = ""
                system.text = ""
                hint.visibility = android.view.View.VISIBLE
                return
            }
            hint.visibility = android.view.View.GONE
            title.text = cart.title
            system.text = cart.system.uppercase(java.util.Locale.ROOT)
            val art = try {
                CartLabelPaths.file(filesDir, cart.uri).takeIf { it.isFile }
                    ?.let { BitmapFactory.decodeFile(it.absolutePath) }
            } catch (_: Exception) { null }
            label.setImageBitmap(art)
        }
    }

    companion object {
        private const val TAG = "SecondScreen"
        private const val POLL_MS = 200L
        private const val PREFS = "slot_second_screen"
        private const val KEY_ON = "on"

        fun enabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, true)

        fun setEnabled(context: Context, on: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
        }

        fun available(context: Context): Boolean =
            (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
                .getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .any { it.displayId != Display.DEFAULT_DISPLAY }
    }
}
