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
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.net.TrafficStats
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.krishna.tiledeck.MainActivity
import com.krishna.tiledeck.accessibility.TileDeckAccessibilityService
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class SpeedSnapshot(
    val downBps: Long = 0L,
    val upBps: Long = 0L,
    val peakDownBps: Long = 0L,
    val todayRxBytes: Long = 0L,
    val todayTxBytes: Long = 0L,
    val historyDownKbps: List<Float> = emptyList()
)

/**
 * Live Internet Speed Meter Engine (completely separate from Dynamic Island):
 * - Mode 1: Status Bar live speed icon (stacked number + KB/s or MB/s bitmap via silent ongoing Notification)
 * - Mode 2: Independent draggable floating mini pill via TYPE_ACCESSIBILITY_OVERLAY (zero draw-over-apps permission)
 * - 1-second TrafficStats sampling + today's data counter + 30-sample sparkline history
 */
object SpeedMeterController {

    private const val CHANNEL_ID = "tiledeck_net_speed_v24"
    private const val NOTIF_ID = 24091

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sansBold: Typeface by lazy { Typeface.create("sans-serif-condensed", Typeface.BOLD) }
    private val monoBold: Typeface by lazy { Typeface.create("monospace", Typeface.BOLD) }

    private var serviceRef: TileDeckAccessibilityService? = null
    private var appContextRef: Context? = null
    private var windowManager: WindowManager? = null

    // Independent floating mini pill (NOT connected to Dynamic Island)
    private var pillRoot: LinearLayout? = null
    private var pillText: TextView? = null
    private var pillParams: WindowManager.LayoutParams? = null

    private var running = false
    private var lastRxBytes = -1L
    private var lastTxBytes = -1L
    private var lastSampleMs = 0L
    private var peakDownBps = 0L
    private val history = ArrayDeque<Float>(32)

    // Drag tracking for floating mini pill
    private var dragStartRawX = 0f
    private var dragStartRawY = 0f
    private var dragStartParamX = 0
    private var dragStartParamY = 0
    private var movedDuringDrag = false

