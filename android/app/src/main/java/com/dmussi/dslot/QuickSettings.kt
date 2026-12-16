package com.dmussi.dslot

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings

/**
 * Quick Settings (main menu, Diego 2026-12-16 after Cocoon's quick
 * toggles): Wi-Fi, Bluetooth, Do Not Disturb, brightness and volume in one
 * window. Android lets apps turn Wi-Fi and Bluetooth on or off only through
 * its own panels, so those rows open them; Do Not Disturb and brightness
 * change here once Android has given D-Slot leave (asked the first time).
 */
internal object QuickSettings {
    private val BRIGHTNESS = listOf(5, 15, 30, 45, 60, 75, 90, 100)

    fun open(activity: Activity, onClose: () -> Unit) {
        val dialog = DSlotModalDialog(activity, "QUICK SETTINGS", "", onDismiss = onClose)
        fun go(intent: Intent) = runCatching { activity.startActivity(intent) }
            .onFailure { DSlotLog.w("QuickSettings", "Cannot open ${intent.action}", it) }

        dialog.addButton("WI-FI") { go(Intent(Settings.Panel.ACTION_WIFI)) }
        dialog.addButton("BLUETOOTH") { go(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }

        val notes = activity.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val quiet = notes.currentInterruptionFilter.let {
            it == NotificationManager.INTERRUPTION_FILTER_PRIORITY || it == NotificationManager.INTERRUPTION_FILTER_NONE ||
                it == NotificationManager.INTERRUPTION_FILTER_ALARMS
        }
        dialog.addChoice("DO NOT DISTURB", listOf("OFF", "ON"), if (quiet) 1 else 0) { on ->
            if (!notes.isNotificationPolicyAccessGranted) {
                go(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                return@addChoice
            }
            notes.setInterruptionFilter(if (on == 1) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                else NotificationManager.INTERRUPTION_FILTER_ALL)
        }

        val resolver = activity.contentResolver
        val now = try { Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS) } catch (_: Exception) { 128 }
        val percent = now * 100 / 255
        val at = BRIGHTNESS.indices.minByOrNull { Math.abs(BRIGHTNESS[it] - percent) } ?: 3
        dialog.addChoice("BRIGHTNESS", BRIGHTNESS.map { "$it%" }, at) { step ->
            if (!Settings.System.canWrite(activity)) {
                go(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${activity.packageName}")))
                return@addChoice
            }
            try {
                Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, BRIGHTNESS[step] * 255 / 100)
            } catch (error: Exception) {
                DSlotLog.w("QuickSettings", "Cannot set the brightness", error)
            }
        }

        val audio = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val steps = (0..10).map { it * 10 }
        val volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
        dialog.addChoice("VOLUME", steps.map { "$it%" }, steps.indices.minByOrNull { Math.abs(steps[it] - volume) } ?: 5) { step ->
            try { audio.setStreamVolume(AudioManager.STREAM_MUSIC, steps[step] * max / 100, 0) }
            catch (error: Exception) { DSlotLog.w("QuickSettings", "Cannot set the volume", error) }
        }

        dialog.addButton("INTERNET") { go(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)) }
        dialog.addButton("DONE") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }
}
