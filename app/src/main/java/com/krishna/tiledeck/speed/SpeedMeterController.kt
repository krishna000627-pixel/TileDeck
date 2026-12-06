package com.krishna.tiledeck.speed

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.TrafficStats
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.krishna.tiledeck.MainActivity
import com.krishna.tiledeck.accessibility.TileDeckAccessibilityService
import java.util.Locale

data class SpeedSnapshot(
    val downBps: Long = 0L,
    val upBps: Long = 0L,
    val peakDownBps: Long = 0L,
    val todayRxBytes: Long = 0L,
    val todayTxBytes: Long = 0L,
    val historyDownKbps: List<Float> = emptyList()
)

/**
 * Prioritized Status Bar Live Internet Speed Meter (No mini pill, completely separate from Dynamic Island):
 * - High-Priority Silent Channel (IMPORTANCE_DEFAULT with null sound / zero vibration + sortKey "0000")
 *   so Android SystemUI pins the live KB/s / MB/s icon at the FRONT of the status bar instead of hiding it.
 * - Crisp stacked monochrome bitmap icon + live Download/Upload/Today shade card.
 */
object SpeedMeterController {

    private const val CHANNEL_PRIORITY_ID = "tiledeck_net_speed_priority_v26"
    private const val CHANNEL_LOW_ID = "tiledeck_net_speed_low_v26"
    private const val NOTIF_ID = 24091

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sansBold: Typeface by lazy { Typeface.create("sans-serif-condensed", Typeface.BOLD) }

    private var serviceRef: TileDeckAccessibilityService? = null
    private var appContextRef: Context? = null

    private var running = false
    private var lastRxBytes = -1L
    private var lastTxBytes = -1L
    private var lastSampleMs = 0L
    private var peakDownBps = 0L
    private val history = ArrayDeque<Float>(32)

