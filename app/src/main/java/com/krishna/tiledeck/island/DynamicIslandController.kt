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
 * Shima+ Dynamic Island Engine v23 for Moto G35 5G:
 * - Zero draw-over-apps permission (uses TYPE_ACCESSIBILITY_OVERLAY)
 * - Strictly separates TEST/PREVIEW state from REAL live state (expanding a test always shows test data!)
 * - Independent Second Ball / Teardrop expansion: tapping Main Pill expands Primary, tapping Second Ball expands Secondary
 * - Strict 5-second auto-hide for transient alerts, GitHub CI updates, and test previews (never stuck for minutes!)
 * - Stretch Left / Stretch Right / Center morphing + Left Waves / Right Audio Sign
 */
object DynamicIslandController {

    private enum class IslandMode { COMPACT, BANNER_NOTIF, BANNER_CHARGE, BANNER_GITHUB, EXPANDED }
    private enum class IslandSlot { MEDIA, NOTIF, CHARGE, GITHUB, SHIELD, QUICK }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val fluidInterpolator = PathInterpolator(0.20f, 1.04f, 0.30f, 1.0f)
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

    // Banner views (26dp camera-safe top clearance)
    private var bannerContainer: LinearLayout? = null
    private var bannerHeaderApp: TextView? = null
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
    private var currentExpandedSlot = IslandSlot.QUICK
    private var currentPrimarySlot = IslandSlot.QUICK
    private var currentSecondarySlot: IslandSlot? = null

    private var currentWidthPx = 0
    private var currentHeightPx = 0
    private var currentRadiusPx = 0f
    private var currentXPx = 0
    private var sizeAnimator: ValueAnimator? = null
    private var autoCollapseTask: Runnable? = null
    private var githubExpireTask: Runnable? = null
    private var notifExpireTask: Runnable? = null
    private var testExpireTask: Runnable? = null
    private var touchDownY = 0f

    // REAL Live State (never corrupted by test buttons!)
    private var liveMedia: IslandMediaState? = null
    private var liveNotif: IslandNotifState? = null
    private var liveGitHub: GitHubBuildState? = null
    private var isCharging = false
    private var batteryPct = 100
    private var batteryMa = 0
    private var batteryTempC = 32.0

