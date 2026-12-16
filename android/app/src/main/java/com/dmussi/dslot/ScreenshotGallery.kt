package com.dmussi.dslot

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.ContentUris
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.provider.MediaStore
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * A game's screenshots in one place (Diego 2026-12-16, after Cocoon's
 * Picnic): the pictures in the handheld's screenshot folders (Android's own,
 * RetroArch's, an emulator's) taken while that game was playing from
 * D-Slot (PlaySessions). Opened from the game's LAUNCH WITH window; left and
 * right turn, B closes. Asks Android for leave to see pictures once.
 */
internal object ScreenshotGallery {
    const val REQUEST = 7351
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "slot-screenshots").apply { isDaemon = true } }

    fun allowed(activity: Activity): Boolean =
        activity.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** The game's screenshots, newest first (off the main thread). */
    fun find(activity: Activity, gameName: String): List<Uri> {
        if (!allowed(activity)) return emptyList()
        val sessions = PlaySessions.all(activity.filesDir).filter { it.game == gameName }
        if (sessions.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Long, Uri>>()
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.RELATIVE_PATH)
        val from = sessions.minOf { it.start }
        val selection = "(${MediaStore.Images.Media.DATE_ADDED} >= ?) AND " +
            "(LOWER(${MediaStore.Images.Media.RELATIVE_PATH}) LIKE '%screenshot%')"
        activity.contentResolver.query(collection, projection, selection, arrayOf((from / 1000).toString()),
            "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val taken = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            val added = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            while (c.moveToNext()) {
                val at = c.getLong(taken).takeIf { it > 0 } ?: (c.getLong(added) * 1000)
                if (PlaySessions.gameAt(sessions, at) == gameName)
                    out.add(at to ContentUris.withAppendedId(collection, c.getLong(id)))
            }
        }
        return out.sortedByDescending { it.first }.map { it.second }
    }

    /** The viewer, over everything; [onClose] when it goes. */
    fun open(activity: Activity, title: String, shots: List<Uri>, onClose: () -> Unit) {
        if (shots.isEmpty()) { onClose(); return }
        var at = 0
        val picture = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val caption = TextView(activity).apply {
            typeface = DSlotUi.font(activity); textSize = 14f; setTextColor(DSlotUi.ink)
            setPadding(DSlotUi.dp(activity, 16), DSlotUi.dp(activity, 10), DSlotUi.dp(activity, 16), DSlotUi.dp(activity, 10))
        }
        val dialog = object : Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.action != KeyEvent.ACTION_DOWN) return true
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> show(at - 1)
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> show(at + 1)
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_A -> dismiss()
                }
                return true
            }
            fun show(index: Int) {
                at = Math.floorMod(index, shots.size)
                caption.text = "$title    ${at + 1} / ${shots.size}    ◀ ▶  B close"
                val uri = shots[at]
                picture.setImageDrawable(null)
                worker.execute {
                    val bitmap = try {
                        activity.contentResolver.openInputStream(uri)?.use { stream ->
                            BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply { inSampleSize = 1 })
                        }
                    } catch (_: Exception) { null }
                    picture.post { if (shots.getOrNull(at) == uri) picture.setImageBitmap(bitmap) }
                }
            }
        }
        dialog.setContentView(FrameLayout(activity).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            addView(picture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(caption, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
            setOnClickListener { dialog.show(at + 1) }
        })
        dialog.window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.BLACK))
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        dialog.setOnDismissListener { onClose() }
        dialog.show()
        dialog.show(0)
    }
}
