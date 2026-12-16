package com.dmussi.dslot

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Android's notifications for Quick Settings (QuickPanel, Diego 2026-12-16
 * after Cocoon's status panel), once the player gives D-Slot notification
 * access: the ones on show now, newest first, opened or cleared from the
 * panel. Nothing is kept or sent anywhere.
 */
class DSlotNotifications : NotificationListenerService() {
    data class Note(val key: String, val pkg: String, val app: String, val title: String, val text: String,
                    val time: Long, val clearable: Boolean, val open: android.app.PendingIntent?)

    override fun onListenerConnected() { live = this; changed() }
    override fun onListenerDisconnected() { if (live === this) live = null; changed() }
    override fun onNotificationPosted(sbn: StatusBarNotification?) = changed()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = changed()

    companion object {
        @Volatile private var live: DSlotNotifications? = null
        /** The panel's: called on any change. */
        @Volatile var listener: (() -> Unit)? = null

        private fun changed() { listener?.invoke() }

        fun allowed(context: Context): Boolean {
            val mine = ComponentName(context, DSlotNotifications::class.java).flattenToString()
            return Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                ?.split(':')?.any { it == mine } == true
        }

        fun notes(context: Context): List<Note> {
            val service = live ?: return emptyList()
            val pm = context.packageManager
            return runCatching { service.activeNotifications.toList() }.getOrDefault(emptyList())
                .filter { it.packageName != context.packageName && !it.isOngoing }
                .filter { (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 }
                .mapNotNull { sbn ->
                    val extras = sbn.notification.extras
                    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                    val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                        ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
                    if (title.isBlank() && text.isBlank()) return@mapNotNull null
                    val app = runCatching {
                        pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString()
                    }.getOrDefault(sbn.packageName)
                    Note(sbn.key, sbn.packageName, app, title, text, sbn.postTime, sbn.isClearable, sbn.notification.contentIntent)
                }
                .sortedByDescending { it.time }
        }

        fun clear(key: String) { runCatching { live?.cancelNotification(key) } }
    }
}