    // ISOLATED Test / Preview State
    private var isTestMode = false
    private var testPrimarySlot = IslandSlot.MEDIA
    private var testSecondarySlot: IslandSlot? = null
    private var testMedia: IslandMediaState? = null
    private var testNotif: IslandNotifState? = null
    private var testGitHub: GitHubBuildState? = null
    private var testChargePct = 78
    private var testChargeMa = 2850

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
            clearTestModeInternal()
            showOrUpdate(svc)
            showChargeBanner(svc, connected, isPreview = false)
        }
    }

    fun onMediaUpdated(media: IslandMediaState?) {
        mainHandler.post {
            liveMedia = media
            val svc = serviceRef ?: return@post
            val cfg = DynamicIslandPrefs.load(svc)
            if (!cfg.enabled || !cfg.showMedia) return@post
            if (isTestMode) return@post // Do not overwrite active test preview!
            showOrUpdate(svc)
            if (currentMode == IslandMode.EXPANDED && currentExpandedSlot == IslandSlot.MEDIA) {
                renderExpandedContent(svc, IslandSlot.MEDIA)
            } else if (currentMode == IslandMode.COMPACT) {
                renderCompactAndSecondBall(svc)
            }
        }
    }

    fun onNotificationPosted(notif: IslandNotifState) {
        mainHandler.post {
            liveNotif = notif
            val svc = serviceRef ?: return@post
            val cfg = DynamicIslandPrefs.load(svc)
            if (!cfg.enabled || !cfg.showNotifications) return@post
            clearTestModeInternal()
            scheduleNotifExpire(svc, cfg.autoHideSec * 1000L + 1500L)
            showOrUpdate(svc)
            showNotifBanner(svc, notif, isPreview = false)
        }
    }

    fun onGitHubUpdate(state: GitHubBuildState) {
        mainHandler.post {
            liveGitHub = state
            val svc = serviceRef ?: return@post
            val cfg = DynamicIslandPrefs.load(svc)
            if (!cfg.enabled) return@post
            clearTestModeInternal()
            // Strict 5-second auto-hide for completed/info GitHub updates so it NEVER lingers for minutes!
            val hideMs = cfg.autoHideSec * 1000L
            if (state.status != "in_progress") {
                scheduleGitHubExpire(svc, hideMs + 500L)
            } else {
                cancelGitHubExpire()
            }
            showOrUpdate(svc)
            showGitHubBanner(svc, state, isPreview = false)
        }
    }

    fun triggerTestEvent(context: Context, kind: String) {
        mainHandler.post {
            val svc = serviceRef ?: return@post
            val cfg = DynamicIslandPrefs.load(svc)
            if (!cfg.enabled) {
                DynamicIslandPrefs.setEnabled(svc, true)
            }
            val hideMs = cfg.autoHideSec * 1000L
            isTestMode = true
            cancelTestExpire()
            showOrUpdate(svc)

            when (kind) {
                "music" -> {
                    testMedia = IslandMediaState(
                        packageName = context.packageName,
                        appLabel = "Echo Music",
                        title = "Midnight Drive (Test)",
                        artist = "Synthwave Collective",
                        isPlaying = true,
                        art = null,
                        positionMs = 84_000L,
                        durationMs = 222_000L
                    )
                    testPrimarySlot = IslandSlot.MEDIA
                    testSecondarySlot = null
                    expandToCard(svc, IslandSlot.MEDIA)
                    scheduleTestExpire(svc, hideMs + 4500L)
                }
                "dual" -> {
                    DynamicIslandPrefs.setSplitSecondBall(svc, true)
                    testMedia = IslandMediaState(
                        packageName = context.packageName,
                        appLabel = "Echo Music",
                        title = "Midnight Drive (Test)",
                        artist = "Main Pill Activity",
                        isPlaying = true,
                        art = null,
                        positionMs = 45_000L,
                        durationMs = 190_000L
                    )
                    val repo = cfg.githubRepo.ifBlank { "${cfg.githubUsername}/TileDeck" }
                    testGitHub = GitHubBuildState(
                        repo = repo,
                        status = "in_progress",
                        headline = "Build #23 Running (Test)",
                        detail = "Tap 2nd Ball -> expands GitHub CI!",
                        htmlUrl = "https://github.com/$repo/actions"
                    )
                    testPrimarySlot = IslandSlot.MEDIA
                    testSecondarySlot = IslandSlot.GITHUB
                    collapseToCompact(svc, keepTestAlive = true)
                    // Auto-clear dual test after 12s so user has time to tap BOTH pills, then hides cleanly!
                    scheduleTestExpire(svc, 12_000L)
                }
                "notif" -> {
                    val sample = IslandNotifState(
                        packageName = "org.telegram.messenger",
                        appLabel = "Telegram",
                        title = "Krishna (Test)",
                        text = "Tap to expand -> shows this test message, not real music",
                        contentIntent = null
                    )
                    testNotif = sample
                    testPrimarySlot = IslandSlot.NOTIF
                    testSecondarySlot = null
                    showNotifBanner(svc, sample, isPreview = true)
                    scheduleTestExpire(svc, hideMs + 1000L)
                }
                "charge" -> {
                    testChargePct = 82
                    testChargeMa = 2940
                    testPrimarySlot = IslandSlot.CHARGE
                    testSecondarySlot = null
                    showChargeBanner(svc, connected = true, isPreview = true)
                    scheduleTestExpire(svc, hideMs + 1000L)
                }
                "github" -> {
                    val repo = cfg.githubRepo.ifBlank { "${cfg.githubUsername}/TileDeck" }
                    val sample = GitHubBuildState(
                        repo = repo,
                        status = "success",
                        headline = "Build #23 Passed (Test)",
                        detail = "Profile CI Monitor - auto-hides in ${cfg.autoHideSec}s",
                        htmlUrl = "https://github.com/$repo/actions"
                    )
                    testGitHub = sample
                    testPrimarySlot = IslandSlot.GITHUB
                    testSecondarySlot = null
                    showGitHubBanner(svc, sample, isPreview = true)
                    scheduleTestExpire(svc, hideMs + 500L)
                }
            }
        }
    }

    private fun clearTestModeInternal() {
        cancelTestExpire()
        isTestMode = false
        testMedia = null
        testNotif = null
        testGitHub = null
        testSecondarySlot = null
    }

    private fun themeColors(theme: String): Triple<Int, Int, Int> {
        return when (theme) {
            "glass" -> Triple(Color.parseColor("#EB0B0F17"), Color.parseColor("#FF334155"), Color.parseColor("#FF38BDF8"))
            "emerald" -> Triple(Color.parseColor("#FF020806"), Color.parseColor("#FF14532D"), Color.parseColor("#FF34D399"))
            "cyber" -> Triple(Color.parseColor("#FF05040D"), Color.parseColor("#FF4C1D95"), Color.parseColor("#FFC084FC"))
            "sunset" -> Triple(Color.parseColor("#FF0B0504"), Color.parseColor("#FF7C2D12"), Color.parseColor("#FFFB923C"))
            else -> Triple(Color.parseColor("#FF000000"), Color.parseColor("#FF1F2735"), Color.parseColor("#FF34D399"))
        }
    }

    private fun resolveSlots(svc: TileDeckAccessibilityService): Pair<IslandSlot, IslandSlot?> {
        if (isTestMode) {
            return testPrimarySlot to testSecondarySlot
        }
        val cfg = DynamicIslandPrefs.load(svc)
        val active = mutableListOf<IslandSlot>()
        if (cfg.showMedia && liveMedia?.isPlaying == true) active.add(IslandSlot.MEDIA)
        if (cfg.githubEnabled && liveGitHub != null) active.add(IslandSlot.GITHUB)
        if (cfg.showCharging && isCharging) active.add(IslandSlot.CHARGE)
        if (cfg.showNotifications && liveNotif != null) active.add(IslandSlot.NOTIF)
        if (TilePrefs.isAppLockArmed(svc) && cfg.compactStyle != "minimal") active.add(IslandSlot.SHIELD)

        val primary = active.firstOrNull() ?: IslandSlot.QUICK
        val secondary = if (cfg.splitSecondBall && active.size >= 2) active[1] else null
        return primary to secondary
    }

    private fun hasContinuousOrActiveContent(svc: TileDeckAccessibilityService): Boolean {
        if (isTestMode) return true
        val cfg = DynamicIslandPrefs.load(svc)
        return (cfg.showMedia && liveMedia?.isPlaying == true) ||
            (cfg.showCharging && isCharging) ||
            (cfg.githubEnabled && liveGitHub != null) ||
            (cfg.showNotifications && liveNotif != null) ||
            currentMode != IslandMode.COMPACT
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
            pillBg?.setStroke(if (cfg.showBorder) dp(svc, 1) else 0, if (cfg.showBorder) strokeCol else Color.TRANSPARENT)
            pillBg?.cornerRadius = currentRadiusPx
            runCatching { wm.addView(rootFrame, lp) }
        } else {
            val lp = layoutParams ?: return
            pillBg?.setColor(bgCol)
            pillBg?.setStroke(if (cfg.showBorder) dp(svc, 1) else 0, if (cfg.showBorder) strokeCol else Color.TRANSPARENT)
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

        compactLeftEq?.setBarColor(accentCol)
        compactRightEq?.setBarColor(accentCol)
        expTopEq?.setBarColor(accentCol)

        ensureSecondBallView(svc, cfg, bgCol, strokeCol)

        val shouldHide = (cfg.hideInLandscape && isLandscape) || (cfg.hideWhenIdle && !hasContinuousOrActiveContent(svc))
        rootFrame?.alpha = if (shouldHide) 0f else 1f
        rootFrame?.visibility = if (shouldHide) View.GONE else View.VISIBLE
        if (currentMode == IslandMode.COMPACT) {
            renderCompactAndSecondBall(svc)
        }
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
                setStroke(if (cfg.showBorder) dp(svc, 1) else 0, if (cfg.showBorder) strokeCol else Color.TRANSPARENT)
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
                // Tapping Second Ball expands THE SECOND BALL'S OWN ACTIVITY!
                setOnClickListener {
                    val target = currentSecondarySlot ?: currentPrimarySlot
                    expandToCard(svc, target)
                }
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
            secondBallBg?.setStroke(if (cfg.showBorder) dp(svc, 1) else 0, if (cfg.showBorder) strokeCol else Color.TRANSPARENT)
            lp.width = ballSize
            lp.height = ballSize
            lp.x = ballX
            lp.y = dp(svc, cfg.offsetYDp)
            runCatching { wm.updateViewLayout(secondBallFrame, lp) }
        }
    }

    private fun renderCompactAndSecondBall(svc: TileDeckAccessibilityService) {
        val cfg = DynamicIslandPrefs.load(svc)
        val (_, _, accentCol) = themeColors(cfg.islandTheme)
        val (primary, secondary) = resolveSlots(svc)
        currentPrimarySlot = primary
        currentSecondarySlot = secondary

        compactLeftEq?.setActive(false); compactLeftEq?.visibility = View.GONE
        compactLeftIcon?.visibility = View.GONE
        compactRightEq?.setActive(false); compactRightEq?.visibility = View.GONE
        compactRightIcon?.visibility = View.GONE
        compactRightText?.visibility = View.GONE

        when (primary) {
            IslandSlot.MEDIA -> {
                val m = if (isTestMode) testMedia else liveMedia
                if (cfg.compactStyle == "waves_audio") {
                    compactLeftEq?.visibility = View.VISIBLE
                    compactLeftEq?.setActive(true)
                    compactRightIcon?.visibility = View.VISIBLE
                    compactRightIcon?.setImageResource(R.drawable.ic_island_audio_sign)
                    compactRightIcon?.setColorFilter(accentCol)
                } else {
                    compactLeftIcon?.visibility = View.VISIBLE
                    if (m?.art != null) {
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
            IslandSlot.CHARGE -> {
                val pct = if (isTestMode) testChargePct else batteryPct
                compactLeftIcon?.visibility = View.VISIBLE
                compactLeftIcon?.setImageResource(R.drawable.ic_island_bolt)
                compactLeftIcon?.setColorFilter(Color.parseColor("#FF34D399"))
                compactRightText?.visibility = View.VISIBLE
                compactRightText?.text = "$pct%"
                compactRightText?.setTextColor(Color.parseColor("#FF34D399"))
            }
            IslandSlot.GITHUB -> {
                val gh = if (isTestMode) testGitHub else liveGitHub
                compactLeftIcon?.visibility = View.VISIBLE
                compactLeftIcon?.setImageResource(R.drawable.ic_island_github)
                compactLeftIcon?.setColorFilter(accentCol)
                compactRightIcon?.visibility = View.VISIBLE
                val ok = gh?.status != "failure"
                compactRightIcon?.setImageResource(if (ok) R.drawable.ic_island_check else R.drawable.ic_island_warning)
                compactRightIcon?.setColorFilter(if (ok) Color.parseColor("#FF34D399") else Color.parseColor("#FFEF4444"))
            }
            IslandSlot.NOTIF -> {
                compactLeftIcon?.visibility = View.VISIBLE
                compactLeftIcon?.setImageResource(R.drawable.ic_island_bell)
                compactLeftIcon?.setColorFilter(Color.parseColor("#FF60A5FA"))
            }
            IslandSlot.SHIELD -> {
                compactLeftIcon?.visibility = View.VISIBLE
                compactLeftIcon?.setImageResource(R.drawable.ic_island_shield)
                compactLeftIcon?.setColorFilter(Color.parseColor("#FF60A5FA"))
                compactRightText?.visibility = View.VISIBLE
                compactRightText?.text = "ON"
                compactRightText?.setTextColor(Color.parseColor("#FF60A5FA"))
            }
            IslandSlot.QUICK -> Unit
        }

        // Detached Second Ball strictly displays the DISTINCT secondary activity!
        val isLandscape = svc.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val showBall = cfg.enabled && cfg.splitSecondBall &&
            secondary != null &&
            currentMode == IslandMode.COMPACT &&
            !(cfg.hideInLandscape && isLandscape) &&
            rootFrame?.visibility == View.VISIBLE

        if (!showBall || secondary == null) {
            secondBallFrame?.visibility = View.GONE
            return
        }

        when (secondary) {
            IslandSlot.GITHUB -> {
                val gh = if (isTestMode) testGitHub else liveGitHub
                secondBallIcon?.setImageResource(R.drawable.ic_island_github)
                secondBallIcon?.setColorFilter(if (gh?.status == "failure") Color.parseColor("#FFEF4444") else accentCol)
            }
            IslandSlot.MEDIA -> {
                secondBallIcon?.setImageResource(R.drawable.ic_island_audio_sign)
                secondBallIcon?.setColorFilter(accentCol)
            }
            IslandSlot.CHARGE -> {
                secondBallIcon?.setImageResource(R.drawable.ic_island_bolt)
                secondBallIcon?.setColorFilter(Color.parseColor("#FF34D399"))
            }
            IslandSlot.NOTIF -> {
                secondBallIcon?.setImageResource(R.drawable.ic_island_bell)
                secondBallIcon?.setColorFilter(Color.parseColor("#FF60A5FA"))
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
            setStroke(0, Color.TRANSPARENT)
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
                        if (currentMode != IslandMode.COMPACT) collapseToCompact(svc, keepTestAlive = isTestMode && testSecondarySlot != null)
                        false
                    }
                    MotionEvent.ACTION_DOWN -> {
                        touchDownY = ev.rawY
                        false
                    }
                    MotionEvent.ACTION_UP -> {
                        val dy = ev.rawY - touchDownY
                        if (dy < -dp(svc, 24) && currentMode != IslandMode.COMPACT) {
                            collapseToCompact(svc, keepTestAlive = isTestMode && testSecondarySlot != null)
                            true
                        } else false
                    }
                    else -> false
                }
            }
            setOnClickListener {
                when (currentMode) {
                    IslandMode.COMPACT -> expandToCard(svc, currentPrimarySlot)
                    IslandMode.BANNER_NOTIF -> expandToCard(svc, IslandSlot.NOTIF)
                    IslandMode.BANNER_CHARGE -> expandToCard(svc, IslandSlot.CHARGE)
                    IslandMode.BANNER_GITHUB -> expandToCard(svc, IslandSlot.GITHUB)
                    IslandMode.EXPANDED -> collapseToCompact(svc, keepTestAlive = isTestMode && testSecondarySlot != null)
                }
            }
        }

        // 1. COMPACT ROW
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
        cRow.addView(View(svc), LinearLayout.LayoutParams(dp(svc, 34), dp(svc, 1)))
        cRow.addView(View(svc), LinearLayout.LayoutParams(0, dp(svc, 1), 1f))
        cRow.addView(rightBox, LinearLayout.LayoutParams(dp(svc, 32), dp(svc, 20)))

        compactRow = cRow
        compactLeftEq = leftEq
        compactLeftIcon = leftIcon
        compactRightEq = rightEq
        compactRightIcon = rightIcon
        compactRightText = rightTxt

        // 2. BANNER VIEW (Flagship Shima+ Camera-Flank Header + 2-Line Readable Body)
        val bWrap = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(svc, 16), dp(svc, 8), dp(svc, 16), dp(svc, 12))
            visibility = View.GONE
        }
        val bFlankRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val bHeaderApp = TextView(svc).apply {
            setTextColor(Color.parseColor("#FF34D399"))
            textSize = 10f
            typeface = sansMedium
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val bBadge = TextView(svc).apply {
            setTextColor(Color.parseColor("#FF94A3B8"))
            textSize = 10.5f
            typeface = sansMedium
            gravity = Gravity.END
        }
        bFlankRow.addView(bHeaderApp, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bFlankRow.addView(View(svc), LinearLayout.LayoutParams(dp(svc, 46), dp(svc, 20))) // Moto G35 camera cutout gap
        bFlankRow.addView(bBadge, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val bTopRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(svc, 6), 0, 0)
        }
        val bIcon = ImageView(svc).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF111827"))
                cornerRadius = dp(svc, 12).toFloat()
            }
            clipToOutline = true
        }
        val bTextCol = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(svc, 12), 0, dp(svc, 8), 0)
        }
        val bTitle = TextView(svc).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = sansMedium
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val bSub = TextView(svc).apply {
            setTextColor(Color.parseColor("#FFCBD5E1"))
            textSize = 12f
            typeface = sansRegular
            maxLines = 2
            setLineSpacing(0f, 1.08f)
            ellipsize = TextUtils.TruncateAt.END
        }
        bTextCol.addView(bTitle)
        bTextCol.addView(bSub)
        val bClose = makeCircleIconBtn(svc, R.drawable.ic_island_close, 26, "#FF18202C", "#FF94A3B8") {
            collapseToCompact(svc, keepTestAlive = false)
        }
        bTopRow.addView(bIcon, LinearLayout.LayoutParams(dp(svc, 40), dp(svc, 40)))
        bTopRow.addView(bTextCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bTopRow.addView(bClose)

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
        bWrap.addView(bFlankRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        bWrap.addView(bTopRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        bWrap.addView(bTrack, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(svc, 4)).apply { topMargin = dp(svc, 8) })

        bannerContainer = bWrap
        bannerHeaderApp = bHeaderApp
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
            collapseToCompact(svc, keepTestAlive = false)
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

    private fun revealBannerSmoothly() {
        rootFrame?.animate()?.cancel()
        rootFrame?.alpha = 1f
        rootFrame?.visibility = View.VISIBLE
        bannerContainer?.animate()?.cancel()
        bannerContainer?.alpha = 0f
        bannerContainer?.visibility = View.VISIBLE
        bannerContainer?.animate()?.alpha(1f)?.setDuration(140L)?.setStartDelay(30L)?.start()
    }

    private fun showNotifBanner(svc: TileDeckAccessibilityService, notif: IslandNotifState, isPreview: Boolean) {
        val cfg = DynamicIslandPrefs.load(svc)
        val (_, _, accentCol) = themeColors(cfg.islandTheme)
        currentMode = IslandMode.BANNER_NOTIF
        secondBallFrame?.visibility = View.GONE
        compactRow?.visibility = View.GONE
        expandedCol?.visibility = View.GONE
        compactLeftEq?.setActive(false); compactRightEq?.setActive(false); expTopEq?.setActive(false)

        bannerProgressTrack?.visibility = View.GONE
        bannerHeaderApp?.text = notif.appLabel.uppercase(Locale.US)
        bannerHeaderApp?.setTextColor(if (notif.accentColor != 0) notif.accentColor else accentCol)
        bannerBadge?.text = if (isPreview) "PREVIEW" else "now"
        bannerBadge?.textSize = 10.5f
        bannerBadge?.setTextColor(Color.parseColor("#FF94A3B8"))
        bannerTitle?.text = notif.title
        bannerSub?.maxLines = 2
        bannerSub?.text = notif.text

        when {
            notif.senderIcon != null -> {
                bannerIcon?.clearColorFilter()
                bannerIcon?.setPadding(0, 0, 0, 0)
                bannerIcon?.setImageBitmap(notif.senderIcon)
            }
            !isPreview -> {
                val appDrawable = runCatching { svc.packageManager.getApplicationIcon(notif.packageName) }.getOrNull()
                if (appDrawable != null) {
                    bannerIcon?.clearColorFilter()
                    bannerIcon?.setPadding(0, 0, 0, 0)
                    bannerIcon?.setImageDrawable(appDrawable)
                } else {
                    bannerIcon?.setImageResource(R.drawable.ic_island_bell)
                    bannerIcon?.setColorFilter(accentCol)
                    val p = dp(svc, 9)
                    bannerIcon?.setPadding(p, p, p, p)
                }
            }
            else -> {
                bannerIcon?.setImageResource(R.drawable.ic_island_bell)
                bannerIcon?.setColorFilter(Color.parseColor("#FF60A5FA"))
                val p = dp(svc, 9)
                bannerIcon?.setPadding(p, p, p, p)
            }
        }

        revealBannerSmoothly()
        val hDp = if (notif.text.length > 34) 108 else 96
        animateMorph(svc, dp(svc, 334), dp(svc, hDp), dp(svc, 30).toFloat(), expanded = true)
        scheduleAutoCollapse(svc, cfg.autoHideSec * 1000L)
    }

    private fun showChargeBanner(svc: TileDeckAccessibilityService, connected: Boolean, isPreview: Boolean) {
        val cfg = DynamicIslandPrefs.load(svc)
        currentMode = IslandMode.BANNER_CHARGE
        secondBallFrame?.visibility = View.GONE
        rootFrame?.visibility = View.VISIBLE
        compactRow?.visibility = View.GONE
        expandedCol?.visibility = View.GONE
        compactLeftEq?.setActive(false); compactRightEq?.setActive(false); expTopEq?.setActive(false)

        val pct = if (isPreview) testChargePct else batteryPct
        val ma = if (isPreview) testChargeMa else batteryMa

        bannerHeaderApp?.text = "BATTERY"
        bannerHeaderApp?.setTextColor(Color.parseColor("#FF34D399"))
        bannerSub?.maxLines = 1
        revealBannerSmoothly()
        bannerIcon?.setImageResource(R.drawable.ic_island_bolt)
        bannerIcon?.setColorFilter(if (connected) Color.parseColor("#FF34D399") else Color.parseColor("#FFF59E0B"))
        val p = dp(svc, 8)
        bannerIcon?.setPadding(p, p, p, p)
        bannerTitle?.text = if (isPreview) "TurboPower (Test)" else if (connected) "TurboPower Charging" else "Charger Unplugged"
        bannerSub?.text = if (connected) {
            val maStr = if (ma > 0) "${ma} mA  |  " else ""
            "$maStr${String.format(Locale.US, "%.1f", batteryTempC)} C"
        } else "Running on battery"
        bannerBadge?.text = "$pct%"
        bannerBadge?.textSize = 15f
        bannerBadge?.setTextColor(if (connected) Color.parseColor("#FF34D399") else Color.parseColor("#FFF59E0B"))

        bannerProgressTrack?.visibility = View.VISIBLE
        val fillW = (dp(svc, 294) * (pct / 100f)).roundToInt().coerceAtLeast(dp(svc, 8))
        bannerProgressFill?.layoutParams = FrameLayout.LayoutParams(fillW, dp(svc, 4))
        bannerProgressFill?.requestLayout()

        animateMorph(svc, dp(svc, 334), dp(svc, 102), dp(svc, 30).toFloat(), expanded = true)
        scheduleAutoCollapse(svc, cfg.autoHideSec * 1000L)
    }

    private fun showGitHubBanner(svc: TileDeckAccessibilityService, gh: GitHubBuildState, isPreview: Boolean) {
        val cfg = DynamicIslandPrefs.load(svc)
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
        bannerHeaderApp?.text = "GITHUB CI"
        bannerHeaderApp?.setTextColor(Color.parseColor(colHex))
        bannerSub?.maxLines = 2
        revealBannerSmoothly()
        bannerProgressTrack?.visibility = View.GONE
        bannerIcon?.setImageResource(R.drawable.ic_island_github)
        bannerIcon?.setColorFilter(Color.parseColor(colHex))
        val p = dp(svc, 8)
        bannerIcon?.setPadding(p, p, p, p)
        bannerTitle?.text = gh.headline
        bannerSub?.text = "${gh.repo}  |  ${gh.detail}"
        bannerBadge?.text = if (isPreview) "TEST CI" else "CI"
        bannerBadge?.textSize = 11f
        bannerBadge?.setTextColor(Color.parseColor(colHex))

        animateMorph(svc, dp(svc, 334), dp(svc, 102), dp(svc, 30).toFloat(), expanded = true)
        scheduleAutoCollapse(svc, cfg.autoHideSec * 1000L)
    }

    private fun expandToCard(svc: TileDeckAccessibilityService, requestedSlot: IslandSlot) {
        val cfg = DynamicIslandPrefs.load(svc)
        currentMode = IslandMode.EXPANDED
        currentExpandedSlot = requestedSlot
        secondBallFrame?.visibility = View.GONE
        rootFrame?.visibility = View.VISIBLE
        compactRow?.visibility = View.GONE
        bannerContainer?.visibility = View.GONE
        compactLeftEq?.setActive(false); compactRightEq?.setActive(false)
        rootFrame?.animate()?.cancel()
        rootFrame?.alpha = 1f
        expandedCol?.animate()?.cancel()
        expandedCol?.alpha = 0f
        expandedCol?.visibility = View.VISIBLE
        expandedCol?.animate()?.alpha(1f)?.setDuration(140L)?.setStartDelay(30L)?.start()
        expSub?.maxLines = if (requestedSlot == IslandSlot.NOTIF) 4 else 1
        val targetH = renderExpandedContent(svc, requestedSlot)
        animateMorph(svc, dp(svc, 344), dp(svc, targetH), dp(svc, 34).toFloat(), expanded = true)
        // Auto-collapse expanded card cleanly after autoHideSec + 4s
        scheduleAutoCollapse(svc, (cfg.autoHideSec + 4) * 1000L)
    }

    private fun renderExpandedContent(svc: TileDeckAccessibilityService, slot: IslandSlot): Int {
        val row = expControlsRow ?: return 164
        row.removeAllViews()
        val previewTag = if (isTestMode) "  |  PREVIEW" else ""

        // Helper to jump directly to the other slot when dual-activity is active
        val otherSlot: IslandSlot? = when {
            currentSecondarySlot != null && slot == currentPrimarySlot -> currentSecondarySlot
            currentSecondarySlot != null && slot == currentSecondarySlot -> currentPrimarySlot
            else -> null
        }

        return when (slot) {
            IslandSlot.GITHUB -> {
                val gh = (if (isTestMode) testGitHub else liveGitHub)
                if (gh == null) return renderQuickFallback(svc, row)
                expTopSource?.text = "GITHUB ACTIONS$previewTag"
                expTopEq?.setActive(false); expTopEq?.visibility = View.INVISIBLE
                expProgressGroup?.visibility = View.GONE
                val ok = gh.status != "failure"
                expArtView?.setImageResource(R.drawable.ic_island_github)
                expArtView?.setColorFilter(if (ok) Color.parseColor("#FF34D399") else Color.parseColor("#FFEF4444"))
                val pad = dp(svc, 11)
                expArtView?.setPadding(pad, pad, pad, pad)
                expTitle?.text = gh.headline
                expSub?.text = "${gh.repo} - ${gh.detail}"

                addWeightedPill(svc, row, "Open Repo", "#FF10B981", "#FF022C22") {
                    runCatching {
                        val i = Intent(Intent.ACTION_VIEW, Uri.parse(gh.htmlUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        svc.startActivity(i)
                    }
                    collapseToCompact(svc, keepTestAlive = false)
                }
                if (otherSlot != null) {
                    addWeightedPill(svc, row, "Switch", "#FF1E293B", "#FF93C5FD") { expandToCard(svc, otherSlot) }
                } else {
                    addWeightedPill(svc, row, "Hide", "#FF141B26", "#FFE2E8F0") {
                        liveGitHub = null
                        collapseToCompact(svc, keepTestAlive = false)
                    }
                }
                156
            }

            IslandSlot.MEDIA -> {
                val m = if (isTestMode) testMedia else liveMedia
                if (m == null) return renderQuickFallback(svc, row)
                expTopSource?.text = "${m.appLabel.uppercase(Locale.US)}$previewTag"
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
                    expProgressFill?.requestLayout()
                } else {
                    expProgressGroup?.visibility = View.GONE
                }

                row.addView(makeCircleIconBtn(svc, R.drawable.ic_island_prev, 40, "#FF141B26", "#FFE2E8F0") {
                    if (!isTestMode) {
                        TileDeckNotificationListener.instance?.skipPrev()
                            ?: TileActionEngine.execute(svc, "media_prev", false)
                    }
                }, LinearLayout.LayoutParams(dp(svc, 40), dp(svc, 40)).apply { marginEnd = dp(svc, 12) })

                val playIcon = if (m.isPlaying) R.drawable.ic_island_pause else R.drawable.ic_island_play
                row.addView(makeCircleIconBtn(svc, playIcon, 46, "#FF10B981", "#FF022C22") {
                    if (isTestMode) {
                        testMedia = m.copy(isPlaying = !m.isPlaying)
                        renderExpandedContent(svc, IslandSlot.MEDIA)
                    } else {
                        TileDeckNotificationListener.instance?.togglePlayPause()
                            ?: TileActionEngine.execute(svc, "media_play_pause", false)
                    }
                }, LinearLayout.LayoutParams(dp(svc, 46), dp(svc, 46)).apply { marginEnd = dp(svc, 12) })

                row.addView(makeCircleIconBtn(svc, R.drawable.ic_island_next, 40, "#FF141B26", "#FFE2E8F0") {
                    if (!isTestMode) {
                        TileDeckNotificationListener.instance?.skipNext()
                            ?: TileActionEngine.execute(svc, "media_next", false)
                    }
                }, LinearLayout.LayoutParams(dp(svc, 40), dp(svc, 40)).apply { marginEnd = dp(svc, 12) })

                if (otherSlot != null) {
                    row.addView(makePillTextBtn(svc, "2nd Ball", "#FF1E293B", "#FF93C5FD") {
                        expandToCard(svc, otherSlot)
                    })
                } else {
                    row.addView(makePillTextBtn(svc, "Open", "#FF141B26", "#FF93C5FD") {
                        if (!isTestMode) TileDeckNotificationListener.instance?.openActivePlayer(svc)
                        collapseToCompact(svc, keepTestAlive = false)
                    })
                }
                if (m.durationMs > 0L) 182 else 158
            }

            IslandSlot.NOTIF -> {
                val n = if (isTestMode) testNotif else liveNotif
                if (n == null) return renderQuickFallback(svc, row)
                expTopSource?.text = "${n.appLabel.uppercase(Locale.US)}$previewTag"
                expTopEq?.setActive(false); expTopEq?.visibility = View.INVISIBLE
                expProgressGroup?.visibility = View.GONE
                expTitle?.text = n.title
                expSub?.text = n.text
                val appDrawable = if (isTestMode || n.senderIcon != null) null else runCatching { svc.packageManager.getApplicationIcon(n.packageName) }.getOrNull()
                if (n.senderIcon != null) {
                    expArtView?.clearColorFilter()
                    expArtView?.setPadding(0, 0, 0, 0)
                    expArtView?.setImageBitmap(n.senderIcon)
                } else if (appDrawable != null) {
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
                    if (!isTestMode) {
                        runCatching {
                            n.contentIntent?.send() ?: svc.packageManager.getLaunchIntentForPackage(n.packageName)?.let {
                                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                svc.startActivity(it)
                            }
                        }
                    }
                    collapseToCompact(svc, keepTestAlive = false)
                }
                addWeightedPill(svc, row, "Dismiss", "#FF141B26", "#FFCBD5E1") {
                    if (!isTestMode) liveNotif = null
                    collapseToCompact(svc, keepTestAlive = false)
                }
                if (n.text.length > 55) 182 else 156
            }

            IslandSlot.CHARGE -> {
                if (!isTestMode) syncBatterySnapshot(svc)
                val pct = if (isTestMode) testChargePct else batteryPct
                val ma = if (isTestMode) testChargeMa else batteryMa
                expTopSource?.text = "TURBOPOWER HUD$previewTag"
                expTopEq?.setActive(false); expTopEq?.visibility = View.INVISIBLE
                expArtView?.setImageResource(R.drawable.ic_island_bolt)
                expArtView?.setColorFilter(Color.parseColor("#FF34D399"))
                val pad = dp(svc, 12)
                expArtView?.setPadding(pad, pad, pad, pad)
                expTitle?.text = "Battery $pct%  |  ${if (ma > 0) "${ma} mA" else "Charging"}"
                expSub?.text = "Moto G35 5G  |  ${String.format(Locale.US, "%.1f", batteryTempC)} C"

                expProgressGroup?.visibility = View.VISIBLE
                expTimeStart?.text = "0%"
                expTimeEnd?.text = "$pct%"
                val fillW = (dp(svc, 224) * (pct / 100f)).roundToInt().coerceAtLeast(dp(svc, 8))
                expProgressFill?.layoutParams = FrameLayout.LayoutParams(fillW, dp(svc, 4))
                expProgressFill?.requestLayout()

                if (otherSlot != null) {
                    addWeightedPill(svc, row, "Switch Activity", "#FF1E293B", "#FF93C5FD") { expandToCard(svc, otherSlot) }
                }
                addWeightedPill(svc, row, "Battery Saver", "#FF141B26", "#FFE2E8F0") {
                    TileActionEngine.execute(svc, "battery_saver", false)
                    collapseToCompact(svc, keepTestAlive = false)
                }
                178
            }

            IslandSlot.SHIELD -> {
                val armed = TilePrefs.isAppLockArmed(svc)
                expTopSource?.text = "APP LOCK SHIELD$previewTag"
                expTopEq?.setActive(false); expTopEq?.visibility = View.INVISIBLE
                expProgressGroup?.visibility = View.GONE
                expArtView?.setImageResource(R.drawable.ic_island_shield)
                expArtView?.setColorFilter(Color.parseColor("#FF60A5FA"))
                val pad = dp(svc, 12)
                expArtView?.setPadding(pad, pad, pad, pad)
                expTitle?.text = if (armed) "App Lock Armed" else "App Lock Disarmed"
                expSub?.text = "${TilePrefs.getLockedPackages(svc).size} protected apps  |  3s grace"

                addWeightedPill(svc, row, if (armed) "Disarm" else "Arm Shield", if (armed) "#FFEF4444" else "#FF10B981", "#FFFFFFFF") {
                    TileActionEngine.execute(svc, "app_lock_toggle", false)
                    renderExpandedContent(svc, IslandSlot.SHIELD)
                }
                if (otherSlot != null) {
                    addWeightedPill(svc, row, "Switch", "#FF1E293B", "#FF93C5FD") { expandToCard(svc, otherSlot) }
                }
                154
            }

            IslandSlot.QUICK -> renderQuickFallback(svc, row)
        }
    }

    private fun renderQuickFallback(svc: TileDeckAccessibilityService, row: LinearLayout): Int {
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
            collapseToCompact(svc, keepTestAlive = false)
            mainHandler.postDelayed({ svc.takeScreenshotNow() }, 280L)
        }
        addWeightedPill(svc, row, "Lock", "#FF141B26", "#FFFCA5A5") {
            collapseToCompact(svc, keepTestAlive = false)
            svc.lockScreenNow()
        }
        val armed = TilePrefs.isAppLockArmed(svc)
        addWeightedPill(svc, row, if (armed) "Shield ON" else "Shield", if (armed) "#FF10B981" else "#FF141B26", if (armed) "#FF022C22" else "#FFE2E8F0") {
            TileActionEngine.execute(svc, "app_lock_toggle", false)
            renderExpandedContent(svc, IslandSlot.QUICK)
        }
        return 154
    }

    private fun collapseToCompact(svc: TileDeckAccessibilityService, keepTestAlive: Boolean = false) {
        cancelAutoCollapse()
        if (!keepTestAlive && isTestMode) {
            clearTestModeInternal()
        }
        currentMode = IslandMode.COMPACT
        bannerContainer?.visibility = View.GONE
        expandedCol?.visibility = View.GONE
        expTopEq?.setActive(false)
        compactRow?.visibility = View.VISIBLE
        renderCompactAndSecondBall(svc)
        val cfg = DynamicIslandPrefs.load(svc)
        animateMorph(svc, dp(svc, cfg.collapsedWidthDp), dp(svc, cfg.pillHeightDp), dp(svc, cfg.pillHeightDp) / 2f, expanded = false)
        mainHandler.postDelayed({
            if (currentMode == IslandMode.COMPACT) {
                renderCompactAndSecondBall(svc)
            }
        }, 220L)

        if (cfg.hideWhenIdle && !hasContinuousOrActiveContent(svc)) {
            secondBallFrame?.visibility = View.GONE
            rootFrame?.animate()?.alpha(0f)?.setDuration(160L)?.withEndAction {
                if (currentMode == IslandMode.COMPACT && !hasContinuousOrActiveContent(svc)) {
                    rootFrame?.visibility = View.GONE
                }
            }?.start()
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
            duration = 200L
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
        val task = Runnable { collapseToCompact(svc, keepTestAlive = false) }
        autoCollapseTask = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun cancelAutoCollapse() {
        autoCollapseTask?.let { mainHandler.removeCallbacks(it) }
        autoCollapseTask = null
    }

    private fun scheduleGitHubExpire(svc: TileDeckAccessibilityService, delayMs: Long) {
        cancelGitHubExpire()
        val task = Runnable {
            if (currentMode == IslandMode.EXPANDED && currentExpandedSlot == IslandSlot.GITHUB) {
                // User is actively reading it; retry after 5s
                scheduleGitHubExpire(svc, 5000L)
                return@Runnable
            }
            liveGitHub = null
            if (currentMode == IslandMode.COMPACT) {
                showOrUpdate(svc)
            }
        }
        githubExpireTask = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun cancelGitHubExpire() {
        githubExpireTask?.let { mainHandler.removeCallbacks(it) }
        githubExpireTask = null
    }

    private fun scheduleNotifExpire(svc: TileDeckAccessibilityService, delayMs: Long) {
        notifExpireTask?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            if (currentMode == IslandMode.EXPANDED && currentExpandedSlot == IslandSlot.NOTIF) {
                scheduleNotifExpire(svc, 5000L)
                return@Runnable
            }
            liveNotif = null
            if (currentMode == IslandMode.COMPACT) {
                showOrUpdate(svc)
            }
        }
        notifExpireTask = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun scheduleTestExpire(svc: TileDeckAccessibilityService, delayMs: Long) {
        cancelTestExpire()
        val task = Runnable {
            clearTestModeInternal()
            if (currentMode != IslandMode.COMPACT) {
                collapseToCompact(svc, keepTestAlive = false)
            } else {
                showOrUpdate(svc)
            }
        }
        testExpireTask = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun cancelTestExpire() {
        testExpireTask?.let { mainHandler.removeCallbacks(it) }
        testExpireTask = null
    }

    private fun removeViewsInternal() {
        cancelAutoCollapse()
        cancelGitHubExpire()
        cancelTestExpire()
        notifExpireTask?.let { mainHandler.removeCallbacks(it) }
        notifExpireTask = null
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