    @Volatile
    var latestSnapshot: SpeedSnapshot = SpeedSnapshot()
        private set

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val ctx = serviceRef ?: appContextRef ?: return
            sampleAndRender(ctx)
            mainHandler.postDelayed(this, 1000L)
        }
    }

    fun attach(service: TileDeckAccessibilityService) {
        mainHandler.post {
            serviceRef = service
            appContextRef = service.applicationContext
            windowManager = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (SpeedMeterPrefs.load(service).enabled) {
                startInternal(service)
            }
        }
    }

    fun detach() {
        mainHandler.post {
            removeFloatingPill()
            serviceRef = null
            windowManager = null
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

    fun onConfigurationChanged(newConfig: Configuration) {
        mainHandler.post {
            val ctx = serviceRef ?: return@post
            val cfg = SpeedMeterPrefs.load(ctx)
            if (!cfg.enabled || !cfg.floatingPill) return@post
            val isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
            pillRoot?.visibility = if (cfg.hideInLandscape && isLandscape) View.GONE else View.VISIBLE
        }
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
        ensureNotificationChannel(ctx)
        val cfg = SpeedMeterPrefs.load(ctx)
        if (!cfg.statusBarIcon) {
            cancelStatusNotification(ctx)
        }
        val svc = serviceRef
        if (svc != null && cfg.floatingPill) {
            ensureFloatingPill(svc, cfg)
        } else {
            removeFloatingPill()
        }

        if (!running) {
            running = true
            lastRxBytes = TrafficStats.getTotalRxBytes()
            lastTxBytes = TrafficStats.getTotalTxBytes()
            lastSampleMs = System.currentTimeMillis()
            val (todayRx, todayTx) = SpeedMeterPrefs.getTodayBytes(ctx)
            latestSnapshot = latestSnapshot.copy(todayRxBytes = todayRx, todayTxBytes = todayTx)
            mainHandler.removeCallbacks(tickRunnable)
            mainHandler.post(tickRunnable)
        }
    }

    private fun stopInternal(ctx: Context) {
        running = false
        mainHandler.removeCallbacks(tickRunnable)
        removeFloatingPill()
        cancelStatusNotification(ctx)
        latestSnapshot = latestSnapshot.copy(downBps = 0L, upBps = 0L)
    }

    private fun sampleAndRender(ctx: Context) {
        val cfg = SpeedMeterPrefs.load(ctx)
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

        // 1. Update Status Bar Notification Icon (if enabled)
        if (cfg.statusBarIcon) {
            updateStatusNotification(ctx, downBps, upBps, todayRx, todayTx)
        } else {
            cancelStatusNotification(ctx)
        }

        // 2. Update Independent Floating Mini Pill (if enabled and Accessibility attached)
        val svc = serviceRef
        if (svc != null && cfg.floatingPill) {
            ensureFloatingPill(svc, cfg)
            val isLandscape = svc.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val hideZero = cfg.hideWhenZero && totalBps < 1024L
            val hideLand = cfg.hideInLandscape && isLandscape
            pillRoot?.visibility = if (hideZero || hideLand) View.GONE else View.VISIBLE
            pillText?.text = if (cfg.showUpDown) {
                "D ${formatCompactSpeed(downBps)}  |  U ${formatCompactSpeed(upBps)}"
            } else {
                formatCompactSpeed(totalBps)
            }
        } else {
            removeFloatingPill()
        }
    }

    private fun ensureFloatingPill(svc: TileDeckAccessibilityService, cfg: SpeedMeterConfig) {
        val wm = windowManager ?: return
        val (grav, posX, posY) = computePillPlacement(svc, cfg)

        if (pillRoot == null) {
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.parseColor("#EB06090F"))
                setStroke(dp(svc, 1), Color.parseColor("#FF1E293B"))
                cornerRadius = dp(svc, 14).toFloat()
            }
            val tv = TextView(svc).apply {
                setTextColor(Color.parseColor("#FF34D399"))
                textSize = 10.5f
                typeface = monoBold
                text = "0 KB/s"
                maxLines = 1
            }
            val container = LinearLayout(svc).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = bg
                elevation = dp(svc, 8).toFloat()
                setPadding(dp(svc, 9), dp(svc, 4), dp(svc, 9), dp(svc, 4))
                addView(tv)
                setOnTouchListener { _, ev ->
                    val lp = pillParams ?: return@setOnTouchListener false
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            dragStartRawX = ev.rawX
                            dragStartRawY = ev.rawY
                            dragStartParamX = lp.x
                            dragStartParamY = lp.y
                            movedDuringDrag = false
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (ev.rawX - dragStartRawX).roundToInt()
                            val dy = (ev.rawY - dragStartRawY).roundToInt()
                            if (abs(dx) > 6 || abs(dy) > 6) {
                                movedDuringDrag = true
                                val xSign = if ((lp.gravity and Gravity.END) == Gravity.END) -1 else 1
                                val ySign = if ((lp.gravity and Gravity.BOTTOM) == Gravity.BOTTOM) -1 else 1
                                lp.x = (dragStartParamX + dx * xSign).coerceAtLeast(0)
                                lp.y = (dragStartParamY + dy * ySign).coerceAtLeast(0)
                                runCatching { wm.updateViewLayout(this, lp) }
                            }
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (movedDuringDrag) {
                                val density = svc.resources.displayMetrics.density
                                // Convert to TOP|START coordinates so custom drag position persists cleanly
                                val loc = IntArray(2)
                                getLocationOnScreen(loc)
                                val xDp = (loc[0] / density).roundToInt().coerceAtLeast(0)
                                val yDp = (loc[1] / density).roundToInt().coerceAtLeast(0)
                                SpeedMeterPrefs.setCustomXYDp(svc, xDp, yDp)
                                lp.gravity = Gravity.TOP or Gravity.START
                                lp.x = dp(svc, xDp)
                                lp.y = dp(svc, yDp)
                                runCatching { wm.updateViewLayout(this, lp) }
                            } else {
                                // Tap pill opens TileDeck Speed Meter screen
                                runCatching {
                                    val i = Intent(Intent.ACTION_VIEW, Uri.parse("tiledeck://speed"), svc, MainActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    svc.startActivity(i)
                                }
                            }
                            true
                        }
                        else -> false
                    }
                }
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = grav
                x = posX
                y = posY
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            pillRoot = container
            pillText = tv
            pillParams = lp
            runCatching { wm.addView(container, lp) }
        } else {
            val lp = pillParams ?: return
            if (lp.gravity != grav || lp.x != posX || lp.y != posY) {
                lp.gravity = grav
                lp.x = posX
                lp.y = posY
                runCatching { wm.updateViewLayout(pillRoot, lp) }
            }
        }
    }

    private fun computePillPlacement(ctx: Context, cfg: SpeedMeterConfig): Triple<Int, Int, Int> {
        return when (cfg.pillPosition) {
            "top_right" -> Triple(Gravity.TOP or Gravity.END, dp(ctx, 10), dp(ctx, 44))
            "bottom_right" -> Triple(Gravity.BOTTOM or Gravity.END, dp(ctx, 12), dp(ctx, 88))
            "custom" -> Triple(Gravity.TOP or Gravity.START, dp(ctx, cfg.customXDp), dp(ctx, cfg.customYDp))
            else -> Triple(Gravity.TOP or Gravity.START, dp(ctx, 10), dp(ctx, 44))
        }
    }

    private fun removeFloatingPill() {
        val wm = windowManager
        if (wm != null) {
            pillRoot?.let { runCatching { wm.removeViewImmediate(it) } }
        }
        pillRoot = null
        pillText = null
        pillParams = null
    }

    private fun ensureNotificationChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Live Internet Speed Meter",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows real-time download and upload speed in the status bar"
                    setShowBadge(false)
                    enableVibration(false)
                    enableLights(false)
                    setSound(null, null)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun updateStatusNotification(ctx: Context, downBps: Long, upBps: Long, todayRx: Long, todayTx: Long) {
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
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(
            ctx,
            24091,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(ctx, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(ctx)
        }

        val notif = builder
            .setSmallIcon(Icon.createWithBitmap(iconBmp))
            .setContentTitle("Speed: ${formatCompactSpeed(totalBps)}")
            .setContentText("Down: ${formatCompactSpeed(downBps)}  |  Up: ${formatCompactSpeed(upBps)}  |  Today: ${formatBytes(todayRx + todayTx)}")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(pi)
            .build()

        runCatching { nm.notify(NOTIF_ID, notif) }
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

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()
}
