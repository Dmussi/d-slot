package com.dmussi.dslot

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * D-Slot's own keyboard on the second screen (Diego 2026-12-15: on the
 * AYANEO Pocket DS a form was on the upper screen and Android's keyboard
 * covered it there). Android shows its keyboard only on the screen of the
 * window being typed in, so on a two-screen handheld a form's fields don't
 * ask for it; this one is drawn on the other screen, where it is tapped,
 * and types into the form's field with the focus. Its window never takes
 * the focus, so the controller stays on the form.
 */
internal class SecondKeyboard private constructor(
    private val activity: Activity,
    private val target: () -> EditText?,
    private val onDone: () -> Unit,
) {
    private var window: Dialog? = null
    private var closed = false
    private var shift = false
    private var symbols = false
    private lateinit var rows: LinearLayout

    private fun show() {
        if (closed || window != null) return
        val display = SecondScreen.otherDisplay(activity,
            activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager) ?: return
        val presentation = SecondScreen.presentable(display) && !SecondScreen.hostOnly()
        val context: Context = if (presentation) {
            activity.createDisplayContext(display).createWindowContext(TYPE_PRESENTATION, null)
        } else {
            SecondScreenHost.on(display.displayId) ?: run {
                SecondScreenHost.open(activity, display.displayId) {
                    activity.window.decorView.post { show() }
                }
                return
            }
        }
        val made = Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)
        made.window?.let { w ->
            if (presentation) w.setType(TYPE_PRESENTATION)
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setBackgroundDrawable(ColorDrawable(DSlotUi.menuBackground))
            w.setGravity(Gravity.FILL)
        }
        made.setCancelable(false)
        made.setCanceledOnTouchOutside(false)
        made.setContentView(layout(made.context))
        try {
            made.show()
            made.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window = made
            DSlotLog.i(TAG, "Keyboard on display ${display.displayId}")
        } catch (error: Exception) {
            DSlotLog.w(TAG, "Cannot show the keyboard on display ${display.displayId}", error)
        }
    }

    fun close() {
        closed = true
        try { window?.dismiss() } catch (_: Exception) { }
        window = null
    }

    private fun layout(context: Context): View {
        rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = DSlotUi.dp(context, 8)
            setPadding(pad, pad, pad, pad)
        }
        fill()
        return rows
    }

    private fun fill() {
        val context = rows.context
        rows.removeAllViews()
        val layout = if (symbols) SYMBOLS else LETTERS
        for (row in layout) {
            val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for (key in row) line.addView(key(context, key), LinearLayout.LayoutParams(0, -1, weight(key)))
            rows.addView(line, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }

    private fun weight(key: String): Float = when (key) {
        SPACE -> 4f
        SHIFT, BACK, MODE, DONE -> 1.6f
        else -> 1f
    }

    private fun shown(key: String): String = when (key) {
        SPACE -> "SPACE"
        SHIFT -> if (shift) "ABC" else "abc"
        BACK -> "⌫"
        MODE -> if (symbols) "ABC" else "?123"
        DONE -> "NEXT"
        else -> if (shift) key.uppercase() else key
    }

    private fun key(context: Context, key: String): TextView {
        val margin = DSlotUi.dp(context, 3)
        return TextView(context).apply {
            text = shown(key)
            typeface = DSlotUi.font(context)
            textSize = if (key.length == 1) 20f else 14f
            gravity = Gravity.CENTER
            setTextColor(DSlotUi.menuInk)
            isAllCaps = false
            background = GradientDrawable().apply {
                cornerRadius = DSlotUi.dp(context, 8).toFloat()
                setColor(if (key.length == 1) DSlotUi.menuSurface else DSlotUi.selected)
            }
            layoutParams = LinearLayout.LayoutParams(0, -1).apply { setMargins(margin, margin, margin, margin) }
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> view.alpha = .55f
                    MotionEvent.ACTION_UP -> { view.alpha = 1f; press(key) }
                    MotionEvent.ACTION_CANCEL -> view.alpha = 1f
                }
                true
            }
        }.also { it.setPadding(0, 0, 0, 0) }
    }

    private fun press(key: String) {
        val field = target()
        when (key) {
            SHIFT -> { shift = !shift; fill(); return }
            MODE -> { symbols = !symbols; fill(); return }
            DONE -> { onDone(); return }
        }
        field ?: return
        val text = field.text ?: return
        val start = field.selectionStart.coerceAtLeast(0)
        val end = field.selectionEnd.coerceAtLeast(0)
        val (from, to) = minOf(start, end) to maxOf(start, end)
        if (key == BACK) {
            if (from != to) text.delete(from, to)
            else if (from > 0) text.delete(from - 1, from)
            return
        }
        val typed = if (key == SPACE) " " else if (shift) key.uppercase() else key
        text.replace(from, to, typed)
        field.setSelection((from + typed.length).coerceAtMost(text.length))
    }

    companion object {
        private const val TAG = "SecondKeyboard"
        /** WindowManager.LayoutParams.TYPE_PRESENTATION, hidden from apps. */
        private const val TYPE_PRESENTATION = 2037
        private const val SPACE = "space"
        private const val SHIFT = "shift"
        private const val BACK = "back"
        private const val MODE = "mode"
        private const val DONE = "done"
        private val LETTERS = listOf(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
            listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
            listOf("a", "s", "d", "f", "g", "h", "j", "k", "l", "@"),
            listOf(SHIFT, "z", "x", "c", "v", "b", "n", "m", ".", BACK),
            listOf(MODE, "-", "_", SPACE, "/", DONE),
        )
        private val SYMBOLS = listOf(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
            listOf("!", "#", "$", "%", "&", "*", "+", "=", "?", "^"),
            listOf("(", ")", "[", "]", "{", "}", "<", ">", ":", ";"),
            listOf(SHIFT, "'", "\"", ",", "~", "`", "|", "\\", ".", BACK),
            listOf(MODE, "-", "_", SPACE, "/", DONE),
        )

        /** A second screen is there to put the keyboard on. */
        fun available(activity: Activity): Boolean =
            SecondScreen.enabled(activity) && SecondScreen.otherDisplay(activity,
                activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager) != null

        /** The keyboard on the other screen, typing into [target]'s field;
         *  NEXT calls [onDone]. Null without a second screen. */
        fun open(activity: Activity, target: () -> EditText?, onDone: () -> Unit): SecondKeyboard? {
            if (!available(activity)) return null
            return SecondKeyboard(activity, target, onDone).also { it.show() }
        }
    }
}