    @Volatile
    var latestSnapshot: SpeedSnapshot = SpeedSnapshot()
        private set

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val ctx = serviceRef ?: appContextRef ?: return
            val cfg = SpeedMeterPrefs.load(ctx)
            sampleAndRender(ctx, cfg)
            mainHandler.postDelayed(this, cfg.intervalMs)
        }
    }

    fun attach(service: TileDeckAccessibilityService) {
        mainHandler.post {
            serviceRef = service
            appContextRef = service.applicationContext
            if (SpeedMeterPrefs.load(service).enabled) {
                startInternal(service)
            }
        }
    }

    fun detach() {
        mainHandler.post {
            serviceRef = null
        }
    }

    fun syncFromPrefs(context: Context) {
        mainHandler.post {
            appContextRef = context.applicationContext
            val cfg = SpeedMeterPrefs.load(context)
            if (cfg.enabled) {
                startInternal(serviceRef ?: context.applicationContext)
            } else {
                stopInternal(context.applicationContext)
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun onConfigurationChanged(newConfig: Configuration) {
        // Status bar notification icon handles orientation natively
    }

    fun resetPeakAndToday(context: Context) {
        mainHandler.post {
            peakDownBps = 0L
            history.clear()
            SpeedMeterPrefs.resetTodayBytes(context)
            latestSnapshot = latestSnapshot.copy(
                peakDownBps = 0L,
                todayRxBytes = 0L,
                todayTxBytes = 0L,
                historyDownKbps = emptyList()
            )
        }
    }

    private fun startInternal(ctx: Context) {
        ensureNotificationChannels(ctx)
        if (!running) {
            running = true
            lastRxBytes = TrafficStats.getTotalRxBytes()
            lastTxBytes = TrafficStats.getTotalTxBytes()
            lastSampleMs = System.currentTimeMillis()
            val (todayRx, todayTx) = SpeedMeterPrefs.getTodayBytes(ctx)
            latestSnapshot = latestSnapshot.copy(todayRxBytes = todayRx, todayTxBytes = todayTx)
            mainHandler.removeCallbacks(tickRunnable)
            mainHandler.post(tickRunnable)
        } else {
            // Immediately apply updated priority/channel settings
            sampleAndRender(ctx, SpeedMeterPrefs.load(ctx))
        }
    }

    private fun stopInternal(ctx: Context) {
        running = false
        mainHandler.removeCallbacks(tickRunnable)
        cancelStatusNotification(ctx)
        latestSnapshot = latestSnapshot.copy(downBps = 0L, upBps = 0L)
    }

    private fun sampleAndRender(ctx: Context, cfg: SpeedMeterConfig) {
        if (!cfg.enabled) {
            stopInternal(ctx)
            return
        }

        val now = System.currentTimeMillis()
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()

        var downBps = 0L
        var upBps = 0L
        var rxDelta = 0L
        var txDelta = 0L

        if (lastRxBytes >= 0L && rx >= lastRxBytes && tx >= lastTxBytes && lastSampleMs > 0L) {
            val dtMs = (now - lastSampleMs).coerceAtLeast(250L)
            rxDelta = rx - lastRxBytes
            txDelta = tx - lastTxBytes
            downBps = (rxDelta * 1000L) / dtMs
            upBps = (txDelta * 1000L) / dtMs
        }
        lastRxBytes = rx
        lastTxBytes = tx
        lastSampleMs = now

        if (downBps > peakDownBps) peakDownBps = downBps
        val (todayRx, todayTx) = if (rxDelta > 0L || txDelta > 0L) {
            SpeedMeterPrefs.addTodayBytes(ctx, rxDelta, txDelta)
        } else {
            SpeedMeterPrefs.getTodayBytes(ctx)
        }

        if (history.size >= 30) history.removeFirst()
        history.addLast((downBps / 1024f).coerceAtLeast(0f))

        latestSnapshot = SpeedSnapshot(
            downBps = downBps,
            upBps = upBps,
            peakDownBps = peakDownBps,
            todayRxBytes = todayRx,
            todayTxBytes = todayTx,
            historyDownKbps = history.toList()
        )

        val totalBps = downBps + upBps
        if (cfg.hideWhenZero && totalBps < 1024L) {
            cancelStatusNotification(ctx)
        } else {
            updateStatusNotification(ctx, cfg, downBps, upBps, todayRx, todayTx)
        }
    }

    private fun ensureNotificationChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_PRIORITY_ID) == null) {
                val priorityCh = NotificationChannel(
                    CHANNEL_PRIORITY_ID,
                    "Net Speed Meter (Priority Status Bar)",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Pins live KB/s and MB/s speed at the front of the status bar silently"
                    setShowBadge(false)
                    enableVibration(false)
                    enableLights(false)
                    setSound(null, null)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
                nm.createNotificationChannel(priorityCh)
            }
            if (nm.getNotificationChannel(CHANNEL_LOW_ID) == null) {
                val lowCh = NotificationChannel(
                    CHANNEL_LOW_ID,
                    "Net Speed Meter (Minimal)",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows live internet speed in the silent notification section"
                    setShowBadge(false)
                    enableVibration(false)
                    enableLights(false)
                    setSound(null, null)
                }
                nm.createNotificationChannel(lowCh)
            }
        }
    }

    private fun updateStatusNotification(
        ctx: Context,
        cfg: SpeedMeterConfig,
        downBps: Long,
        upBps: Long,
        todayRx: Long,
        todayTx: Long
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return
            }
        }
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val totalBps = downBps + upBps
        val (numStr, unitStr) = splitSpeedForIcon(totalBps)
        val iconBmp = renderStatusBarSpeedBitmap(numStr, unitStr)

        val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse("tiledeck://speed"), ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_SINGLE_TOP)
        val pi = PendingIntent.getActivity(
            ctx,
            24091,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val channelId = if (cfg.highPriorityStatusBar) CHANNEL_PRIORITY_ID else CHANNEL_LOW_ID
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(ctx, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(ctx)
        }

        val detailText = if (cfg.showUpDown) {
            "Down: ${formatCompactSpeed(downBps)}  |  Up: ${formatCompactSpeed(upBps)}  |  Today: ${formatBytes(todayRx + todayTx)}"
        } else {
            "Peak: ${formatCompactSpeed(peakDownBps)}  |  Today: ${formatBytes(todayRx + todayTx)}"
        }

        builder
            .setSmallIcon(Icon.createWithBitmap(iconBmp))
            .setContentTitle("Speed: ${formatCompactSpeed(totalBps)}")
            .setContentText(detailText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .setSortKey("0000")
            .setVisibility(if (cfg.showOnLockScreen) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_SECRET)
            .setContentIntent(pi)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }

        runCatching { nm.notify(NOTIF_ID, builder.build()) }
    }

    private fun cancelStatusNotification(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(NOTIF_ID) }
    }

    private fun renderStatusBarSpeedBitmap(number: String, unit: String): Bitmap {
        val size = 72
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = sansBold
            textSize = if (number.length >= 4) 30f else if (number.length == 3) 36f else 42f
        }
        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = sansBold
            textSize = 22f
        }

        canvas.drawText(number, size / 2f, 40f, numPaint)
        canvas.drawText(unit, size / 2f, 66f, unitPaint)
        return bmp
    }

    private fun splitSpeedForIcon(bps: Long): Pair<String, String> {
        val kb = bps / 1024.0
        return when {
            kb >= 1024.0 -> {
                val mb = kb / 1024.0
                val n = if (mb >= 100.0) String.format(Locale.US, "%.0f", mb) else String.format(Locale.US, "%.1f", mb)
                n to "MB/s"
            }
            kb >= 1.0 -> String.format(Locale.US, "%.0f", kb) to "KB/s"
            else -> "0" to "KB/s"
        }
    }

    fun formatCompactSpeed(bps: Long): String {
        val kb = bps / 1024.0
        return when {
            kb >= 1024.0 -> String.format(Locale.US, "%.1f MB/s", kb / 1024.0)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB/s", kb)
            else -> "0 KB/s"
        }
    }

    fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return when {
            mb >= 1024.0 -> String.format(Locale.US, "%.2f GB", mb / 1024.0)
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            else -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        }
    }
}
