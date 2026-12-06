package com.krishna.tiledeck.island

import android.app.Notification
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.krishna.tiledeck.essentials.EdgeLightingController
import com.krishna.tiledeck.essentials.EssentialsEngine

/**
 * Lightweight NotificationListenerService for Edge Lighting & Flash Alerts.
 * Dynamic Island was removed in v30 so TileDeck pairs cleanly with Shima.
 */
class TileDeckNotificationListener : NotificationListenerService() {

    private var lastNotifSig: String = ""
    private var lastNotifAtMs: Long = 0L

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui") return
        val notif = sbn.notification ?: return
        if (sbn.isOngoing || (notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notif.extras ?: return
        if (extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0) return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isBlank() && text.isBlank()) return

        val sig = "$pkg|$title|$text"
        val now = System.currentTimeMillis()
        if (sig == lastNotifSig && (now - lastNotifAtMs) < 800L) return
        lastNotifSig = sig
        lastNotifAtMs = now

        EdgeLightingController.triggerPulse(applicationContext, forcePreview = false)
        EssentialsEngine.triggerFlashPulse(applicationContext, forcePreview = false)
    }

    companion object {
        @Volatile var instance: TileDeckNotificationListener? = null

        fun isEnabled(context: Context): Boolean {
            val flat = runCatching {
                Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            }.getOrNull().orEmpty()
            return flat.contains(context.packageName)
        }
    }
}
