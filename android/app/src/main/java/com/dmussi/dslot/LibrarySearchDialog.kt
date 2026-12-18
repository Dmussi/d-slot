package com.dmussi.dslot

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.InputMethodManager
import android.widget.TextView

/**
 * The menu's Search window (UI action 120): a field, and the games whose
 * titles match as rows under it (LibrarySearch). The library list is read
 * and indexed off the UI thread; typing only filters what is already in
 * memory. Choosing a game, or Random Game, closes the window and
 * [onChoose] moves the shelf to it; [onClose] runs however the window closes.
 */
internal object LibrarySearchDialog {
    private const val TYPING_PAUSE_MS = 120L

    fun open(activity: Activity, loadIndex: () -> String?, onChoose: (LibrarySearch.Entry) -> Unit,
             onClose: () -> Unit) {
        val main = Handler(Looper.getMainLooper())
        var entries: List<LibrarySearch.Entry>? = null
        val rows = ArrayList<TextView>()
        var chosen = false
        val dialog = DSlotModalDialog(activity, "SEARCH", "Type part of a game's name. Press A to type.",
            onDismiss = {
                main.removeCallbacksAndMessages(null)
                onClose()
            })
        val field = dialog.addInput("TITLE", "Game name")
        fun showResults() {
            for (row in rows) dialog.removeRow(row)
            rows.clear()
            val all = entries
            val query = field.text?.toString().orEmpty()
            if (all == null) {
                dialog.setMessage("Reading the library…")
                return
            }
            if (all.isEmpty() || query.isBlank()) {
                dialog.setMessage(if (all.isEmpty()) "No games yet. Check Library > ROM Folder."
                    else "Type part of a game's name. Press A to type.")
                return
            }
            val found = LibrarySearch.search(all, query, LibrarySearch.MAX_RESULTS + 1)
            dialog.setMessage(when {
                found.isEmpty() -> "No matches. Try fewer words or part of a title."
                found.size > LibrarySearch.MAX_RESULTS -> "Showing the first ${LibrarySearch.MAX_RESULTS}. Type more to narrow the list."
                found.size == 1 -> "1 match. Select to view on the shelf."
                else -> "${found.size} matches. Select to view on the shelf."
            })
            for (entry in found.take(LibrarySearch.MAX_RESULTS)) {
                rows.add(dialog.addRow(LibrarySearch.row(entry)) {
                    if (chosen) return@addRow
                    chosen = true
                    onChoose(entry)
                    dialog.dismiss()
                })
            }
        }
        // Random Game (the main menu's row until 2026-12-18): any game of
        // the library, the shelf moved to it as a found one is.
        dialog.addButton("Random Game") {
            val pick = entries?.takeIf { it.isNotEmpty() }?.random() ?: return@addButton
            if (chosen) return@addButton
            chosen = true
            onChoose(pick)
            dialog.dismiss()
        }
        val refresh = Runnable { showResults() }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                main.removeCallbacks(refresh)
                main.postDelayed(refresh, TYPING_PAUSE_MS)
            }
        })
        // The keyboard's own key: to the first result, the keyboard away.
        field.setOnEditorActionListener { view, _, _ ->
            main.removeCallbacks(refresh)
            showResults()
            (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(view.windowToken, 0)
            rows.firstOrNull()?.requestFocus()
            true
        }
        dialog.show()
        showResults()
        Thread({
            val loaded = try { LibrarySearch.parse(loadIndex()) } catch (error: Exception) {
                DSlotLog.w("LibrarySearch", "Library list unreadable", error)
                emptyList()
            }
            main.post {
                if (!dialog.isShowing()) return@post
                entries = loaded
                showResults()
            }
        }, "dslot-search-index").start()
    }
}
