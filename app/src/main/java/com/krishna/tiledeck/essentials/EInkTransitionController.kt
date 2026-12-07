package com.krishna.tiledeck.essentials

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.krishna.tiledeck.accessibility.TileDeckAccessibilityService

/**
 * Full-screen edge-to-edge E-Ink veil transition (Accessibility overlay only).
 * Uses an uptimeMillis frame loop (completely immune to 0x animation scale)
 * with a hard 550ms failsafe so the screen can NEVER stay stuck dimmed.
 */
object EInkTransitionController {

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var serviceRef: TileDeckAccessibilityService? = null
    private var overlayView: View? = null
    private var frameRunnable: Runnable? = null
    private var failsafeRunnable: Runnable? = null

    fun attach(service: TileDeckAccessibilityService) {
        serviceRef = service
    }

    fun detach() {
        mainHandler.post {
            cleanupNow()
            serviceRef = null
        }
    }

    fun runFullScreenTransition(enteringEInk: Boolean, onMidpoint: () -> Unit) {
        val svc = serviceRef
        if (svc == null) {
            onMidpoint()
            return
        }
        mainHandler.post {
            val currentSvc = serviceRef
            if (currentSvc == null) {
                onMidpoint()
                return@post
            }
            cleanupNow()
            val wm = currentSvc.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (wm == null) {
                onMidpoint()
                return@post
            }

            val veil = View(currentSvc).apply {
                setBackgroundColor(if (enteringEInk) Color.parseColor("#111317") else Color.parseColor("#ECE8DF"))
                alpha = 0f
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    fitInsetsTypes = 0
                }
            }

            val added = runCatching { wm.addView(veil, params) }.isSuccess
            if (!added) {
                onMidpoint()
                return@post
            }
            overlayView = veil

            val startMs = SystemClock.uptimeMillis()
            val fadeInMs = 150L
            val holdMs = 30L
            val fadeOutMs = 220L
            val totalMs = fadeInMs + holdMs + fadeOutMs
            var midpointFired = false

            val tick = object : Runnable {
                override fun run() {
                    if (overlayView !== veil) return
                    val elapsed = SystemClock.uptimeMillis() - startMs
                    when {
                        elapsed < fadeInMs -> {
                            val t = elapsed.toFloat() / fadeInMs.toFloat()
                            veil.alpha = (t * 0.88f).coerceIn(0f, 0.88f)
                            mainHandler.postDelayed(this, 16L)
                        }
                        elapsed < fadeInMs + holdMs -> {
                            veil.alpha = 0.88f
                            if (!midpointFired) {
                                midpointFired = true
                                runCatching { onMidpoint() }
                            }
                            mainHandler.postDelayed(this, 16L)
                        }
                        elapsed < totalMs -> {
                            if (!midpointFired) {
                                midpointFired = true
                                runCatching { onMidpoint() }
                            }
                            val t = (elapsed - fadeInMs - holdMs).toFloat() / fadeOutMs.toFloat()
                            veil.alpha = ((1f - t) * 0.88f).coerceIn(0f, 0.88f)
                            mainHandler.postDelayed(this, 16L)
                        }
                        else -> {
                            if (!midpointFired) {
                                midpointFired = true
                                runCatching { onMidpoint() }
                            }
                            cleanupNow()
                        }
                    }
                }
            }
            frameRunnable = tick
            mainHandler.post(tick)

            // Hard 550ms failsafe: guarantees the veil is ALWAYS removed
            val guard = Runnable {
                if (!midpointFired) {
                    midpointFired = true
                    runCatching { onMidpoint() }
                }
                cleanupNow()
            }
            failsafeRunnable = guard
            mainHandler.postDelayed(guard, 550L)
        }
    }

    private fun cleanupNow() {
        frameRunnable?.let { mainHandler.removeCallbacks(it) }
        frameRunnable = null
        failsafeRunnable?.let { mainHandler.removeCallbacks(it) }
        failsafeRunnable = null
        val v = overlayView
        overlayView = null
        val svc = serviceRef
        if (v != null && svc != null) {
            runCatching {
                val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                wm.removeViewImmediate(v)
            }
        }
    }
}
