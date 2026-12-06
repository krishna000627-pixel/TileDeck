package com.krishna.tiledeck.island

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.krishna.tiledeck.essentials.EdgeLightingController
import com.krishna.tiledeck.essentials.EssentialsEngine

data class IslandMediaState(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val artist: String,
    val isPlaying: Boolean,
    val art: Bitmap?,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
)

data class IslandNotifState(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val contentIntent: PendingIntent?,
    val senderIcon: Bitmap? = null,
    val accentColor: Int = 0,
    val timestampMs: Long = System.currentTimeMillis()
)

class TileDeckNotificationListener : NotificationListenerService() {

    private var sessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null
    private var lastNotifSig: String = ""
    private var lastNotifAtMs: Long = 0L

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = publishMediaState()
        override fun onMetadataChanged(metadata: MediaMetadata?) = publishMediaState()
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        bindBestController(list.orEmpty())
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        runCatching {
            val sm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            sessionManager = sm
            val cn = ComponentName(this, TileDeckNotificationListener::class.java)
            sm.addOnActiveSessionsChangedListener(sessionsListener, cn)
            bindBestController(sm.getActiveSessions(cn))
        }
    }

    override fun onListenerDisconnected() {
        cleanupSessions()
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        cleanupSessions()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun cleanupSessions() {
        runCatching { activeController?.unregisterCallback(controllerCallback) }
        activeController = null
        runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener) }
    }

    private fun bindBestController(controllers: List<MediaController>) {
        runCatching { activeController?.unregisterCallback(controllerCallback) }
        val chosen = controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers.firstOrNull()
        activeController = chosen
        chosen?.registerCallback(controllerCallback)
        publishMediaState()
    }

    private fun publishMediaState() {
        val c = activeController
        if (c == null) {
            currentMedia = null
            DynamicIslandController.onMediaUpdated(null)
            return
        }
        val meta = c.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        val art = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val duration = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val pos = c.playbackState?.position ?: 0L
        val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
        if (title.isBlank() && !playing) {
            currentMedia = null
            DynamicIslandController.onMediaUpdated(null)
            return
        }
        val pkg = c.packageName ?: ""
        val appLbl = resolveAppName(pkg)
        val state = IslandMediaState(
            packageName = pkg,
            appLabel = appLbl,
            title = title.ifBlank { "Playing Media" },
            artist = artist.ifBlank { appLbl },
            isPlaying = playing,
            art = art,
            positionMs = pos.coerceAtLeast(0L),
            durationMs = duration.coerceAtLeast(0L)
        )
        currentMedia = state
        DynamicIslandController.onMediaUpdated(state)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui") return
        val notif = sbn.notification ?: return
        if (sbn.isOngoing || (notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notif.extras ?: return
        // Skip silent download progress spam
        if (extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0) return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val shortText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
        val body = when {
            bigText.isNotBlank() -> bigText
            shortText.isNotBlank() -> shortText
            subText.isNotBlank() -> subText
            else -> ""
        }
        if (title.isBlank() && body.isBlank()) return

        // Deduplicate rapid re-posts of the exact same notification within 800ms
        val sig = "$pkg|$title|$body"
        val now = System.currentTimeMillis()
        if (sig == lastNotifSig && (now - lastNotifAtMs) < 800L) return
        lastNotifSig = sig
        lastNotifAtMs = now

        val senderBmp = extractLargeIconBitmap(notif)
        val appName = resolveAppName(pkg)

        val item = IslandNotifState(
            packageName = pkg,
            appLabel = appName,
            title = title.ifBlank { appName },
            text = body.ifBlank { "New message" },
            contentIntent = notif.contentIntent,
            senderIcon = senderBmp,
            accentColor = notif.color
        )
        DynamicIslandController.onNotificationPosted(item)
        EdgeLightingController.triggerPulse(applicationContext, forcePreview = false)
        EssentialsEngine.triggerFlashPulse(applicationContext, forcePreview = false)
    }

    private fun extractLargeIconBitmap(notif: Notification): Bitmap? {
        return runCatching {
            val icon: Icon? = notif.getLargeIcon()
            val d = icon?.loadDrawable(this) ?: return null
            val size = 96
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            d.setBounds(0, 0, size, size)
            d.draw(canvas)
            bmp
        }.getOrNull()
    }

    private fun resolveAppName(pkg: String): String {
        if (pkg.isBlank()) return "App"
        return runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrElse { pkg.substringAfterLast('.') }
    }

    fun togglePlayPause() {
        val c = activeController ?: return
        runCatching {
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) {
                c.transportControls.pause()
            } else {
                c.transportControls.play()
            }
        }
    }

    fun skipNext() {
        runCatching { activeController?.transportControls?.skipToNext() }
    }

    fun skipPrev() {
        runCatching { activeController?.transportControls?.skipToPrevious() }
    }

    fun openActivePlayer(context: Context) {
        val pkg = activeController?.packageName ?: currentMedia?.packageName ?: return
        runCatching {
            val i = context.packageManager.getLaunchIntentForPackage(pkg) ?: return
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
        }
    }

    companion object {
        @Volatile var instance: TileDeckNotificationListener? = null
        @Volatile var currentMedia: IslandMediaState? = null

        fun isEnabled(context: Context): Boolean {
            val flat = runCatching {
                Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            }.getOrNull().orEmpty()
            return flat.contains(context.packageName)
        }
    }
}
