package com.krishna.tiledeck.speed

import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.net.TrafficStats
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.krishna.tiledeck.accessibility.TileDeckAccessibilityService
import java.util.Locale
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
 * Native Status-Bar Internet Speed Meter (Zero Notification, Zero Pill Box, Zero Dynamic Island Overlap):
 * - Renders pure transparent-background, click-through native typography directly inside the Android status bar
 *   via TYPE_ACCESSIBILITY_OVERLAY (FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE | LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS).
 * - Default slot sits in the empty Moto G35 5G status-bar gap just left of VoNR/Wi-Fi where notifications never collide.
 * - Zero persistent notification in the shade, zero black pill box.
 */
object SpeedMeterController {

    private const val LEGACY_NOTIF_ID = 24091

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sansBold: Typeface by lazy { Typeface.create("sans-serif-medium", Typeface.BOLD) }

    private var serviceRef: TileDeckAccessibilityService? = null
    private var appContextRef: Context? = null
    private var windowManager: WindowManager? = null

    private var overlayRoot: LinearLayout? = null
    private var lineTop: TextView? = null
    private var lineBottom: TextView? = null
    private var overlayParams: WindowManager.LayoutParams? = null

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
            windowManager = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            cancelAnyLegacyNotification(service)
            if (SpeedMeterPrefs.load(service).enabled) {
                startInternal(service)
            }
        }
    }

    fun detach() {
        mainHandler.post {
            removeOverlay()
            serviceRef = null
            windowManager = null
        }
    }

    fun syncFromPrefs(context: Context) {
        mainHandler.post {
            appContextRef = context.applicationContext
            cancelAnyLegacyNotification(context)
            val cfg = SpeedMeterPrefs.load(context)
            if (cfg.enabled) {
                startInternal(serviceRef ?: context.applicationContext)
            } else {
                stopInternal()
            }
        }
    }

    fun onConfigurationChanged(newConfig: Configuration) {
        mainHandler.post {
            val svc = serviceRef ?: return@post
            val cfg = SpeedMeterPrefs.load(svc)
            if (!cfg.enabled) return@post
            val isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
            overlayRoot?.visibility = if (cfg.hideInLandscape && isLandscape) View.GONE else View.VISIBLE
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

    private fun cancelAnyLegacyNotification(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(LEGACY_NOTIF_ID) }
    }

    private fun startInternal(ctx: Context) {
        val cfg = SpeedMeterPrefs.load(ctx)
        serviceRef?.let { ensureOverlay(it, cfg) }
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
            sampleAndRender(ctx, cfg)
        }
    }

    private fun stopInternal() {
        running = false
        mainHandler.removeCallbacks(tickRunnable)
        removeOverlay()
        latestSnapshot = latestSnapshot.copy(downBps = 0L, upBps = 0L)
    }

    private fun sampleAndRender(ctx: Context, cfg: SpeedMeterConfig) {
        if (!cfg.enabled) {
            stopInternal()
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

        val svc = serviceRef ?: return
        ensureOverlay(svc, cfg)

        val totalBps = downBps + upBps
        val isLandscape = svc.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val hideZero = cfg.hideWhenZero && totalBps < 1024L
        val hideLand = cfg.hideInLandscape && isLandscape
        overlayRoot?.visibility = if (hideZero || hideLand) View.GONE else View.VISIBLE

        when (cfg.displayStyle) {
            "single" -> {
                lineTop?.setTextSize(TypedValue.COMPLEX_UNIT_SP, cfg.textSizeSp.toFloat())
                lineTop?.text = formatCompactSpeed(totalBps)
                lineBottom?.visibility = View.GONE
            }
            "dual" -> {
                val sz = (cfg.textSizeSp - 2).coerceAtLeast(7).toFloat()
                lineTop?.setTextSize(TypedValue.COMPLEX_UNIT_SP, sz)
                lineBottom?.setTextSize(TypedValue.COMPLEX_UNIT_SP, sz)
                lineTop?.text = "D ${formatTinySpeed(downBps)}"
                lineBottom?.text = "U ${formatTinySpeed(upBps)}"
                lineBottom?.visibility = View.VISIBLE
            }
            else -> {
                // Native MIUI / OxygenOS stacked 2-line status bar speed (e.g. "1.4" over "MB/s")
                val (numStr, unitStr) = splitSpeed(totalBps)
                lineTop?.setTextSize(TypedValue.COMPLEX_UNIT_SP, cfg.textSizeSp.toFloat())
                lineBottom?.setTextSize(TypedValue.COMPLEX_UNIT_SP, (cfg.textSizeSp - 3).coerceAtLeast(6).toFloat())
                lineTop?.text = numStr
                lineBottom?.text = unitStr
                lineBottom?.visibility = View.VISIBLE
            }
        }
    }

    private fun ensureOverlay(svc: TileDeckAccessibilityService, cfg: SpeedMeterConfig) {
        val wm = windowManager ?: return
        val grav = if (cfg.slotPreset == "right_native") {
            Gravity.TOP or Gravity.END
        } else {
            Gravity.TOP or Gravity.START
        }
        val xPx = dp(svc, cfg.offsetXDp)
        val yPx = dp(svc, cfg.offsetYDp)

        if (overlayRoot == null) {
            val topTv = TextView(svc).apply {
                setTextColor(Color.WHITE)
                typeface = sansBold
                includeFontPadding = false
                setLineSpacing(0f, 0.88f)
                gravity = Gravity.CENTER
                setShadowLayer(2.2f, 0f, 0.8f, Color.parseColor("#B0000000"))
                text = "0"
            }
            val botTv = TextView(svc).apply {
                setTextColor(Color.parseColor("#E6FFFFFF"))
                typeface = sansBold
                includeFontPadding = false
                setLineSpacing(0f, 0.85f)
                gravity = Gravity.CENTER
                setShadowLayer(2.2f, 0f, 0.8f, Color.parseColor("#B0000000"))
                text = "KB/s"
            }
            val col = LinearLayout(svc).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setBackgroundColor(Color.TRANSPARENT)
                addView(topTv)
                addView(botTv)
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = grav
                x = xPx
                y = yPx
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            overlayRoot = col
            lineTop = topTv
            lineBottom = botTv
            overlayParams = lp
            runCatching { wm.addView(col, lp) }
        } else {
            val lp = overlayParams ?: return
            if (lp.gravity != grav || lp.x != xPx || lp.y != yPx) {
                lp.gravity = grav
                lp.x = xPx
                lp.y = yPx
                runCatching { wm.updateViewLayout(overlayRoot, lp) }
            }
        }
    }

    private fun removeOverlay() {
        val wm = windowManager
        if (wm != null) {
            overlayRoot?.let { runCatching { wm.removeViewImmediate(it) } }
        }
        overlayRoot = null
        lineTop = null
        lineBottom = null
        overlayParams = null
    }

    private fun splitSpeed(bps: Long): Pair<String, String> {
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

    private fun formatTinySpeed(bps: Long): String {
        val kb = bps / 1024.0
        return when {
            kb >= 1024.0 -> String.format(Locale.US, "%.1fM", kb / 1024.0)
            kb >= 1.0 -> String.format(Locale.US, "%.0fK", kb)
            else -> "0K"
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
