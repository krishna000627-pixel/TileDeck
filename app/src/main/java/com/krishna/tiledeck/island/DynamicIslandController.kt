package com.krishna.tiledeck.island

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.krishna.tiledeck.R
import com.krishna.tiledeck.accessibility.TileDeckAccessibilityService
import com.krishna.tiledeck.data.TilePrefs
import com.krishna.tiledeck.tiles.TileActionEngine
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shima+ grade 120Hz Dynamic Island rendered via TYPE_ACCESSIBILITY_OVERLAY
 * (zero SYSTEM_ALERT_WINDOW permission required) with Moto G35 5G cutout-safe layout,
 * live 5-bar Canvas waveform equalizer, vector media controls, app icons,
 * tap-outside & swipe-up collapse, and silky cubic-bezier morphing.
 */
object DynamicIslandController {

    private enum class IslandMode { COMPACT, BANNER_NOTIF, BANNER_CHARGE, EXPANDED }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val fluidInterpolator = PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)
    private val sansMedium: Typeface by lazy { Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val sansRegular: Typeface by lazy { Typeface.create("sans-serif", Typeface.NORMAL) }

    private var serviceRef: TileDeckAccessibilityService? = null
    private var windowManager: WindowManager? = null
    private var rootFrame: FrameLayout? = null
    private var pillBg: GradientDrawable? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    // Compact views (flanking the Moto G35 center punch-hole)
    private var compactRow: LinearLayout? = null
    private var compactLeftIcon: ImageView? = null
    private var compactRightEq: WaveformView? = null
    private var compactRightText: TextView? = null

    // Banner views (camera-safe padded below/around punch-hole)
    private var bannerContainer: LinearLayout? = null
    private var bannerIcon: ImageView? = null
    private var bannerTitle: TextView? = null
    private var bannerSub: TextView? = null
    private var bannerBadge: TextView? = null
    private var bannerProgressTrack: View? = null
    private var bannerProgressFill: View? = null

    // Expanded card views (Shima+ grade card with top camera-safe bezel)
    private var expandedCol: LinearLayout? = null
    private var expTopSource: TextView? = null
    private var expTopEq: WaveformView? = null
    private var expArtView: ImageView? = null
    private var expTitle: TextView? = null
    private var expSub: TextView? = null
    private var expProgressGroup: LinearLayout? = null
    private var expTimeStart: TextView? = null
    private var expTimeEnd: TextView? = null
    private var expProgressFill: View? = null
    private var expControlsRow: LinearLayout? = null

    private var currentMode = IslandMode.COMPACT
    private var currentWidthPx = 0
    private var currentHeightPx = 0
    private var currentRadiusPx = 0f
    private var sizeAnimator: ValueAnimator? = null
    private var autoCollapseTask: Runnable? = null
    private var touchDownY = 0f

    private var liveMedia: IslandMediaState? = null
    private var liveNotif: IslandNotifState? = null
    private var isCharging = false
    private var batteryPct = 100
    private var batteryMa = 0
    private var batteryTempC = 32.0

    fun attach(service: TileDeckAccessibilityService) {
        mainHandler.post {
            serviceRef = service
            windowManager = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            syncBatterySnapshot(service)
            liveMedia = TileDeckNotificationListener.currentMedia
            if (DynamicIslandPrefs.load(service).enabled) {
                showOrUpdate(service)
            }
        }
    }

    fun detach() {
        mainHandler.post {
            removeViewInternal()
            serviceRef = null
            windowManager = null
        }
    }

    fun syncFromPrefs(context: Context) {
        mainHandler.post {
            val svc = serviceRef ?: return@post
            val cfg = DynamicIslandPrefs.load(context)
            if (cfg.enabled) {
                showOrUpdate(svc)
            } else {
                removeViewInternal()
            }
        }
    }

    fun onConfigurationChanged(newConfig: Configuration) {
        mainHandler.post {
            val svc = serviceRef ?: return@post
            val cfg = DynamicIslandPrefs.load(svc)
            if (!cfg.enabled) return@post
            val isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
            rootFrame?.visibility = if (cfg.hideInLandscape && isLandscape) View.GONE else View.VISIBLE
        }
    }

    fun onPowerEvent(context: Context, connected: Boolean) {
        mainHandler.post {
            syncBatterySnapshot(context)
            isCharging = connected
            val svc = serviceRef ?: return@post
            val cfg = DynamicIslandPrefs.load(svc)
            if (!cfg.enabled || !cfg.showCharging) return@post
            showOrUpdate(svc)
            showChargeBanner(svc, connected)
        }
    }

    fun onMediaUpdated(media: IslandMediaState?) {
        mainHandler.post {
            liveMedia = media
            val svc = serviceRef ?: return@post
            val cfg = DynamicIslandPrefs.load(svc)
            if (!cfg.enabled || !cfg.showMedia) return@post
            showOrUpdate(svc)
            if (currentMode == IslandMode.EXPANDED) {
                renderExpandedContent(svc)
            } else if (currentMode == IslandMode.COMPACT) {
                renderCompactContent(svc)
            }
        }
    }

    fun onNotificationPosted(notif: IslandNotifState) {
        mainHandler.post {
            liveNotif = notif
            val svc = serviceRef ?: return@post
            val cfg = DynamicIslandPrefs.load(svc)
            if (!cfg.enabled || !cfg.showNotifications) return@post
            showOrUpdate(svc)
            showNotifBanner(svc, notif)
        }
    }

    fun triggerTestEvent(context: Context, kind: String) {
        mainHandler.post {
            val svc = serviceRef ?: return@post
            if (!DynamicIslandPrefs.load(svc).enabled) {
                DynamicIslandPrefs.setEnabled(svc, true)
            }
            showOrUpdate(svc)
            when (kind) {
                "music" -> {
                    liveMedia = IslandMediaState(
                        packageName = context.packageName,
                        appLabel = "Echo Music",
                        title = "Midnight Drive",
                        artist = "Synthwave Collective",
                        isPlaying = true,
                        art = null,
                        positionMs = 84_000L,
                        durationMs = 222_000L
                    )
                    expandToCard(svc)
                }
                "notif" -> {
                    val sample = IslandNotifState(
                        packageName = "org.telegram.messenger",
                        appLabel = "Telegram",
                        title = "Krishna",
                        text = "Shima+ Dynamic Island locked to Moto G35 cutout",
                        contentIntent = null
                    )
                    liveNotif = sample
                    showNotifBanner(svc, sample)
                }
                "charge" -> {
                    isCharging = true
                    syncBatterySnapshot(svc)
                    showChargeBanner(svc, true)
                }
            }
        }
    }

    private fun showOrUpdate(svc: TileDeckAccessibilityService) {
        val wm = windowManager ?: return
        val cfg = DynamicIslandPrefs.load(svc)
        val isLandscape = svc.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        if (rootFrame == null) {
            buildViewHierarchy(svc)
            val lp = WindowManager.LayoutParams(
                dp(svc, cfg.collapsedWidthDp),
                dp(svc, cfg.pillHeightDp),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = dp(svc, cfg.offsetXDp)
                y = dp(svc, cfg.offsetYDp)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            layoutParams = lp
            currentWidthPx = lp.width
            currentHeightPx = lp.height
            currentRadiusPx = lp.height / 2f
            pillBg?.cornerRadius = currentRadiusPx
            runCatching { wm.addView(rootFrame, lp) }
        } else {
            val lp = layoutParams ?: return
            lp.x = dp(svc, cfg.offsetXDp)
            lp.y = dp(svc, cfg.offsetYDp)
            if (currentMode == IslandMode.COMPACT) {
                lp.width = dp(svc, cfg.collapsedWidthDp)
                lp.height = dp(svc, cfg.pillHeightDp)
                currentWidthPx = lp.width
                currentHeightPx = lp.height
                currentRadiusPx = lp.height / 2f
                pillBg?.cornerRadius = currentRadiusPx
            }
            runCatching { wm.updateViewLayout(rootFrame, lp) }
        }

        val hasLiveActivity = (cfg.showMedia && liveMedia?.isPlaying == true) ||
            (cfg.showCharging && isCharging) ||
            currentMode != IslandMode.COMPACT
        val shouldHide = (cfg.hideInLandscape && isLandscape) || (cfg.hideWhenIdle && !hasLiveActivity)
        rootFrame?.visibility = if (shouldHide) View.GONE else View.VISIBLE
        if (currentMode == IslandMode.COMPACT) {
            renderCompactContent(svc)
        }
    }

    private fun buildViewHierarchy(svc: TileDeckAccessibilityService) {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor("#FF000000"))
            setStroke(dp(svc, 1), Color.parseColor("#FF1E2633"))
            cornerRadius = dp(svc, 16).toFloat()
        }
        pillBg = bg

        val frame = FrameLayout(svc).apply {
            background = bg
            elevation = dp(svc, 14).toFloat()
            clipToOutline = true
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_OUTSIDE -> {
                        if (currentMode != IslandMode.COMPACT) {
                            collapseToCompact(svc)
                        }
                        false
                    }
                    MotionEvent.ACTION_DOWN -> {
                        touchDownY = ev.rawY
                        false
                    }
                    MotionEvent.ACTION_UP -> {
                        val dy = ev.rawY - touchDownY
                        if (dy < -dp(svc, 24) && currentMode != IslandMode.COMPACT) {
                            collapseToCompact(svc)
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }
            setOnClickListener {
                when (currentMode) {
                    IslandMode.COMPACT, IslandMode.BANNER_NOTIF, IslandMode.BANNER_CHARGE -> expandToCard(svc)
                    IslandMode.EXPANDED -> collapseToCompact(svc)
                }
            }
        }

        // 1. COMPACT ROW (left wing icon/art + 36dp Moto G35 camera-hole gap + right wing live waveform or %)
        val cRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(svc, 8), 0, dp(svc, 8), 0)
        }
        val leftIcon = ImageView(svc).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FF111827"))
            }
            clipToOutline = true
            visibility = View.INVISIBLE
        }
        val holeSpacer = View(svc)
        val rightBox = FrameLayout(svc)
        val rightEq = WaveformView(svc).apply {
            visibility = View.GONE
        }
        val rightTxt = TextView(svc).apply {
            setTextColor(Color.parseColor("#FF34D399"))
            textSize = 10.5f
            typeface = sansMedium
            maxLines = 1
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        rightBox.addView(rightEq, FrameLayout.LayoutParams(dp(svc, 24), dp(svc, 14), Gravity.END or Gravity.CENTER_VERTICAL))
        rightBox.addView(rightTxt, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL))

        cRow.addView(leftIcon, LinearLayout.LayoutParams(dp(svc, 20), dp(svc, 20)))
        cRow.addView(View(svc), LinearLayout.LayoutParams(0, dp(svc, 1), 1f))
        cRow.addView(holeSpacer, LinearLayout.LayoutParams(dp(svc, 34), dp(svc, 1)))
        cRow.addView(View(svc), LinearLayout.LayoutParams(0, dp(svc, 1), 1f))
        cRow.addView(rightBox, LinearLayout.LayoutParams(dp(svc, 34), dp(svc, 20)))

        compactRow = cRow
        compactLeftIcon = leftIcon
        compactRightEq = rightEq
        compactRightText = rightTxt

        // 2. BANNER VIEW (with 24dp camera-safe top bezel so Moto G35 punch-hole NEVER clips text!)
        val bWrap = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(svc, 16), dp(svc, 26), dp(svc, 16), dp(svc, 12))
            visibility = View.GONE
        }
        val bTopRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val bIcon = ImageView(svc).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FF111827"))
            }
            clipToOutline = true
        }
        val bTextCol = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(svc, 12), 0, dp(svc, 8), 0)
        }
        val bTitle = TextView(svc).apply {
            setTextColor(Color.WHITE)
            textSize = 13.5f
            typeface = sansMedium
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val bSub = TextView(svc).apply {
            setTextColor(Color.parseColor("#FF94A3B8"))
            textSize = 11.5f
            typeface = sansRegular
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        bTextCol.addView(bTitle)
        bTextCol.addView(bSub)

        val bBadge = TextView(svc).apply {
            setTextColor(Color.parseColor("#FF34D399"))
            textSize = 13f
            typeface = sansMedium
            gravity = Gravity.END
        }
        bTopRow.addView(bIcon, LinearLayout.LayoutParams(dp(svc, 34), dp(svc, 34)))
        bTopRow.addView(bTextCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bTopRow.addView(bBadge)

        val bTrack = FrameLayout(svc).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF1E293B"))
                cornerRadius = dp(svc, 3).toFloat()
            }
            visibility = View.GONE
        }
        val bFill = View(svc).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF10B981"))
                cornerRadius = dp(svc, 3).toFloat()
            }
        }
        bTrack.addView(bFill, FrameLayout.LayoutParams(dp(svc, 120), dp(svc, 4)))

        bWrap.addView(bTopRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        bWrap.addView(bTrack, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(svc, 4)).apply { topMargin = dp(svc, 10) })

        bannerContainer = bWrap
        bannerIcon = bIcon
        bannerTitle = bTitle
        bannerSub = bSub
        bannerBadge = bBadge
        bannerProgressTrack = bTrack
        bannerProgressFill = bFill

        // 3. EXPANDED SHIMA+ CARD (top camera-safe status bar flanking punch-hole + main content + scrubber + crisp vector controls)
        val eCol = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(svc, 18), dp(svc, 10), dp(svc, 18), dp(svc, 14))
            visibility = View.GONE
        }
        // Top row flanking the Moto G35 center punch-hole
        val eTopFlank = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val eSource = TextView(svc).apply {
            setTextColor(Color.parseColor("#FF64748B"))
            textSize = 10.5f
            typeface = sansMedium
            maxLines = 1
        }
        val eTopEq = WaveformView(svc)
        eTopFlank.addView(eSource, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        eTopFlank.addView(View(svc), LinearLayout.LayoutParams(dp(svc, 44), dp(svc, 22))) // camera hole clearance
        eTopFlank.addView(eTopEq, LinearLayout.LayoutParams(dp(svc, 28), dp(svc, 14)))

        // Main media / notif / quick header row (sits cleanly BELOW the Moto G35 punch-hole!)
        val eBodyRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(svc, 8), 0, 0)
        }
        val art = ImageView(svc).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF111827"))
                cornerRadius = dp(svc, 14).toFloat()
            }
            clipToOutline = true
        }
        val eTextCol = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(svc, 12), 0, dp(svc, 8), 0)
        }
        val eTitle = TextView(svc).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = sansMedium
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val eSub = TextView(svc).apply {
            setTextColor(Color.parseColor("#FF94A3B8"))
            textSize = 12f
            typeface = sansRegular
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        eTextCol.addView(eTitle)
        eTextCol.addView(eSub)

        val closeBtn = makeCircleIconBtn(svc, R.drawable.ic_island_close, 30, "#FF18202C", "#FF94A3B8") {
            collapseToCompact(svc)
        }
        eBodyRow.addView(art, LinearLayout.LayoutParams(dp(svc, 50), dp(svc, 50)))
        eBodyRow.addView(eTextCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        eBodyRow.addView(closeBtn)

        // Sleek progress bar row (for music)
        val progGroup = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(svc, 12), 0, 0)
            visibility = View.GONE
        }
        val tStart = TextView(svc).apply {
            setTextColor(Color.parseColor("#FF64748B"))
            textSize = 10f
            typeface = sansMedium
        }
        val pTrack = FrameLayout(svc).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF1E293B"))
                cornerRadius = dp(svc, 3).toFloat()
            }
        }
        val pFill = View(svc).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF34D399"))
                cornerRadius = dp(svc, 3).toFloat()
            }
        }
        pTrack.addView(pFill, FrameLayout.LayoutParams(dp(svc, 80), dp(svc, 4)))
        val tEnd = TextView(svc).apply {
            setTextColor(Color.parseColor("#FF64748B"))
            textSize = 10f
            typeface = sansMedium
        }
        progGroup.addView(tStart)
        progGroup.addView(pTrack, LinearLayout.LayoutParams(0, dp(svc, 4), 1f).apply {
            marginStart = dp(svc, 8)
            marginEnd = dp(svc, 8)
        })
        progGroup.addView(tEnd)

        // Bottom controls row (vector icons or sleek pill actions)
        val ctrlRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(svc, 12), 0, 0)
        }

        eCol.addView(eTopFlank, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        eCol.addView(eBodyRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        eCol.addView(progGroup, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        eCol.addView(ctrlRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        expandedCol = eCol
        expTopSource = eSource
        expTopEq = eTopEq
        expArtView = art
        expTitle = eTitle
        expSub = eSub
        expProgressGroup = progGroup
        expTimeStart = tStart
        expTimeEnd = tEnd
        expProgressFill = pFill
        expControlsRow = ctrlRow

        frame.addView(cRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        frame.addView(bWrap, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        frame.addView(eCol, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        rootFrame = frame
    }

    private fun renderCompactContent(svc: TileDeckAccessibilityService) {
        val cfg = DynamicIslandPrefs.load(svc)
        val m = liveMedia
        when {
            cfg.showMedia && m != null && m.isPlaying -> {
                compactLeftIcon?.visibility = View.VISIBLE
                if (m.art != null) {
                    compactLeftIcon?.setImageBitmap(m.art)
                    compactLeftIcon?.clearColorFilter()
                } else {
                    compactLeftIcon?.setImageResource(R.drawable.ic_island_music)
                    compactLeftIcon?.setColorFilter(Color.parseColor("#FF34D399"))
                }
                compactRightText?.visibility = View.GONE
                compactRightEq?.visibility = View.VISIBLE
                compactRightEq?.setActive(true)
            }
            cfg.showCharging && isCharging -> {
                compactLeftIcon?.visibility = View.VISIBLE
                compactLeftIcon?.setImageResource(R.drawable.ic_island_bolt)
                compactLeftIcon?.setColorFilter(Color.parseColor("#FF34D399"))
                compactRightEq?.setActive(false)
                compactRightEq?.visibility = View.GONE
                compactRightText?.visibility = View.VISIBLE
                compactRightText?.text = "$batteryPct%"
                compactRightText?.setTextColor(Color.parseColor("#FF34D399"))
            }
            TilePrefs.isAppLockArmed(svc) -> {
                compactLeftIcon?.visibility = View.VISIBLE
                compactLeftIcon?.setImageResource(R.drawable.ic_qs_app_lock_toggle)
                compactLeftIcon?.setColorFilter(Color.parseColor("#FF60A5FA"))
                compactRightEq?.setActive(false)
                compactRightEq?.visibility = View.GONE
                compactRightText?.visibility = View.VISIBLE
                compactRightText?.text = "ON"
                compactRightText?.setTextColor(Color.parseColor("#FF60A5FA"))
            }
            else -> {
                compactLeftIcon?.visibility = View.INVISIBLE
                compactRightEq?.setActive(false)
                compactRightEq?.visibility = View.GONE
                compactRightText?.visibility = View.GONE
            }
        }
    }

    private fun showNotifBanner(svc: TileDeckAccessibilityService, notif: IslandNotifState) {
        currentMode = IslandMode.BANNER_NOTIF
        rootFrame?.visibility = View.VISIBLE
        compactRow?.visibility = View.GONE
        expandedCol?.visibility = View.GONE
        compactRightEq?.setActive(false)
        expTopEq?.setActive(false)

        bannerContainer?.visibility = View.VISIBLE
        bannerProgressTrack?.visibility = View.GONE
        bannerTitle?.text = notif.title
        bannerSub?.text = notif.text
        bannerBadge?.text = notif.appLabel
        bannerBadge?.textSize = 10.5f
        bannerBadge?.setTextColor(Color.parseColor("#FF60A5FA"))

        val appDrawable = runCatching { svc.packageManager.getApplicationIcon(notif.packageName) }.getOrNull()
        if (appDrawable != null) {
            bannerIcon?.clearColorFilter()
            bannerIcon?.setImageDrawable(appDrawable)
        } else {
            bannerIcon?.setImageResource(R.drawable.ic_island_bell)
            bannerIcon?.setColorFilter(Color.parseColor("#FF60A5FA"))
        }

        pillBg?.setStroke(dp(svc, 1), Color.parseColor("#FF25354D"))
        animateSize(svc, dp(svc, 326), dp(svc, 80), dp(svc, 28).toFloat())
        scheduleAutoCollapse(svc, 4200L)
    }

    private fun showChargeBanner(svc: TileDeckAccessibilityService, connected: Boolean) {
        currentMode = IslandMode.BANNER_CHARGE
        rootFrame?.visibility = View.VISIBLE
        compactRow?.visibility = View.GONE
        expandedCol?.visibility = View.GONE
        compactRightEq?.setActive(false)
        expTopEq?.setActive(false)

        bannerContainer?.visibility = View.VISIBLE
        bannerIcon?.setImageResource(R.drawable.ic_island_bolt)
        bannerIcon?.setColorFilter(if (connected) Color.parseColor("#FF34D399") else Color.parseColor("#FFF59E0B"))
        bannerTitle?.text = if (connected) "TurboPower Charging" else "Charger Unplugged"
        bannerSub?.text = if (connected) {
            val maStr = if (batteryMa > 0) "${batteryMa} mA  |  " else ""
            "$maStr${String.format(Locale.US, "%.1f", batteryTempC)} C"
        } else "Running on battery"
        bannerBadge?.text = "$batteryPct%"
        bannerBadge?.textSize = 15f
        bannerBadge?.setTextColor(if (connected) Color.parseColor("#FF34D399") else Color.parseColor("#FFF59E0B"))

        bannerProgressTrack?.visibility = View.VISIBLE
        val fillW = (dp(svc, 294) * (batteryPct / 100f)).roundToInt().coerceAtLeast(dp(svc, 8))
        bannerProgressFill?.layoutParams = FrameLayout.LayoutParams(fillW, dp(svc, 4))

        pillBg?.setStroke(dp(svc, 1), if (connected) Color.parseColor("#FF14532D") else Color.parseColor("#FF25354D"))
        animateSize(svc, dp(svc, 326), dp(svc, 92), dp(svc, 28).toFloat())
        scheduleAutoCollapse(svc, 3800L)
    }

    private fun expandToCard(svc: TileDeckAccessibilityService) {
        currentMode = IslandMode.EXPANDED
        rootFrame?.visibility = View.VISIBLE
        compactRow?.visibility = View.GONE
        bannerContainer?.visibility = View.GONE
        compactRightEq?.setActive(false)
        expandedCol?.visibility = View.VISIBLE
        val targetH = renderExpandedContent(svc)
        pillBg?.setStroke(dp(svc, 1), Color.parseColor("#FF243044"))
        animateSize(svc, dp(svc, 344), dp(svc, targetH), dp(svc, 34).toFloat())
        scheduleAutoCollapse(svc, 9500L)
    }

    private fun renderExpandedContent(svc: TileDeckAccessibilityService): Int {
        val row = expControlsRow ?: return 164
        row.removeAllViews()
        val m = liveMedia
        val n = liveNotif
        val recentNotif = n != null && (System.currentTimeMillis() - n.timestampMs) < 18_000L

        return when {
            m != null -> {
                expTopSource?.text = m.appLabel.uppercase(Locale.US)
                expTopEq?.visibility = View.VISIBLE
                expTopEq?.setActive(m.isPlaying)
                expTitle?.text = m.title
                expSub?.text = m.artist
                if (m.art != null) {
                    expArtView?.clearColorFilter()
                    expArtView?.setImageBitmap(m.art)
                    expArtView?.setPadding(0, 0, 0, 0)
                } else {
                    expArtView?.setImageResource(R.drawable.ic_island_music)
                    expArtView?.setColorFilter(Color.parseColor("#FF34D399"))
                    val pad = dp(svc, 12)
                    expArtView?.setPadding(pad, pad, pad, pad)
                }

                if (m.durationMs > 0L) {
                    expProgressGroup?.visibility = View.VISIBLE
                    expTimeStart?.text = formatMs(m.positionMs)
                    expTimeEnd?.text = formatMs(m.durationMs)
                    val frac = (m.positionMs.toFloat() / m.durationMs.toFloat()).coerceIn(0.03f, 1f)
                    val fillW = (dp(svc, 224) * frac).roundToInt()
                    expProgressFill?.layoutParams = FrameLayout.LayoutParams(fillW, dp(svc, 4))
                } else {
                    expProgressGroup?.visibility = View.GONE
                }

                row.addView(makeCircleIconBtn(svc, R.drawable.ic_island_prev, 40, "#FF141B26", "#FFE2E8F0") {
                    TileDeckNotificationListener.instance?.skipPrev()
                        ?: TileActionEngine.execute(svc, "media_prev", false)
                }, LinearLayout.LayoutParams(dp(svc, 40), dp(svc, 40)).apply { marginEnd = dp(svc, 14) })

                val playIcon = if (m.isPlaying) R.drawable.ic_island_pause else R.drawable.ic_island_play
                row.addView(makeCircleIconBtn(svc, playIcon, 46, "#FF10B981", "#FF022C22") {
                    TileDeckNotificationListener.instance?.togglePlayPause()
                        ?: TileActionEngine.execute(svc, "media_play_pause", false)
                }, LinearLayout.LayoutParams(dp(svc, 46), dp(svc, 46)).apply { marginEnd = dp(svc, 14) })

                row.addView(makeCircleIconBtn(svc, R.drawable.ic_island_next, 40, "#FF141B26", "#FFE2E8F0") {
                    TileDeckNotificationListener.instance?.skipNext()
                        ?: TileActionEngine.execute(svc, "media_next", false)
                }, LinearLayout.LayoutParams(dp(svc, 40), dp(svc, 40)).apply { marginEnd = dp(svc, 14) })

                row.addView(makePillTextBtn(svc, "Open", "#FF141B26", "#FF93C5FD") {
                    TileDeckNotificationListener.instance?.openActivePlayer(svc)
                    collapseToCompact(svc)
                })
                if (m.durationMs > 0L) 182 else 158
            }
            recentNotif && n != null -> {
                expTopSource?.text = n.appLabel.uppercase(Locale.US)
                expTopEq?.setActive(false)
                expTopEq?.visibility = View.INVISIBLE
                expProgressGroup?.visibility = View.GONE
                expTitle?.text = n.title
                expSub?.text = n.text
                val appDrawable = runCatching { svc.packageManager.getApplicationIcon(n.packageName) }.getOrNull()
                if (appDrawable != null) {
                    expArtView?.clearColorFilter()
                    expArtView?.setPadding(0, 0, 0, 0)
                    expArtView?.setImageDrawable(appDrawable)
                } else {
                    expArtView?.setImageResource(R.drawable.ic_island_bell)
                    expArtView?.setColorFilter(Color.parseColor("#FF60A5FA"))
                    val pad = dp(svc, 12)
                    expArtView?.setPadding(pad, pad, pad, pad)
                }
                row.addView(makePillTextBtn(svc, "Open ${n.appLabel}", "#FF10B981", "#FF022C22") {
                    runCatching {
                        n.contentIntent?.send() ?: svc.packageManager.getLaunchIntentForPackage(n.packageName)?.let {
                            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            svc.startActivity(it)
                        }
                    }
                    collapseToCompact(svc)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(svc, 8) })

                row.addView(makePillTextBtn(svc, "Dismiss", "#FF141B26", "#FFCBD5E1") {
                    liveNotif = null
                    collapseToCompact(svc)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                156
            }
            else -> {
                syncBatterySnapshot(svc)
                expTopSource?.text = "TILEDECK ISLAND"
                expTopEq?.setActive(false)
                expTopEq?.visibility = View.INVISIBLE
                expProgressGroup?.visibility = View.GONE
                expArtView?.setImageResource(R.drawable.ic_island_bolt)
                expArtView?.setColorFilter(Color.parseColor("#FF34D399"))
                val pad = dp(svc, 12)
                expArtView?.setPadding(pad, pad, pad, pad)
                expTitle?.text = "Moto G35 5G  |  $batteryPct%"
                expSub?.text = if (isCharging) "Charging (${batteryMa} mA)" else "Quick Controls Ready"

                addWeightedPill(svc, row, "Torch", "#FF141B26", "#FFE2E8F0") {
                    TileActionEngine.execute(svc, "torch_toggle", false)
                }
                addWeightedPill(svc, row, "Shot", "#FF141B26", "#FFE2E8F0") {
                    collapseToCompact(svc)
                    mainHandler.postDelayed({ svc.takeScreenshotNow() }, 280L)
                }
                addWeightedPill(svc, row, "Lock", "#FF141B26", "#FFFCA5A5") {
                    collapseToCompact(svc)
                    svc.lockScreenNow()
                }
                val armed = TilePrefs.isAppLockArmed(svc)
                addWeightedPill(svc, row, if (armed) "Shield ON" else "Shield", if (armed) "#FF10B981" else "#FF141B26", if (armed) "#FF022C22" else "#FFE2E8F0") {
                    TileActionEngine.execute(svc, "app_lock_toggle", false)
                    renderExpandedContent(svc)
                }
                154
            }
        }
    }

    private fun collapseToCompact(svc: TileDeckAccessibilityService) {
        cancelAutoCollapse()
        currentMode = IslandMode.COMPACT
        bannerContainer?.visibility = View.GONE
        expandedCol?.visibility = View.GONE
        expTopEq?.setActive(false)
        compactRow?.visibility = View.VISIBLE
        renderCompactContent(svc)
        pillBg?.setStroke(dp(svc, 1), Color.parseColor("#FF1E2633"))
        val cfg = DynamicIslandPrefs.load(svc)
        animateSize(svc, dp(svc, cfg.collapsedWidthDp), dp(svc, cfg.pillHeightDp), dp(svc, cfg.pillHeightDp) / 2f)
        if (cfg.hideWhenIdle && !(cfg.showMedia && liveMedia?.isPlaying == true) && !(cfg.showCharging && isCharging)) {
            mainHandler.postDelayed({
                if (currentMode == IslandMode.COMPACT) rootFrame?.visibility = View.GONE
            }, 300L)
        }
    }

    private fun animateSize(svc: TileDeckAccessibilityService, targetW: Int, targetH: Int, targetRadius: Float) {
        val wm = windowManager ?: return
        val frame = rootFrame ?: return
        val lp = layoutParams ?: return
        sizeAnimator?.cancel()
        val startW = currentWidthPx.takeIf { it > 0 } ?: lp.width
        val startH = currentHeightPx.takeIf { it > 0 } ?: lp.height
        val startR = currentRadiusPx
        sizeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 290L
            interpolator = fluidInterpolator
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val w = (startW + (targetW - startW) * f).roundToInt().coerceAtLeast(dp(svc, 72))
                val h = (startH + (targetH - startH) * f).roundToInt().coerceAtLeast(dp(svc, 24))
                val r = (startR + (targetRadius - startR) * f).coerceAtLeast(dp(svc, 12).toFloat())
                currentWidthPx = w
                currentHeightPx = h
                currentRadiusPx = r
                lp.width = w
                lp.height = h
                pillBg?.cornerRadius = r
                runCatching { wm.updateViewLayout(frame, lp) }
            }
            start()
        }
    }

    private fun scheduleAutoCollapse(svc: TileDeckAccessibilityService, delayMs: Long) {
        cancelAutoCollapse()
        val task = Runnable { collapseToCompact(svc) }
        autoCollapseTask = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun cancelAutoCollapse() {
        autoCollapseTask?.let { mainHandler.removeCallbacks(it) }
        autoCollapseTask = null
    }

    private fun removeViewInternal() {
        cancelAutoCollapse()
        sizeAnimator?.cancel()
        compactRightEq?.setActive(false)
        expTopEq?.setActive(false)
        val wm = windowManager
        val frame = rootFrame
        if (wm != null && frame != null) {
            runCatching { wm.removeViewImmediate(frame) }
        }
        rootFrame = null
        layoutParams = null
        currentMode = IslandMode.COMPACT
    }

    private fun syncBatterySnapshot(context: Context) {
        runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            isCharging = plugged != 0
            batteryTempC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 320) ?: 320) / 10.0
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            batteryPct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
            batteryMa = abs(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) / 1000)
        }
    }

    private fun formatMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%d:%02d", totalSec / 60L, totalSec % 60L)
    }

    private fun makeCircleIconBtn(context: Context, iconRes: Int, sizeDp: Int, bgHex: String, tintHex: String, onClick: () -> Unit): ImageView {
        val pad = dp(context, (sizeDp * 0.24f).roundToInt())
        return ImageView(context).apply {
            setImageResource(iconRes)
            setColorFilter(Color.parseColor(tintHex))
            setPadding(pad, pad, pad, pad)
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(bgHex))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makePillTextBtn(context: Context, text: String, bgHex: String, fgHex: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            this.text = text
            setTextColor(Color.parseColor(fgHex))
            textSize = 11.5f
            typeface = sansMedium
            gravity = Gravity.CENTER
            setPadding(dp(context, 14), dp(context, 9), dp(context, 14), dp(context, 9))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(context, 18).toFloat()
            }
            setOnClickListener { onClick() }
        }
    }

    private fun addWeightedPill(context: Context, parent: LinearLayout, text: String, bgHex: String, fgHex: String, onClick: () -> Unit) {
        val btn = makePillTextBtn(context, text, bgHex, fgHex, onClick)
        parent.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(context, 6)
        })
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    /**
     * Lightweight 5-bar animated audio waveform view (60-120Hz smooth Canvas bars).
     */
    private class WaveformView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF34D399")
            style = Paint.Style.FILL
        }
        private val rect = RectF()
        private var phase = 0f
        private var active = false
        private val tick = object : Runnable {
            override fun run() {
                if (!active) return
                phase += 0.24f
                invalidate()
                postDelayed(this, 32L)
            }
        }

        fun setActive(on: Boolean) {
            if (active == on) return
            active = on
            removeCallbacks(tick)
            if (on) post(tick) else invalidate()
        }

        override fun onDetachedFromWindow() {
            active = false
            removeCallbacks(tick)
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val bars = 5
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val barW = w / (bars * 2f - 1f)
            val radius = barW / 2f
            for (i in 0 until bars) {
                val amp = if (active) {
                    (0.30f + 0.70f * abs(sin(phase + i * 0.95f))).coerceIn(0.22f, 1f)
                } else {
                    0.28f
                }
                val barH = h * amp
                val left = i * barW * 2f
                val top = (h - barH) / 2f
                rect.set(left, top, left + barW, top + barH)
                canvas.drawRoundRect(rect, radius, radius, paint)
            }
        }
    }
}
