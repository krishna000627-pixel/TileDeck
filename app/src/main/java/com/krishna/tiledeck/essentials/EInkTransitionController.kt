package com.krishna.tiledeck.essentials

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import com.krishna.tiledeck.accessibility.TileDeckAccessibilityService

/**
 * Full-screen edge-to-edge E-Ink veil transition (Accessibility overlay only).
 * Covers the entire physical display including camera cutout, status bar, and navigation bar
 * while smoothly flipping E-Ink Mode or Warm E-Ink at peak veil opacity.
 */
object EInkTransitionController {

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var serviceRef: TileDeckAccessibilityService? = null
    private var overlayView: View? = null
    private var activeAnim: ValueAnimator? = null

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
                // Deep charcoal ink veil entering E-Ink; warm paper tint returning to Color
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

            val fadeIn = ValueAnimator.ofFloat(0f, 0.94f).apply {
                duration = 200L
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { veil.alpha = it.animatedValue as Float }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        runCatching { onMidpoint() }
                        mainHandler.postDelayed({
                            val fadeOut = ValueAnimator.ofFloat(0.94f, 0f).apply {
                                duration = 260L
                                interpolator = AccelerateDecelerateInterpolator()
                                addUpdateListener { veil.alpha = it.animatedValue as Float }
                                addListener(object : AnimatorListenerAdapter() {
                                    override fun onAnimationEnd(a: Animator) = cleanupNow()
                                    override fun onAnimationCancel(a: Animator) = cleanupNow()
                                })
                            }
                            activeAnim = fadeOut
                            fadeOut.start()
                        }, 45L)
                    }
                })
            }
            activeAnim = fadeIn
            fadeIn.start()
        }
    }

    private fun cleanupNow() {
        runCatching { activeAnim?.cancel() }
        activeAnim = null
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
