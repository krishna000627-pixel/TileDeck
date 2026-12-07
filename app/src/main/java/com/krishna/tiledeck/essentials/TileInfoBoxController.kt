package com.krishna.tiledeck.essentials

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.krishna.tiledeck.accessibility.TileDeckAccessibilityService

/**
 * Floating 10-second Info Box HUD on screen/home (Accessibility overlay only).
 * Automatically displays crisp readouts for telemetry, sensor, generator, and status tiles,
 * with a live 10s countdown bar, one-tap Copy, and tap-to-dismiss.
 */
object TileInfoBoxController {

    private const val DISPLAY_DURATION_MS = 10_000L

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var serviceRef: TileDeckAccessibilityService? = null
    private var rootView: View? = null
    private var progressRunnable: Runnable? = null
    private var dismissRunnable: Runnable? = null

    fun attach(service: TileDeckAccessibilityService) {
        serviceRef = service
    }

    fun detach() {
        mainHandler.post {
            dismissNow()
            serviceRef = null
        }
    }

    fun showInfoBox(
        context: Context,
        title: String,
        primaryValue: String,
        detail: String,
        iconRes: Int,
        isError: Boolean = false
    ) {
        val svc = serviceRef
        if (svc == null) {
            mainHandler.post {
                Toast.makeText(context.applicationContext, "$title: $primaryValue", Toast.LENGTH_LONG).show()
            }
            return
        }

        mainHandler.post {
            val currentSvc = serviceRef ?: return@post
            dismissNow()
            val wm = currentSvc.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post

            val density = currentSvc.resources.displayMetrics.density
            fun dp(v: Int): Int = (v * density).toInt()

            val accent = if (isError) Color.parseColor("#EF4444") else Color.parseColor("#38BDF8")
            val bgColor = Color.parseColor("#F212161F")
            val strokeColor = if (isError) Color.parseColor("#88EF4444") else Color.parseColor("#5538BDF8")

            val cardBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(bgColor)
                setStroke(dp(1), strokeColor)
            }

            val container = LinearLayout(currentSvc).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg
                setPadding(dp(16), dp(14), dp(16), dp(12))
                elevation = dp(10).toFloat()
                alpha = 0f
                translationY = -dp(18).toFloat()
            }

            // Header row: icon + title + Copy + Close
            val headerRow = LinearLayout(currentSvc).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val iconBox = LinearLayout(currentSvc).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.parseColor("#2238BDF8"))
                }
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            }
            val iconView = ImageView(currentSvc).apply {
                setImageResource(iconRes)
                setColorFilter(accent)
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
            }
            iconBox.addView(iconView)
            headerRow.addView(iconBox)

            val titleCol = LinearLayout(currentSvc).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(10)
                    marginEnd = dp(8)
                }
            }
            val titleTv = TextView(currentSvc).apply {
                text = title.uppercase()
                setTextColor(accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val valueTv = TextView(currentSvc).apply {
                text = primaryValue
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTypeface(Typeface.DEFAULT_BOLD)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            titleCol.addView(titleTv)
            titleCol.addView(valueTv)
            headerRow.addView(titleCol)

            val copyBtn = TextView(currentSvc).apply {
                text = "COPY"
                setTextColor(Color.parseColor("#E2E8F0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.parseColor("#22FFFFFF"))
                }
                setOnClickListener {
                    runCatching {
                        val cm = currentSvc.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText(title, "$title: $primaryValue"))
                        Toast.makeText(currentSvc, "Copied $title", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            headerRow.addView(copyBtn)

            val closeBtn = TextView(currentSvc).apply {
                text = "X"
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(10), dp(6), dp(6), dp(6))
                setOnClickListener { dismissNow() }
            }
            headerRow.addView(closeBtn)
            container.addView(headerRow)

            // Detail line (if distinct from primaryValue)
            if (detail.isNotBlank() && detail != "OK" && !detail.equals(primaryValue, ignoreCase = true)) {
                val detailTv = TextView(currentSvc).apply {
                    text = detail
                    setTextColor(Color.parseColor("#CBD5E1"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    maxLines = 3
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                }
                container.addView(detailTv)
            }

            // 10-second shrinking progress bar
            val track = LinearLayout(currentSvc).apply {
                orientation = LinearLayout.HORIZONTAL
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(4).toFloat()
                    setColor(Color.parseColor("#22FFFFFF"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(3)
                ).apply { topMargin = dp(10) }
            }
            val barFill = View(currentSvc).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(4).toFloat()
                    setColor(accent)
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            }
            val barEmpty = View(currentSvc).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0f)
            }
            track.addView(barFill)
            track.addView(barEmpty)
            container.addView(track)

            val screenW = currentSvc.resources.displayMetrics.widthPixels
            val cardW = (screenW - dp(32)).coerceAtMost(dp(380))
            val params = WindowManager.LayoutParams(
                cardW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(48)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            val added = runCatching { wm.addView(container, params) }.isSuccess
            if (!added) return@post
            rootView = container

            // Smooth entrance (immune to 0x animator scale via simple step or animate)
            container.alpha = 1f
            container.translationY = 0f

            val startMs = SystemClock.uptimeMillis()
            val progressTick = object : Runnable {
                override fun run() {
                    if (rootView !== container) return
                    val elapsed = SystemClock.uptimeMillis() - startMs
                    val frac = (1f - elapsed.toFloat() / DISPLAY_DURATION_MS.toFloat()).coerceIn(0f, 1f)
                    (barFill.layoutParams as LinearLayout.LayoutParams).weight = frac
                    (barEmpty.layoutParams as LinearLayout.LayoutParams).weight = (1f - frac)
                    track.requestLayout()
                    if (elapsed < DISPLAY_DURATION_MS) {
                        mainHandler.postDelayed(this, 100L)
                    } else {
                        dismissNow()
                    }
                }
            }
            progressRunnable = progressTick
            mainHandler.postDelayed(progressTick, 100L)

            val autoDismiss = Runnable { dismissNow() }
            dismissRunnable = autoDismiss
            mainHandler.postDelayed(autoDismiss, DISPLAY_DURATION_MS + 150L)
        }
    }

    fun dismissNow() {
        progressRunnable?.let { mainHandler.removeCallbacks(it) }
        progressRunnable = null
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        val v = rootView
        rootView = null
        val svc = serviceRef
        if (v != null && svc != null) {
            runCatching {
                val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                wm.removeViewImmediate(v)
            }
        }
    }
}
