package com.dmussi.dslot

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.WindowInsets
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Single native-Slot-style confirmation / form surface for application-owned
 * dialogs. A vertical selected-row list, authentic font and controller legend
 * match Slot's menus. Android-owned permission and IME screens stay native.
 *
 * B cancels; D-pad navigates all fields/actions; A selects (or edits a field).
 * Sensitive confirmations default to the first, caller-provided safe action.
 */
internal class DSlotModalDialog(
    private val activity: Activity,
    title: String,
    message: String,
    private val onDismiss: () -> Unit = {},
) {
    private val isRaLogin = title.equals("RETROACHIEVEMENTS", ignoreCase = true)
    private val isRaSignOut = title.equals("SIGN OUT", ignoreCase = true)
    private var busy = false
    private val buttons = ArrayList<TextView>()
    private val secretFields = ArrayList<EditText>()
    private val fields = ArrayList<EditText>()
    /** Each field's label, shown and hidden with it. */
    private val fieldLabels = HashMap<EditText, View>()
    private var messageText: TextView? = null
    /** On a two-screen handheld: D-Slot's keyboard on the other screen,
     *  instead of Android's over the form (SecondKeyboard). */
    private val twoScreens = SecondKeyboard.available(activity)
    private var keyboard: SecondKeyboard? = null
    private var lastField: EditText? = null
    /** Rows whose value Left / Right (or A) change: the value's step. */
    private val choices = HashMap<TextView, (Int) -> Unit>()
    /** What a row does when the cursor reaches it (the bottom screen's card). */
    private val rowFocus = HashMap<View, () -> Unit>()
    private var onL1: (() -> Unit)? = null
    private var onR1: (() -> Unit)? = null
    private lateinit var legend: LinearLayout
    private val dialog = object : Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
        /** Closing: its window still takes the keys while it fades out,
         *  so an A pressed right after B reached it and was lost; they go
         *  to slot. instead (Siham 2026-11-17, Settings after RA). */
        private var closing = false

        override fun dismiss() {
            closing = true
            super.dismiss()
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (closing) return activity.dispatchKeyEvent(event)
            // Controller keys as the shelf reads them (Settings > Controls),
            // so a swapped A / B works here too (issue #123).
            val keyCode = DSlotKeys.menuCode(event)
            if (keyCode == DSlotKeys.NONE) return true
            when (keyCode) {
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                    if (event.action == KeyEvent.ACTION_DOWN &&
                        event.repeatCount == 0 && !busy) {
                        // B while typing closes the keyboard only: the page
                        // and its text stay (Siham 2026-11-09).
                        val imeShown = window?.decorView?.rootWindowInsets
                            ?.isVisible(WindowInsets.Type.ime()) == true
                        val focus = currentFocus
                        if (imeShown && focus is EditText) {
                            (activity.getSystemService(Context.INPUT_METHOD_SERVICE)
                                as? InputMethodManager)?.hideSoftInputFromWindow(focus.windowToken, 0)
                        } else dismiss()
                    }
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1 -> {
                    val action = if (keyCode == KeyEvent.KEYCODE_BUTTON_L1) onL1 else onR1
                    if (action != null) {
                        if (event.action == KeyEvent.ACTION_DOWN &&
                            event.repeatCount == 0 && !busy) action()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action == KeyEvent.ACTION_DOWN && !busy &&
                        (event.repeatCount == 0 || event.repeatCount % 3 == 0)) {
                        moveFocus(if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1,
                            wrap = event.repeatCount == 0)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    // Preserve editing/cursor semantics when IME has focus.
                    if (currentFocus is EditText) return super.dispatchKeyEvent(event)
                    if (event.action == KeyEvent.ACTION_DOWN &&
                        event.repeatCount == 0 && !busy) {
                        val step = if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
                        val choice = (currentFocus as? TextView)?.let { choices[it] }
                        if (choice != null) choice(step) else moveFocus(step)
                    }
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER -> {
                    if (event.action == KeyEvent.ACTION_DOWN &&
                        event.repeatCount == 0 && !busy) {
                        val focus = currentFocus
                        if (focus is EditText && twoScreens) {
                            // Typed on the other screen's keyboard.
                        } else if (focus is EditText) {
                            focus.requestFocus()
                            val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE)
                                as? InputMethodManager
                            imm?.showSoftInput(focus, InputMethodManager.SHOW_IMPLICIT)
                        } else if (focus is TextView && choices.containsKey(focus)) {
                            choices[focus]?.invoke(1)
                        } else {
                            (focus as? TextView)?.takeIf { it in buttons && it.isEnabled }
                                ?.performClick()
                        }
                    }
                    return true
                }
            }
            return super.dispatchKeyEvent(event)
        }
    }
    private val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(DSlotUi.menuPixel(activity, 24), DSlotUi.menuPixel(activity, 14),
            DSlotUi.menuPixel(activity, 24), dp(6))
    }
    /** Liquid glass (Diego 2026-12-18): the window is a glass panel a
     *  little in from the screen's edges, the shelf blurred behind it. */
    /** Opaque since 2026-12-18: a see-through window left a trail of its
     *  scrolled rows on the KONKR, whatever clears it. Its frost is a
     *  blurred picture of the shelf taken as it opens (backdrop), still
     *  while the window is up, so the glass stays see-through to it. */
    private val blurred = true
    private val backdrop = android.widget.ImageView(activity).apply {
        scaleType = android.widget.ImageView.ScaleType.FIT_XY
        setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
            DSlotUi.menuPixel(activity, 10).toFloat(), DSlotUi.menuPixel(activity, 10).toFloat(),
            android.graphics.Shader.TileMode.CLAMP))
        lastShelf?.let { setImageBitmap(it) }
    }
    /** The theme's ground a little over the frost, so the glass reads. */
    private val frost = View(activity).apply {
        setBackgroundColor((DSlotUi.glassGround() and 0xffffff) or (0x55 shl 24))
    }
    private val frame = android.widget.FrameLayout(activity).apply {
        val gap = DSlotUi.menuPixel(activity, 12)
        setPadding(gap, gap, gap, gap)
        root.background = DSlotUi.glassPanel(activity, blurred)
        root.clipToOutline = true
        addView(root, android.widget.FrameLayout.LayoutParams(-1, -1))
    }
    private val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        // The RA heading image contains a ~16 logical-pixel transparent
        // gutter; its first visible letter begins at x=32+16. Native Slot
        // menu entries begin 5 pixels after the title's visible ink.
        // Match the account dashboard: text and inputs begin at x=53.
        // Keep the smaller trailing inset to preserve input-field width.
        // Every form (RomM's too) lines up with it, as the RA page: they
        // sat 16 px left of the title (Siham 2026-11-15).
        val inset = if (isRaSignOut) {
            DSlotUi.dp(activity, 12)
        } else {
            DSlotUi.menuPixel(activity, 16) + DSlotUi.menuEntryInset(activity)
        }
        setPadding(inset, 0, if (isRaSignOut) inset else DSlotUi.menuEntryInset(activity), 0)
    }
    private val scroll = ScrollView(activity).apply {
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        isFillViewport = false
        // Rows fade at the edges instead of being cut in half.
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(DSlotUi.menuPixel(activity, 18))
    }
    private val actions = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
    }
    private val errorText = DSlotUi.label(activity, "", 12f, DSlotUi.error, upper = false).apply {
        visibility = View.GONE
        setPadding(0, dp(8), 0, 0)
    }

    private fun focusTargets(): List<View> =
        (fields + buttons).filter { it.isEnabled && it.visibility == View.VISIBLE }

    private fun moveFocus(delta: Int, wrap: Boolean = true) {
        val items = focusTargets()
        if (items.isEmpty()) return
        val active = items.indexOf(dialog.currentFocus)
        if (!wrap && active >= 0 && active + delta !in items.indices) return
        val next = if (active < 0) 0
            else (active + delta + items.size) % items.size
        focusStart(items[next])
        // Back on the first item: the page's top, the sentence under the
        // title in view again (Siham 2026-11-15).
        if (next == 0) scroll.post { scroll.smoothScrollTo(0, 0) }
    }

    /** Hints' gap: 35 where they fit, down to 18 on a narrow screen; still
     *  too wide, the obvious key goes (A SELECT, else B BACK), as slot.'s
     *  own legends (Siham 2026-11-15). */
    private fun fitLegend() {
        val room = activity.resources.displayMetrics.widthPixels -
            root.paddingLeft - root.paddingRight
        fun widths(): Int {
            var total = 0
            for (i in 0 until legend.childCount) {
                val child = legend.getChildAt(i)
                child.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                total += child.measuredWidth
            }
            return total
        }
        fun setGap(gap: Int) {
            for (i in 1 until legend.childCount) {
                (legend.getChildAt(i).layoutParams as? LinearLayout.LayoutParams)?.leftMargin = gap
            }
            legend.requestLayout()
        }
        var gaps = (legend.childCount - 1).coerceAtLeast(0)
        if (widths() + gaps * dp(35) <= room) { setGap(dp(35)); return }
        val gap = if (gaps == 0) 0 else ((room - widths()) / gaps).coerceAtLeast(dp(18))
        setGap(gap.coerceAtMost(dp(35)))
        if (widths() + gaps * gap <= room || legend.childCount < 2) return
        val obvious = legendKeys.indexOfFirst { it == "A" }.takeIf { it >= 0 }
            ?: legendKeys.indexOfFirst { it == "B" }.takeIf { it >= 0 } ?: return
        legend.removeViewAt(obvious)
        legendKeys.removeAt(obvious)
        (legend.getChildAt(0)?.layoutParams as? LinearLayout.LayoutParams)?.leftMargin = 0
        gaps = (legend.childCount - 1).coerceAtLeast(0)
        if (gaps > 0) setGap(((room - widths()) / gaps).coerceIn(dp(18), dp(35)))
    }

    /** The keys in the legend, in order (fitLegend drops one by name). */
    private val legendKeys = mutableListOf<String>()

    init {
        root.addView(DSlotUi.menuHeader(activity, title),
            LinearLayout.LayoutParams(-1, DSlotUi.menuPixel(activity, 50)))
        root.addView(View(activity), LinearLayout.LayoutParams(-1,
            DSlotUi.menuPixel(activity, if (isRaLogin) 9 else 19)))
        if (message.isNotBlank()) {
            val text = DSlotUi.label(activity, message, 15f, DSlotUi.menuMuted,
                upper = false).apply {
                setPadding(0, 0, 0, dp(14))
                // Two lines: "Sign in to earn achievements (Casual mode)."
                // was cut on narrow screens (Siham 2026-11-15).
                maxLines = if (isRaLogin) 2 else 5
            }
            messageText = text
            // Fixed above the rows (Diego 2026-12-18): in the list it
            // scrolled half out of view under Get Apps' tabs.
            if (isRaLogin) body.addView(text)
            else root.addView(text, LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = DSlotUi.menuPixel(activity, 16) + DSlotUi.menuEntryInset(activity)
            })
        }
        body.addView(errorText)
        scroll.addView(body, android.widget.FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(actions, LinearLayout.LayoutParams(-1, -2))
        legend = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        legend.addView(DSlotUi.nativeHint(activity, "A", "SELECT"))
        legend.addView(DSlotUi.nativeHint(activity, "B", "BACK"),
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(35) })
        legendKeys.addAll(listOf("A", "B"))
        fitLegend()
        root.addView(legend, LinearLayout.LayoutParams(-1,
            DSlotUi.menuPixel(activity, 53)))
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(android.widget.FrameLayout(activity).apply {
            addView(backdrop, android.widget.FrameLayout.LayoutParams(-1, -1))
            addView(frost, android.widget.FrameLayout.LayoutParams(-1, -1))
            addView(frame, android.widget.FrameLayout.LayoutParams(-1, -1))
        })
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener {
            keyboard?.close()
            keyboard = null
            secretFields.forEach { it.text.clear() }
            onDismiss()
        }
    }

    fun addInput(label: String, hint: String, password: Boolean = false): EditText {
        // Fixed logical pixels are essential on the 960x640 KONKR:
        // high OEM density formerly made two 48dp fields overflow the RA
        // viewport until the first D-pad focus movement scrolled it.
        val labelHeight = if (isRaLogin) DSlotUi.menuPixel(activity, 22) else dp(27)
        val fieldHeight = if (isRaLogin) DSlotUi.menuPixel(activity, 45) else dp(48)
        val fieldGap = if (isRaLogin) DSlotUi.menuPixel(activity, 16) else dp(10)
        val caption = DSlotUi.label(activity, label, 13f, DSlotUi.menuMuted)
        body.addView(caption,
            LinearLayout.LayoutParams(-1, labelHeight).apply {
                topMargin = if (isRaLogin) DSlotUi.menuPixel(activity, 3) else dp(4)
                // Give USERNAME/PASSWORD visible breathing room above the box.
                // The compact 960x640 RA viewport still fits without scrolling.
                if (isRaLogin) bottomMargin = DSlotUi.menuPixel(activity, 7)
            })
        val field = DSlotUi.field(activity, hint, password)
        if (isRaLogin) {
            // The box is 45 canvas pixels: Android's 48dp minimum and 10dp
            // insets outgrew it on the KONKR and cut the text's top off.
            val side = DSlotUi.menuPixel(activity, 13)
            field.setPadding(side, 0, side, 0)
            field.minHeight = 0
            field.minimumHeight = 0
            field.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            field.includeFontPadding = false
        }
        field.contentDescription = label
        body.addView(field, LinearLayout.LayoutParams(-1, fieldHeight).apply {
            bottomMargin = fieldGap
        })
        if (twoScreens) field.showSoftInputOnFocus = false
        field.setOnFocusChangeListener { _, focused -> if (focused) lastField = field }
        fields.add(field)
        fieldLabels[field] = caption
        if (password) secretFields.add(field)
        body.removeView(errorText)
        body.addView(errorText)
        return field
    }

    fun addButton(label: String, onClick: () -> Unit): TextView {
        val button = DSlotUi.label(activity, label, 16f, DSlotUi.menuMuted).apply {
            gravity = Gravity.CENTER_VERTICAL
            val inset = if (isRaSignOut) {
                DSlotUi.dp(activity, 12)
            } else DSlotUi.menuPixel(activity, 16) + DSlotUi.menuEntryInset(activity)
            setPadding(inset, 0, inset, 0)
            isFocusable = true
            // Android's own focus square showed behind the glass pill's
            // round corners (Diego 2026-12-18).
            defaultFocusHighlightEnabled = false
            isClickable = true
            contentDescription = label
            setOnFocusChangeListener { view, focused ->
                view.background = DSlotUi.rowBackground(activity, focused)
                setTextColor(if (focused) DSlotUi.menuInk else DSlotUi.menuMuted)
                if (focused) rowFocus[view]?.invoke()
            }
            setOnClickListener { if (!busy) onClick() }
        }
        actions.addView(button, LinearLayout.LayoutParams(-1,
            DSlotUi.menuPixel(activity, 52)))
        buttons.add(button)
        return button
    }

    /** A row A presses, in the page that scrolls: for long lists (Get Apps)
     *  that the buttons' fixed area under the page can't hold. */
    fun addRow(label: String, onClick: () -> Unit): TextView {
        val row = DSlotUi.label(activity, label, 16f, DSlotUi.menuMuted).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(DSlotUi.menuEntryInset(activity), 0, DSlotUi.menuEntryInset(activity), 0)
            isFocusable = true
            // Android's own focus square showed behind the glass pill's
            // round corners (Diego 2026-12-18).
            defaultFocusHighlightEnabled = false
            isClickable = true
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            contentDescription = label
            setOnFocusChangeListener { view, focused ->
                view.background = DSlotUi.rowBackground(activity, focused)
                setTextColor(if (focused) DSlotUi.menuInk else DSlotUi.menuMuted)
                if (focused) rowFocus[view]?.invoke()
            }
            setOnClickListener { if (!busy) onClick() }
        }
        body.addView(row, LinearLayout.LayoutParams(-1, DSlotUi.menuPixel(activity, 46)))
        buttons.add(row)
        body.removeView(errorText)
        body.addView(errorText)
        return row
    }

    /** Takes away a row addRow added (Search's results as the text changes). */
    fun removeRow(row: TextView) {
        body.removeView(row)
        buttons.remove(row)
        rowFocus.remove(row)
    }

    /** [action] runs each time the cursor reaches [row] (Diego 2026-12-18:
     *  Get Apps' and Emulators' selection on the bottom screen). */
    fun onFocus(row: View, action: () -> Unit) {
        rowFocus[row] = action
        if (dialog.currentFocus === row) action()
    }

    /**
     * A row with a value Left / Right (or A) step through, as slot.'s own
     * settings: "REGION   < USA >". [onChange] hears the new index.
     */
    fun addChoice(label: String, values: List<String>, selected: Int, onChange: (Int) -> Unit): TextView {
        var index = selected.coerceIn(0, values.size - 1)
        val row = DSlotUi.label(activity, "", 16f, DSlotUi.menuMuted).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(DSlotUi.menuEntryInset(activity), 0, DSlotUi.menuEntryInset(activity), 0)
            isFocusable = true
            // Android's own focus square showed behind the glass pill's
            // round corners (Diego 2026-12-18).
            defaultFocusHighlightEnabled = false
            contentDescription = label
            setOnFocusChangeListener { view, focused ->
                view.background = DSlotUi.rowBackground(activity, focused)
                setTextColor(if (focused) DSlotUi.menuInk else DSlotUi.menuMuted)
                if (focused) rowFocus[view]?.invoke()
            }
        }
        fun show() {
            row.text = "$label   ‹ ${values[index]} ›"
            row.contentDescription = "$label, ${values[index]}, ${index + 1} of ${values.size}"
        }
        show()
        row.setOnClickListener { if (!busy) choices[row]?.invoke(1) }
        choices[row] = { step ->
            index = (index + step + values.size) % values.size
            show()
            onChange(index)
        }
        body.addView(row, LinearLayout.LayoutParams(-1, DSlotUi.menuPixel(activity, 46)))
        buttons.add(row)
        body.removeView(errorText)
        body.addView(errorText)
        return row
    }

    /** The legend's keys, in place of A SELECT and B BACK, in every
     *  legend's order: the page's own keys, then A, then B last. */
    fun setLegend(vararg keys: Pair<String, String>) {
        legend.removeAllViews()
        legendKeys.clear()
        val ordered = keys.sortedBy { (key, _) -> when (key) { "A" -> 1; "B" -> 2; else -> 0 } }
        ordered.forEachIndexed { i, (key, action) ->
            legend.addView(DSlotUi.nativeHint(activity, key, action),
                LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) leftMargin = dp(35) })
            legendKeys.add(key)
        }
        fitLegend()
    }

    /** A non-interactive heading in the scrolling list. */
    fun addSection(label: String) {
        addText(label).apply {
            setTextColor(DSlotUi.menuInk)
            textSize = 12f
            letterSpacing = .14f
            setPadding(DSlotUi.menuEntryInset(activity), dp(10), 0, dp(4))
            isAccessibilityHeading = true
        }
    }

    /** A block of text in the page that scrolls (release notes): all of
     *  its lines, where the message shows five. */
    fun addText(text: String): TextView {
        val view = DSlotUi.label(activity, text, 14f, DSlotUi.menuMuted, upper = false).apply {
            letterSpacing = 0.02f
            setLineSpacing(0f, 1.2f)
            setPadding(0, 0, 0, dp(10))
        }
        body.addView(view)
        body.removeView(errorText)
        body.addView(errorText)
        return view
    }

    /** The page up (-1) or down (1) by most of its height. */
    fun scrollPage(direction: Int) {
        scroll.smoothScrollBy(0, direction * (scroll.height * 0.8f).toInt())
    }

    fun setMessage(message: String) {
        messageText?.text = message
    }

    /** Shows or hides a field with its label (a form's other mode). */
    fun setFieldVisible(field: EditText, visible: Boolean) {
        val state = if (visible) View.VISIBLE else View.GONE
        field.visibility = state
        fieldLabels[field]?.visibility = state
        if (!visible && dialog.currentFocus == field) focusTargets().firstOrNull()?.requestFocus()
    }

    /** Tabs across the top, under the heading (D-Slot, Get Apps, Dmussi
     *  2026-12-07): the one in front in the selected row's pill. A tap
     *  picks one; L1 and R1 step through them, round the ends. */
    private var tabViews: List<TextView> = emptyList()
    private var tabSlide: android.widget.HorizontalScrollView? = null
    private var tabAt = 0

    /** The tab in front, lit, the strip slid to it: a window that changes
     *  its rows in place (Get Apps) shows the tab it switched to. */
    fun selectTab(index: Int) {
        if (index !in tabViews.indices) return
        tabAt = index
        tabViews.forEachIndexed { i, tab ->
            tab.background = if (i == index) DSlotUi.rowBackground(activity, true) else DSlotUi.chipBackground(activity)
            tab.setTextColor(if (i == index) DSlotUi.menuInk else DSlotUi.menuMuted)
        }
        val slide = tabSlide ?: return
        val tab = tabViews[index]
        slide.post { slide.smoothScrollTo((tab.left - (slide.width - tab.width) / 2).coerceAtLeast(0), 0) }
    }

    fun setTabs(names: List<String>, selected: Int, onPick: (Int) -> Unit) {
        if (names.size < 2) return
        tabAt = selected
        val pick = { index: Int -> if (!busy && index != tabAt) { onPick(index); selectTab(index) } }
        val tabs = ArrayList<TextView>()
        val strip = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        var front: View? = null
        for ((index, name) in names.withIndex()) {
            val chosen = index == selected
            val tab = DSlotUi.label(activity, name, 14f, if (chosen) DSlotUi.menuInk else DSlotUi.menuMuted).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(DSlotUi.menuPixel(activity, 14), 0, DSlotUi.menuPixel(activity, 14), 0)
                background = if (chosen) DSlotUi.rowBackground(activity, true)
                    else DSlotUi.chipBackground(activity)
                contentDescription = name
                // Touch only: the D-pad stays on the rows, the shoulders on the tabs.
                isFocusable = false
                isClickable = true
                setOnClickListener { pick(index) }
            }
            tabs.add(tab)
            if (chosen) front = tab
            strip.addView(tab, LinearLayout.LayoutParams(-2, DSlotUi.menuPixel(activity, 32)).apply {
                if (index > 0) leftMargin = DSlotUi.menuPixel(activity, 4)
            })
        }
        // More tabs than fit: the strip slides, the one in front in view.
        val slide = android.widget.HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            // Tabs past the edge fade out, a sign there are more.
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(DSlotUi.menuPixel(activity, 28))
            isFocusable = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(strip, android.widget.FrameLayout.LayoutParams(-2, -1))
        }
        tabViews = tabs
        tabSlide = slide
        // Under the heading and its gap, over the rows.
        root.addView(slide, 2.coerceAtMost(root.childCount), LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = DSlotUi.menuPixel(activity, 10)
        })
        front?.let { tab ->
            slide.post { slide.scrollTo((tab.left - (slide.width - tab.width) / 2).coerceAtLeast(0), 0) }
        }
        val count = names.size
        setShoulders("PREV", "NEXT",
            { pick((tabAt - 1 + count) % count) }, { pick((tabAt + 1) % count) })
    }

    /** L1 and R1 switch a form's modes. The legend keeps every legend's
     *  order, the page's keys then A then B (Diego 2026-12-18); a narrow
     *  screen drops A first (fitLegend). */
    fun setShoulders(left: String, right: String, onLeft: () -> Unit, onRight: () -> Unit) {
        onL1 = onLeft
        onR1 = onRight
        setLegend("L1" to left, "R1" to right, "A" to "SELECT", "B" to "BACK")
    }

    /** The first field or button shown, focused. */
    fun focusFirst() {
        focusTargets().firstOrNull()?.let(::focusStart)
    }

    /** A page of buttons only (RomM's account page) opened with nothing
     *  selected when Android was in touch mode, where a plain button can't
     *  take focus (Siham 2026-11-10): the first one is made able to. */
    private fun focusStart(view: View) {
        if (view.requestFocus()) return
        view.isFocusableInTouchMode = true
        view.requestFocus()
    }

    fun setError(message: String) {
        errorText.text = message
        errorText.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
    }

    fun setBusy(value: Boolean) {
        busy = value
        buttons.forEach { it.isEnabled = !value; it.alpha = if (value) .52f else 1f }
        dialog.setCancelable(!value)
    }

    /** The shelf behind, a quarter of its size (the blur needs no more),
     *  for the frost. Copied before this window covers it, from the
     *  shelf's own GL surface: a copy of the activity's window leaves a
     *  SurfaceView's pixels out, and the frost was flat (Diego 2026-12-19). */
    private fun copyShelf() {
        val window = activity.window ?: return
        val decor = window.decorView
        val surface = findSurface(decor)
        val source: View = surface ?: decor
        val (w, h) = source.width / 4 to source.height / 4
        if (w <= 0 || h <= 0) return
        val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val done = android.view.PixelCopy.OnPixelCopyFinishedListener { result ->
            if (result == android.view.PixelCopy.SUCCESS) {
                lastShelf = bitmap
                backdrop.setImageBitmap(bitmap)
            }
        }
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        try {
            if (surface != null && surface.holder.surface.isValid)
                android.view.PixelCopy.request(surface, bitmap, done, main)
            else android.view.PixelCopy.request(window, bitmap, done, main)
        } catch (_: Exception) { }
    }

    /** The largest SurfaceView showing in [view]'s tree: the shelf. */
    private fun findSurface(view: View): android.view.SurfaceView? {
        if (view is android.view.SurfaceView) return view.takeIf { it.isShown && it.width > 0 }
        if (view !is android.view.ViewGroup) return null
        var best: android.view.SurfaceView? = null
        for (i in 0 until view.childCount) {
            val found = findSurface(view.getChildAt(i)) ?: continue
            if (best == null || found.width * found.height > best.width * best.height) best = found
        }
        return best
    }

    fun show() {
        copyShelf()
        dialog.show()
        dialog.window?.apply {
            setWindowAnimations(R.style.DSlotWindowAnimation)
            // An opaque ground under the glass panel: every frame covers the
            // last, so scrolled rows leave no trail (Diego 2026-12-18).
            setBackgroundDrawable(ColorDrawable(DSlotUi.glassGround()))
            addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT)
            decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
        // Safe first choice on confirmations; first editable field on forms.
        // The initial focused EditText must not rely on D-pad scrolling to
        // finish its layout. Start at the top after all inputs are measured.
        scroll.post { scroll.scrollTo(0, 0) }
        if (twoScreens && fields.isNotEmpty() && keyboard == null) {
            keyboard = SecondKeyboard.open(activity,
                target = { (dialog.currentFocus as? EditText) ?: lastField?.takeIf { it.visibility == View.VISIBLE } },
                onDone = { moveFocus(1) })
        }
        (fields.firstOrNull { it.visibility == View.VISIBLE } ?: buttons.firstOrNull())?.let { first ->
            focusStart(first)
            // A window not laid out yet can refuse it: once more after.
            first.post { if (dialog.currentFocus == null) focusStart(first) }
        }
    }

    fun dismiss() = dialog.dismiss()
    fun isShowing(): Boolean = dialog.isShowing
    fun hasWindowFocus(): Boolean = dialog.window?.decorView?.hasWindowFocus() == true
    private fun dp(amount: Int) = DSlotUi.dp(activity, amount)
}

/** The shelf's last frosted picture: the next window shows it at once,
 *  while its own copy is taken. */
@Volatile internal var lastShelf: android.graphics.Bitmap? = null
