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
import android.net.Uri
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
 * High-aesthetic Shima+ Dynamic Island engine for Moto G35 5G:
 * - Zero SYSTEM_ALERT_WINDOW (uses TYPE_ACCESSIBILITY_OVERLAY)
 * - Dual-pill Split / Detached Second Ball ("teardrop") beside the main pill
 * - Stretch Left / Stretch Right / Center expansion anchor modes
 * - Left Animated Waves + Right Audio Sign compact mode
 * - Live GitHub CI monitoring card, Media scrubber, Notifications, TurboPower Charging
 */
object DynamicIslandController {

    private enum class IslandMode { COMPACT, BANNER_NOTIF, BANNER_CHARGE, BANNER_GITHUB, EXPANDED }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val fluidInterpolator = PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)
    private val sansMedium: Typeface by lazy { Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val sansRegular: Typeface by lazy { Typeface.create("sans-serif", Typeface.NORMAL) }

    private var serviceRef: TileDeckAccessibilityService? = null
    private var windowManager: WindowManager? = null

    // Main pill window
    private var rootFrame: FrameLayout? = null
    private var pillBg: GradientDrawable? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    // Secondary detached "Second Ball / Teardrop" window
    private var secondBallFrame: FrameLayout? = null
    private var secondBallBg: GradientDrawable? = null
    private var secondBallIcon: ImageView? = null
    private var secondBallParams: WindowManager.LayoutParams? = null

    // Compact views (flanking Moto G35 punch-hole)
    private var compactRow: LinearLayout? = null
    private var compactLeftEq: WaveformView? = null
    private var compactLeftIcon: ImageView? = null
    private var compactRightEq: WaveformView? = null
    private var compactRightIcon: ImageView? = null
    private var compactRightText: TextView? = null

    // Banner views (camera-safe top clearance)
    private var bannerContainer: LinearLayout? = null
    private var bannerIcon: ImageView? = null
    private var bannerTitle: TextView? = null
    private var bannerSub: TextView? = null
    private var bannerBadge: TextView? = null
    private var bannerProgressTrack: View? = null
    private var bannerProgressFill: View? = null

    // Expanded Shima+ card views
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
    private var currentXPx = 0
    private var sizeAnimator: ValueAnimator? = null
    private var autoCollapseTask: Runnable? = null
    private var touchDownY = 0f

    private var liveMedia: IslandMediaState? = null
    private var liveNotif: IslandNotifState? = null
    private var liveGitHub: GitHubBuildState? = null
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
            removeViewsInternal()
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
                removeViewsInternal()
            }
        }
    }

    fun onConfigurationChanged(newConfig: Configuration) {
        mainHandler.post {
            val svc = serviceRef ?: return@post
            val cfg = DynamicIslandPrefs.load(svc)
            if (!cfg.enabled) return@post
            val isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
            val vis = if (cfg.hideInLandscape && isLandscape) View.GONE else View.VISIBLE
            rootFrame?.visibility = vis
            if (vis == View.GONE) secondBallFrame?.visibility = View.GONE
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
                updateSecondBallVisibility(svc)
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

    fun onGitHubUpdate(state: GitHubBuildState) {
        mainHandler.post {
            liveGitHub = state
            val svc = serviceRef ?: return@post
            val cfg = DynamicIslandPrefs.load(svc)
            if (!cfg.enabled) return@post
            showOrUpdate(svc)
            showGitHubBanner(svc, state)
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
                "dual" -> {
                    DynamicIslandPrefs.setSplitSecondBall(svc, true)
                    liveMedia = IslandMediaState(
                        packageName = context.packageName,
                        appLabel = "Echo Music",
                        title = "Midnight Drive",
                        artist = "Dual Split Active",
                        isPlaying = true,
                        art = null,
                        positionMs = 45_000L,
                        durationMs = 190_000L
                    )
                    isCharging = true
                    collapseToCompact(svc)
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
                "github" -> {
                    val cfg = DynamicIslandPrefs.load(svc)
                    val sample = GitHubBuildState(
                        repo = cfg.githubRepo.ifBlank { "krishna000627-pixel/TileDeck" },
                        status = "success",
                        headline = "Build #22 Passed",
                        detail = "Release APK signed & published on main",
                        htmlUrl = "https://github.com/${cfg.githubRepo}"
                    )
                    liveGitHub = sample
                    showGitHubBanner(svc, sample)
                }
            }
        }
    }

    private fun themeColors(theme: String): Triple<Int, Int, Int> {
        // Triple(bgColor, strokeColor, accentColor)
        return when (theme) {
            "glass" -> Triple(Color.parseColor("#EB0B0F17"), Color.parseColor("#FF334155"), Color.parseColor("#FF38BDF8"))
            "emerald" -> Triple(Color.parseColor("#FF020806"), Color.parseColor("#FF14532D"), Color.parseColor("#FF34D399"))
            "cyber" -> Triple(Color.parseColor("#FF05040D"), Color.parseColor("#FF4C1D95"), Color.parseColor("#FFC084FC"))
            "sunset" -> Triple(Color.parseColor("#FF0B0504"), Color.parseColor("#FF7C2D12"), Color.parseColor("#FFFB923C"))
            else -> Triple(Color.parseColor("#FF000000"), Color.parseColor("#FF1F2735"), Color.parseColor("#FF34D399"))
        }
    }

    private fun showOrUpdate(svc: TileDeckAccessibilityService) {
        val wm = windowManager ?: return
        val cfg = DynamicIslandPrefs.load(svc)
        val isLandscape = svc.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val (bgCol, strokeCol, accentCol) = themeColors(cfg.islandTheme)

        if (rootFrame == null) {
            buildMainHierarchy(svc)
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
            currentXPx = lp.x
            currentRadiusPx = lp.height / 2f
            pillBg?.setColor(bgCol)
            pillBg?.setStroke(dp(svc, 1), strokeCol)
            pillBg?.cornerRadius = currentRadiusPx
            runCatching { wm.addView(rootFrame, lp) }
        } else {
            val lp = layoutParams ?: return
            pillBg?.setColor(bgCol)
            pillBg?.setStroke(dp(svc, 1), strokeCol)
            lp.y = dp(svc, cfg.offsetYDp)
            if (currentMode == IslandMode.COMPACT) {
                lp.x = dp(svc, cfg.offsetXDp)
                lp.width = dp(svc, cfg.collapsedWidthDp)
                lp.height = dp(svc, cfg.pillHeightDp)
                currentWidthPx = lp.width
                currentHeightPx = lp.height
                currentXPx = lp.x
                currentRadiusPx = lp.height / 2f
                pillBg?.cornerRadius = currentRadiusPx
            }
            runCatching { wm.updateViewLayout(rootFrame, lp) }
        }

        // Update waveform accent colors
        compactLeftEq?.setBarColor(accentCol)
        compactRightEq?.setBarColor(accentCol)
        expTopEq?.setBarColor(accentCol)

        // Ensure secondary detached "second ball / teardrop" view exists
        ensureSecondBallView(svc, cfg, bgCol, strokeCol)

        val hasLiveActivity = (cfg.showMedia && liveMedia?.isPlaying == true) ||
            (cfg.showCharging && isCharging) ||
            (cfg.githubEnabled && liveGitHub != null) ||
            currentMode != IslandMode.COMPACT
        val shouldHide = (cfg.hideInLandscape && isLandscape) || (cfg.hideWhenIdle && !hasLiveActivity)
        rootFrame?.visibility = if (shouldHide) View.GONE else View.VISIBLE
        if (currentMode == IslandMode.COMPACT) {
            renderCompactContent(svc)
        }
        updateSecondBallVisibility(svc)
    }

    private fun ensureSecondBallView(svc: TileDeckAccessibilityService, cfg: IslandConfig, bgCol: Int, strokeCol: Int) {
        val wm = windowManager ?: return
        val ballSize = dp(svc, cfg.pillHeightDp)
        val gap = dp(svc, 7)
        val ballX = dp(svc, cfg.offsetXDp) + (dp(svc, cfg.collapsedWidthDp) / 2) + gap + (ballSize / 2)

        if (secondBallFrame == null) {
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(bgCol)
                setStroke(dp(svc, 1), strokeCol)
            }
            secondBallBg = bg
            val icon = ImageView(svc).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                val p = dp(svc, 7)
                setPadding(p, p, p, p)
            }
            secondBallIcon = icon
            val frame = FrameLayout(svc).apply {
                background = bg
                elevation = dp(svc, 12).toFloat()
                clipToOutline = true
                addView(icon, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                setOnClickListener { expandToCard(svc) }
            }
            val lp = WindowManager.LayoutParams(
                ballSize,
                ballSize,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = ballX
                y = dp(svc, cfg.offsetYDp)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            secondBallFrame = frame
            secondBallParams = lp
            runCatching { wm.addView(frame, lp) }
        } else {
            val lp = secondBallParams ?: return
            secondBallBg?.setColor(bgCol)
            secondBallBg?.setStroke(dp(svc, 1), strokeCol)
            lp.width = ballSize
            lp.height = ballSize
            lp.x = ballX
            lp.y = dp(svc, cfg.offsetYDp)
            runCatching { wm.updateViewLayout(secondBallFrame, lp) }
        }
    }

    private fun updateSecondBallVisibility(svc: TileDeckAccessibilityService) {
        val cfg = DynamicIslandPrefs.load(svc)
        val isLandscape = svc.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val (_, _, accentCol) = themeColors(cfg.islandTheme)

        val showBall = cfg.enabled && cfg.splitSecondBall &&
            currentMode == IslandMode.COMPACT &&
            !(cfg.hideInLandscape && isLandscape) &&
            rootFrame?.visibility == View.VISIBLE &&
            (liveMedia?.isPlaying == true || isCharging || liveGitHub != null || TilePrefs.isAppLockArmed(svc))

        if (!showBall) {
            secondBallFrame?.visibility = View.GONE
            return
        }

        // Choose crisp vector SVG for the detached second ball (teardrop split)
        when {
            liveGitHub != null && cfg.githubEnabled -> {
                secondBallIcon?.setImageResource(R.drawable.ic_island_github)
                secondBallIcon?.setColorFilter(
                    if (liveGitHub?.status == "failure") Color.parseColor("#FFEF4444") else accentCol
                )
            }
            liveMedia?.isPlaying == true -> {
                secondBallIcon?.setImageResource(R.drawable.ic_island_audio_sign)
                secondBallIcon?.setColorFilter(accentCol)
            }
            isCharging -> {
                secondBallIcon?.setImageResource(R.drawable.ic_island_bolt)
                secondBallIcon?.setColorFilter(Color.parseColor("#FF34D399"))
            }
            else -> {
                secondBallIcon?.setImageResource(R.drawable.ic_island_shield)
                secondBallIcon?.setColorFilter(Color.parseColor("#FF60A5FA"))
            }
        }
        secondBallFrame?.visibility = View.VISIBLE
    }

    private fun buildMainHierarchy(svc: TileDeckAccessibilityService) {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.BLACK)
            setStroke(dp(svc, 1), Color.parseColor("#FF1F2735"))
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
                        if (currentMode != IslandMode.COMPACT) collapseToCompact(svc)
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
                        } else false
                    }
                    else -> false
                }
            }
            setOnClickListener {
                when (currentMode) {
                    IslandMode.COMPACT, IslandMode.BANNER_NOTIF, IslandMode.BANNER_CHARGE, IslandMode.BANNER_GITHUB -> expandToCard(svc)
                    IslandMode.EXPANDED -> collapseToCompact(svc)
                }
            }
        }

        // 1. COMPACT ROW (Left Wing: Waves OR Album Art/Icon | 34dp Camera Hole | Right Wing: Audio Sign OR Waves OR %)
        val cRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(svc, 9), 0, dp(svc, 9), 0)
        }
        val leftBox = FrameLayout(svc)
        val leftEq = WaveformView(svc).apply { visibility = View.GONE }
        val leftIcon = ImageView(svc).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FF111827"))
            }
            clipToOutline = true
            visibility = View.GONE
        }
        leftBox.addView(leftEq, FrameLayout.LayoutParams(dp(svc, 24), dp(svc, 14), Gravity.START or Gravity.CENTER_VERTICAL))
        leftBox.addView(leftIcon, FrameLayout.LayoutParams(dp(svc, 20), dp(svc, 20), Gravity.START or Gravity.CENTER_VERTICAL))

        val rightBox = FrameLayout(svc)
        val rightEq = WaveformView(svc).apply { visibility = View.GONE }
        val rightIcon = ImageView(svc).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }
        val rightTxt = TextView(svc).apply {
            setTextColor(Color.parseColor("#FF34D399"))
            textSize = 10.5f
            typeface = sansMedium
            maxLines = 1
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        rightBox.addView(rightEq, FrameLayout.LayoutParams(dp(svc, 24), dp(svc, 14), Gravity.END or Gravity.CENTER_VERTICAL))
        rightBox.addView(rightIcon, FrameLayout.LayoutParams(dp(svc, 18), dp(svc, 18), Gravity.END or Gravity.CENTER_VERTICAL))
        rightBox.addView(rightTxt, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL))

        cRow.addView(leftBox, LinearLayout.LayoutParams(dp(svc, 30), dp(svc, 20)))
        cRow.addView(View(svc), LinearLayout.LayoutParams(0, dp(svc, 1), 1f))
        cRow.addView(View(svc), LinearLayout.LayoutParams(dp(svc, 34), dp(svc, 1))) // Moto G35 center camera hole
        cRow.addView(View(svc), LinearLayout.LayoutParams(0, dp(svc, 1), 1f))
        cRow.addView(rightBox, LinearLayout.LayoutParams(dp(svc, 32), dp(svc, 20)))

        compactRow = cRow
        compactLeftEq = leftEq
        compactLeftIcon = leftIcon
        compactRightEq = rightEq
        compactRightIcon = rightIcon
        compactRightText = rightTxt

        // 2. BANNER VIEW (26dp camera-safe top bezel)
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
            textSize = 12f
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

        // 3. EXPANDED SHIMA+ CARD
        val eCol = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(svc, 18), dp(svc, 10), dp(svc, 18), dp(svc, 14))
            visibility = View.GONE
        }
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
        eTopFlank.addView(View(svc), LinearLayout.LayoutParams(dp(svc, 44), dp(svc, 22)))
        eTopFlank.addView(eTopEq, LinearLayout.LayoutParams(dp(svc, 28), dp(svc, 14)))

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
        val (_, _, accentCol) = themeColors(cfg.islandTheme)
        val m = liveMedia

        compactLeftEq?.setActive(false); compactLeftEq?.visibility = View.GONE
        compactLeftIcon?.visibility = View.GONE
        compactRightEq?.setActive(false); compactRightEq?.visibility = View.GONE
        compactRightIcon?.visibility = View.GONE
        compactRightText?.visibility = View.GONE

        when {
            cfg.showMedia && m != null && m.isPlaying -> {
                if (cfg.compactStyle == "waves_audio") {
                    // Left Waves + Right Audio Sign (explicit user request!)
                    compactLeftEq?.visibility = View.VISIBLE
                    compactLeftEq?.setActive(true)
                    compactRightIcon?.visibility = View.VISIBLE
                    compactRightIcon?.setImageResource(R.drawable.ic_island_audio_sign)
                    compactRightIcon?.setColorFilter(accentCol)
                } else {
                    // Album Art Left + Waves Right
                    compactLeftIcon?.visibility = View.VISIBLE
                    if (m.art != null) {
                        compactLeftIcon?.setImageBitmap(m.art)
                        compactLeftIcon?.clearColorFilter()
                    } else {
                        compactLeftIcon?.setImageResource(R.drawable.ic_island_music)
                        compactLeftIcon?.setColorFilter(accentCol)
                    }
                    compactRightEq?.visibility = View.VISIBLE
                    compactRightEq?.setActive(true)
                }
            }
            cfg.showCharging && isCharging -> {
                compactLeftIcon?.visibility = View.VISIBLE
                compactLeftIcon?.setImageResource(R.drawable.ic_island_bolt)
                compactLeftIcon?.setColorFilter(Color.parseColor("#FF34D399"))
                compactRightText?.visibility = View.VISIBLE
                compactRightText?.text = "$batteryPct%"
                compactRightText?.setTextColor(Color.parseColor("#FF34D399"))
            }
            cfg.githubEnabled && liveGitHub != null -> {
                compactLeftIcon?.visibility = View.VISIBLE
                compactLeftIcon?.setImageResource(R.drawable.ic_island_github)
                compactLeftIcon?.setColorFilter(accentCol)
                compactRightIcon?.visibility = View.VISIBLE
                val ok = liveGitHub?.status != "failure"
                compactRightIcon?.setImageResource(if (ok) R.drawable.ic_island_check else R.drawable.ic_island_warning)
                compactRightIcon?.setColorFilter(if (ok) Color.parseColor("#FF34D399") else Color.parseColor("#FFEF4444"))
            }
            TilePrefs.isAppLockArmed(svc) && cfg.compactStyle != "minimal" -> {
                compactLeftIcon?.visibility = View.VISIBLE
                compactLeftIcon?.setImageResource(R.drawable.ic_island_shield)
                compactLeftIcon?.setColorFilter(Color.parseColor("#FF60A5FA"))
                compactRightText?.visibility = View.VISIBLE
                compactRightText?.text = "ON"
                compactRightText?.setTextColor(Color.parseColor("#FF60A5FA"))
            }
        }
    }

    private fun showNotifBanner(svc: TileDeckAccessibilityService, notif: IslandNotifState) {
        currentMode = IslandMode.BANNER_NOTIF
        secondBallFrame?.visibility = View.GONE
        rootFrame?.visibility = View.VISIBLE
        compactRow?.visibility = View.GONE
        expandedCol?.visibility = View.GONE
        compactLeftEq?.setActive(false); compactRightEq?.setActive(false); expTopEq?.setActive(false)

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

        animateMorph(svc, dp(svc, 326), dp(svc, 80), dp(svc, 28).toFloat(), expanded = true)
        scheduleAutoCollapse(svc, 4200L)
    }

    private fun showChargeBanner(svc: TileDeckAccessibilityService, connected: Boolean) {
        currentMode = IslandMode.BANNER_CHARGE
        secondBallFrame?.visibility = View.GONE
        rootFrame?.visibility = View.VISIBLE
        compactRow?.visibility = View.GONE
        expandedCol?.visibility = View.GONE
        compactLeftEq?.setActive(false); compactRightEq?.setActive(false); expTopEq?.setActive(false)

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

        animateMorph(svc, dp(svc, 326), dp(svc, 92), dp(svc, 28).toFloat(), expanded = true)
        scheduleAutoCollapse(svc, 3800L)
    }

    private fun showGitHubBanner(svc: TileDeckAccessibilityService, gh: GitHubBuildState) {
        currentMode = IslandMode.BANNER_GITHUB
        secondBallFrame?.visibility = View.GONE
        rootFrame?.visibility = View.VISIBLE
        compactRow?.visibility = View.GONE
        expandedCol?.visibility = View.GONE
        compactLeftEq?.setActive(false); compactRightEq?.setActive(false); expTopEq?.setActive(false)

        val colHex = when (gh.status) {
            "success" -> "#FF34D399"
            "failure" -> "#FFEF4444"
            "in_progress" -> "#FF38BDF8"
            else -> "#FF94A3B8"
        }
        bannerContainer?.visibility = View.VISIBLE
        bannerProgressTrack?.visibility = View.GONE
        bannerIcon?.setImageResource(R.drawable.ic_island_github)
        bannerIcon?.setColorFilter(Color.parseColor(colHex))
        bannerTitle?.text = gh.headline
        bannerSub?.text = "${gh.repo}  |  ${gh.detail}"
        bannerBadge?.text = "CI"
        bannerBadge?.textSize = 11.5f
        bannerBadge?.setTextColor(Color.parseColor(colHex))

        animateMorph(svc, dp(svc, 330), dp(svc, 82), dp(svc, 28).toFloat(), expanded = true)
        scheduleAutoCollapse(svc, 4800L)
    }

    private fun expandToCard(svc: TileDeckAccessibilityService) {
        currentMode = IslandMode.EXPANDED
        secondBallFrame?.visibility = View.GONE
        rootFrame?.visibility = View.VISIBLE
        compactRow?.visibility = View.GONE
        bannerContainer?.visibility = View.GONE
        compactLeftEq?.setActive(false); compactRightEq?.setActive(false)
        expandedCol?.visibility = View.VISIBLE
        val targetH = renderExpandedContent(svc)
        animateMorph(svc, dp(svc, 344), dp(svc, targetH), dp(svc, 34).toFloat(), expanded = true)
        scheduleAutoCollapse(svc, 9500L)
    }

    private fun renderExpandedContent(svc: TileDeckAccessibilityService): Int {
        val row = expControlsRow ?: return 164
        row.removeAllViews()
        val m = liveMedia
        val n = liveNotif
        val gh = liveGitHub
        val recentNotif = n != null && (System.currentTimeMillis() - n.timestampMs) < 18_000L
        val recentGh = gh != null && (System.currentTimeMillis() - gh.timestampMs) < 25_000L

        return when {
            recentGh && gh != null -> {
                expTopSource?.text = "GITHUB ACTIONS"
                expTopEq?.setActive(false); expTopEq?.visibility = View.INVISIBLE
                expProgressGroup?.visibility = View.GONE
                val ok = gh.status != "failure"
                expArtView?.setImageResource(R.drawable.ic_island_github)
                expArtView?.setColorFilter(if (ok) Color.parseColor("#FF34D399") else Color.parseColor("#FFEF4444"))
                val pad = dp(svc, 11)
                expArtView?.setPadding(pad, pad, pad, pad)
                expTitle?.text = gh.headline
                expSub?.text = "${gh.repo} - ${gh.detail}"

                addWeightedPill(svc, row, "Open GitHub", "#FF10B981", "#FF022C22") {
                    runCatching {
                        val i = Intent(Intent.ACTION_VIEW, Uri.parse(gh.htmlUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        svc.startActivity(i)
                    }
                    collapseToCompact(svc)
                }
                addWeightedPill(svc, row, "Refresh", "#FF141B26", "#FFE2E8F0") {
                    GitHubMonitor.fetchLatestNow(svc)
                }
                156
            }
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
                expTopEq?.setActive(false); expTopEq?.visibility = View.INVISIBLE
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
                addWeightedPill(svc, row, "Open ${n.appLabel}", "#FF10B981", "#FF022C22") {
                    runCatching {
                        n.contentIntent?.send() ?: svc.packageManager.getLaunchIntentForPackage(n.packageName)?.let {
                            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            svc.startActivity(it)
                        }
                    }
                    collapseToCompact(svc)
                }
                addWeightedPill(svc, row, "Dismiss", "#FF141B26", "#FFCBD5E1") {
                    liveNotif = null
                    collapseToCompact(svc)
                }
                156
            }
            else -> {
                syncBatterySnapshot(svc)
                expTopSource?.text = "TILEDECK ISLAND"
                expTopEq?.setActive(false); expTopEq?.visibility = View.INVISIBLE
                expProgressGroup?.visibility = View.GONE
                expArtView?.setImageResource(R.drawable.ic_island_bolt)
                expArtView?.setColorFilter(Color.parseColor("#FF34D399"))
                val pad = dp(svc, 12)
                expArtView?.setPadding(pad, pad, pad, pad)
                expTitle?.text = "Moto G35 5G  |  $batteryPct%"
                expSub?.text = if (isCharging) "Charging (${batteryMa} mA)" else "Quick Controls Ready"

                addWeightedPill(svc, row, "Torch", "#FF141B26", "#FFE2E8F0") { TileActionEngine.execute(svc, "torch_toggle", false) }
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
        val cfg = DynamicIslandPrefs.load(svc)
        animateMorph(svc, dp(svc, cfg.collapsedWidthDp), dp(svc, cfg.pillHeightDp), dp(svc, cfg.pillHeightDp) / 2f, expanded = false)
        mainHandler.postDelayed({ updateSecondBallVisibility(svc) }, 220L)
        if (cfg.hideWhenIdle && !(cfg.showMedia && liveMedia?.isPlaying == true) && !(cfg.showCharging && isCharging)) {
            mainHandler.postDelayed({
                if (currentMode == IslandMode.COMPACT) {
                    rootFrame?.visibility = View.GONE
                    secondBallFrame?.visibility = View.GONE
                }
            }, 310L)
        }
    }

    private fun animateMorph(svc: TileDeckAccessibilityService, targetW: Int, targetH: Int, targetRadius: Float, expanded: Boolean) {
        val wm = windowManager ?: return
        val frame = rootFrame ?: return
        val lp = layoutParams ?: return
        val cfg = DynamicIslandPrefs.load(svc)
        sizeAnimator?.cancel()

        val startW = currentWidthPx.takeIf { it > 0 } ?: lp.width
        val startH = currentHeightPx.takeIf { it > 0 } ?: lp.height
        val startR = currentRadiusPx
        val startX = currentXPx

        // Stretch Left / Stretch Right / Center anchor calculation
        val baseX = dp(svc, cfg.offsetXDp)
        val stretchShift = if (expanded) {
            when (cfg.stretchMode) {
                "left" -> -dp(svc, 14)
                "right" -> dp(svc, 14)
                else -> 0
            }
        } else 0
        val targetX = baseX + stretchShift

        sizeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 285L
            interpolator = fluidInterpolator
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val w = (startW + (targetW - startW) * f).roundToInt().coerceAtLeast(dp(svc, 72))
                val h = (startH + (targetH - startH) * f).roundToInt().coerceAtLeast(dp(svc, 24))
                val r = (startR + (targetRadius - startR) * f).coerceAtLeast(dp(svc, 12).toFloat())
                val xPos = (startX + (targetX - startX) * f).roundToInt()
                currentWidthPx = w
                currentHeightPx = h
                currentRadiusPx = r
                currentXPx = xPos
                lp.width = w
                lp.height = h
                lp.x = xPos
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

    private fun removeViewsInternal() {
        cancelAutoCollapse()
        sizeAnimator?.cancel()
        compactLeftEq?.setActive(false); compactRightEq?.setActive(false); expTopEq?.setActive(false)
        val wm = windowManager
        if (wm != null) {
            rootFrame?.let { runCatching { wm.removeViewImmediate(it) } }
            secondBallFrame?.let { runCatching { wm.removeViewImmediate(it) } }
        }
        rootFrame = null
        secondBallFrame = null
        layoutParams = null
        secondBallParams = null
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

        fun setBarColor(color: Int) {
            paint.color = color
            invalidate()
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
                    (0.28f + 0.72f * abs(sin(phase + i * 0.95f))).coerceIn(0.22f, 1f)
                } else 0.26f
                val barH = h * amp
                val left = i * barW * 2f
                val top = (h - barH) / 2f
                rect.set(left, top, left + barW, top + barH)
                canvas.drawRoundRect(rect, radius, radius, paint)
            }
        }
    }
}
