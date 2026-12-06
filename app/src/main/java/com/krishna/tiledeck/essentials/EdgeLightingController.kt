package com.krishna.tiledeck.essentials

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import com.krishna.tiledeck.accessibility.TileDeckAccessibilityService
import kotlin.math.roundToInt

/**
 * Click-through 120Hz Notification Edge Lighting rendered via TYPE_ACCESSIBILITY_OVERLAY
 * (zero SYSTEM_ALERT_WINDOW permission required) with rotating SweepGradient neon perimeter.
 */
object EdgeLightingController {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var serviceRef: TileDeckAccessibilityService? = null
    private var windowManager: WindowManager? = null
    private var glowView: EdgeGlowView? = null
    private var animator: ValueAnimator? = null

    fun attach(service: TileDeckAccessibilityService) {
        mainHandler.post {
            serviceRef = service
            windowManager = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        }
    }

    fun detach() {
        mainHandler.post {
            stopInternal()
            serviceRef = null
            windowManager = null
        }
    }

    fun triggerPulse(context: Context, forcePreview: Boolean = false) {
        mainHandler.post {
            val svc = serviceRef ?: return@post
            val wm = windowManager ?: return@post
            val cfg = EssentialsPrefs.load(context)
            if (!forcePreview && !cfg.edgeLightingEnabled) return@post

            stopInternal()

            val colors = when (cfg.edgeStyle) {
                "emerald" -> intArrayOf(
                    Color.parseColor("#FF10B981"),
                    Color.parseColor("#FF34D399"),
                    Color.parseColor("#FF059669"),
                    Color.parseColor("#FF6EE7B7"),
                    Color.parseColor("#FF10B981")
                )
                "sunset" -> intArrayOf(
                    Color.parseColor("#FFF97316"),
                    Color.parseColor("#FFEF4444"),
                    Color.parseColor("#FFF59E0B"),
                    Color.parseColor("#FFEC4899"),
                    Color.parseColor("#FFF97316")
                )
                "white" -> intArrayOf(
                    Color.parseColor("#FFFFFFFF"),
                    Color.parseColor("#FFCBD5E1"),
                    Color.parseColor("#FFFFFFFF"),
                    Color.parseColor("#FF94A3B8"),
                    Color.parseColor("#FFFFFFFF")
                )
                else -> intArrayOf( // "cyber"
                    Color.parseColor("#FF06B6D4"),
                    Color.parseColor("#FF3B82F6"),
                    Color.parseColor("#FFA855F7"),
                    Color.parseColor("#FFEC4899"),
                    Color.parseColor("#FF06B6D4")
                )
            }

            val density = svc.resources.displayMetrics.density
            val view = EdgeGlowView(
                svc,
                colors = colors,
                strokePx = cfg.edgeStrokeDp * density,
                cornerPx = cfg.edgeCornerDp * density
            )
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            glowView = view
            if (runCatching { wm.addView(view, lp) }.isFailure) {
                glowView = null
                return@post
            }

            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 3200L
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    val t = anim.animatedValue as Float
                    val alpha = when {
                        t < 0.12f -> t / 0.12f
                        t > 0.80f -> ((1f - t) / 0.20f).coerceIn(0f, 1f)
                        else -> 1f
                    }
                    view.updateFrame(angleDeg = t * 720f, alphaFactor = alpha)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        stopInternal()
                    }
                    override fun onAnimationCancel(animation: Animator) {
                        stopInternal()
                    }
                })
                start()
            }
        }
    }

    private fun stopInternal() {
        animator?.removeAllListeners()
        animator?.cancel()
        animator = null
        val wm = windowManager
        val v = glowView
        if (wm != null && v != null) {
            runCatching { wm.removeViewImmediate(v) }
        }
        glowView = null
    }

    private class EdgeGlowView(
        context: Context,
        private val colors: IntArray,
        private val strokePx: Float,
        private val cornerPx: Float
    ) : View(context) {

        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx
        }
        private val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx * 1.9f
        }
        private val rect = RectF()
        private val matrix = Matrix()
        private var shader: SweepGradient? = null
        private var angle = 0f
        private var alphaFactor = 1f

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0 && h > 0) {
                shader = SweepGradient(w / 2f, h / 2f, colors, null)
                glowPaint.shader = shader
                outerPaint.shader = shader
                val inset = strokePx / 2f
                rect.set(inset, inset, w - inset, h - inset)
            }
        }

        fun updateFrame(angleDeg: Float, alphaFactor: Float) {
            this.angle = angleDeg
            this.alphaFactor = alphaFactor
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = shader ?: return
            matrix.setRotate(angle, width / 2f, height / 2f)
            s.setLocalMatrix(matrix)
            outerPaint.alpha = (90 * alphaFactor).roundToInt().coerceIn(0, 255)
            glowPaint.alpha = (255 * alphaFactor).roundToInt().coerceIn(0, 255)
            canvas.drawRoundRect(rect, cornerPx, cornerPx, outerPaint)
            canvas.drawRoundRect(rect, cornerPx, cornerPx, glowPaint)
        }
    }
}
