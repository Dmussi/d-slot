package com.dmussi.dslot

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import java.lang.ref.WeakReference

/**
 * D-Slot's place on a second screen Android doesn't let presentations on
 * (the AYANEO Pocket DS's lower screen, Diego 2026-12-10): a black, empty
 * activity there, under SecondScreen's picture. It never takes the
 * controller: its window is not focusable, so the shelf on the main screen
 * keeps the buttons.
 */
class SecondScreenHost : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(View(this).apply { setBackgroundColor(DSlotUi.menuBackground) })
        current = WeakReference(this)
        DSlotLog.i("SecondScreen", "Second screen's host up on display ${display?.displayId}")
    }

    override fun onResume() {
        super.onResume()
        ready?.let { it(); ready = null }
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        super.onDestroy()
    }

    @Deprecated("Back does nothing here: the picture goes with D-Slot.")
    override fun onBackPressed() {}

    companion object {
        private var current: WeakReference<SecondScreenHost>? = null
        private var ready: (() -> Unit)? = null
        private var opening = 0L

        /** The host up on that display, or null. */
        internal fun on(displayId: Int): SecondScreenHost? =
            current?.get()?.takeIf { !it.isFinishing && !it.isDestroyed && it.display?.displayId == displayId }

        /** Opens the host on [displayId]; [onReady] once it is up. */
        internal fun open(activity: Activity, displayId: Int, onReady: () -> Unit) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - opening < 3_000) return
            opening = now
            ready = onReady
            try {
                val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
                activity.startActivity(Intent(activity, SecondScreenHost::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION), options.toBundle())
                DSlotLog.i("SecondScreen", "Second screen's host opening on display $displayId")
            } catch (error: Exception) {
                ready = null
                DSlotLog.e("SecondScreen", "Cannot open the second screen's host", error)
            }
        }

        internal fun close() {
            current?.get()?.finishAndRemoveTask()
            current = null
        }
    }
}
