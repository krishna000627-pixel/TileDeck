package com.krishna.tiledeck.island

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.krishna.tiledeck.accessibility.TileDeckAccessibilityService
import com.krishna.tiledeck.data.TilePrefs
import com.krishna.tiledeck.tiles.TileActionEngine
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Hardware-calibrated 120Hz Dynamic Island rendered via TYPE_ACCESSIBILITY_OVERLAY
 * (zero SYSTEM_ALERT_WINDOW permission required) tailored for Motorola Moto G35 5G.
 */
object DynamicIslandController {

    private enum class IslandMode { COMPACT, BANNER, EXPANDED }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var serviceRef: TileDeckAccessibilityService? = null
    private var windowManager: WindowManager? = null
    private var rootFrame: FrameLayout? = null
    private var pillBg: GradientDrawable? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var compactRow: LinearLayout? = null
    private var compactLeftText: TextView? = null
    private var compactRightText: TextView? = null

    private var bannerRow: LinearLayout? = null
    private var bannerTitle: TextView? = null
    private var bannerSub: TextView? = null

    private var expandedCol: LinearLayout? = null
    private var expArtView: ImageView? = null
    private var expTitle: TextView? = null
    private var expSub: TextView? = null
    private var expPrimaryRow: LinearLayout? = null

    private var currentMode = IslandMode.COMPACT
    private var currentWidthPx = 0
    private var currentHeightPx = 0
    private var currentRadiusPx = 0f
    private var sizeAnimator: ValueAnimator? = null
    private var autoCollapseTask: Runnable? = null

    private var liveMedia: IslandMediaState? = null
    private var liveNotif: IslandNotifState? = null
    private var isCharging = false
    private var batteryPct = 100
    private var batteryMa = 0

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
            val label = if (connected) "Charging $batteryPct%" else "Unplugged $batteryPct%"
            val sub = if (connected && batteryMa > 0) "${batteryMa} mA active" else "Battery mode"
            showBanner(label, sub, 3200L)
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
            } else {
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
            showBanner("${notif.appLabel} - ${notif.title}", notif.text, 4000L)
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
                        title = "Midnight Drive (Preview)",
                        artist = "Echo Music - 120Hz Island",
                        isPlaying = true,
                        art = null
                    )
                    expandToCard(svc)
                }
                "notif" -> {
                    liveNotif = IslandNotifState(
                        packageName = context.packageName,
                        appLabel = "Telegram",
                        title = "TileDeck Preview",
                        text = "Dynamic Island aligned to Moto G35 cutout",
                        contentIntent = null
                    )
                    showBanner("Telegram - TileDeck Preview", "Dynamic Island aligned to Moto G35 cutout", 4200L)
                }
                "charge" -> {
                    isCharging = true
                    syncBatterySnapshot(svc)
                    showBanner("TurboPower $batteryPct%", "Charging active - Moto G35 5G", 3500L)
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
            setColor(Color.parseColor("#FF050608"))
            setStroke(dp(svc, 1), Color.parseColor("#FF243044"))
            cornerRadius = dp(svc, 16).toFloat()
        }
        pillBg = bg

        val frame = FrameLayout(svc).apply {
            background = bg
            elevation = dp(svc, 10).toFloat()
            clipToOutline = true
            setOnClickListener {
                when (currentMode) {
                    IslandMode.COMPACT, IslandMode.BANNER -> expandToCard(svc)
                    IslandMode.EXPANDED -> collapseToCompact(svc)
                }
            }
            setOnLongClickListener {
                if (currentMode == IslandMode.EXPANDED) collapseToCompact(svc) else expandToCard(svc)
                true
            }
        }

        // 1. Compact Row (left wing + center punch-hole gap + right wing)
        val cRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(svc, 10), 0, dp(svc, 10), 0)
        }
        val leftTxt = TextView(svc).apply {
            setTextColor(Color.parseColor("#FF34D399"))
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            maxLines = 1
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }
        val holeSpacer = View(svc)
        val rightTxt = TextView(svc).apply {
            setTextColor(Color.parseColor("#FFE2E8F0"))
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            maxLines = 1
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        cRow.addView(leftTxt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        cRow.addView(holeSpacer, LinearLayout.LayoutParams(dp(svc, 30), dp(svc, 1)))
        cRow.addView(rightTxt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        compactRow = cRow
        compactLeftText = leftTxt
        compactRightText = rightTxt

        // 2. Banner Row (live notification or charging toast)
        val bRow = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(svc, 16), dp(svc, 8), dp(svc, 16), dp(svc, 8))
            visibility = View.GONE
        }
        val bTitle = TextView(svc).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            setTypeface(Typeface.DEFAULT_BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val bSub = TextView(svc).apply {
            setTextColor(Color.parseColor("#FF94A3B8"))
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        bRow.addView(bTitle)
        bRow.addView(bSub)
        bannerRow = bRow
        bannerTitle = bTitle
        bannerSub = bSub

        // 3. Expanded Interactive Card
        val eCol = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(svc, 16), dp(svc, 14), dp(svc, 16), dp(svc, 12))
            visibility = View.GONE
        }
        val headerRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val art = ImageView(svc).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF111827"))
                cornerRadius = dp(svc, 10).toFloat()
            }
            clipToOutline = true
            visibility = View.GONE
        }
        val textCol = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(svc, 10), 0, dp(svc, 6), 0)
        }
        val eTitle = TextView(svc).apply {
            setTextColor(Color.WHITE)
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val eSub = TextView(svc).apply {
            setTextColor(Color.parseColor("#FF94A3B8"))
            textSize = 11.5f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(eTitle)
        textCol.addView(eSub)

        val closeBtn = makeActionChip(svc, "X", "#FF1E293B", "#FFCBD5E1") {
            collapseToCompact(svc)
        }
        headerRow.addView(art, LinearLayout.LayoutParams(dp(svc, 44), dp(svc, 44)))
        headerRow.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(closeBtn)

        val actionsRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(svc, 12), 0, 0)
        }
        eCol.addView(headerRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        eCol.addView(actionsRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        expandedCol = eCol
        expArtView = art
        expTitle = eTitle
        expSub = eSub
        expPrimaryRow = actionsRow

        frame.addView(cRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        frame.addView(bRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        frame.addView(eCol, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        rootFrame = frame
    }

    private fun renderCompactContent(svc: TileDeckAccessibilityService) {
        val cfg = DynamicIslandPrefs.load(svc)
        val m = liveMedia
        when {
            cfg.showMedia && m != null && m.isPlaying -> {
                compactLeftText?.text = "PLAY"
                compactLeftText?.setTextColor(Color.parseColor("#FF34D399"))
                compactRightText?.text = "|||"
                compactRightText?.setTextColor(Color.parseColor("#FF34D399"))
            }
            cfg.showCharging && isCharging -> {
                compactLeftText?.text = "CHG"
                compactLeftText?.setTextColor(Color.parseColor("#FF34D399"))
                compactRightText?.text = "$batteryPct%"
                compactRightText?.setTextColor(Color.parseColor("#FF34D399"))
            }
            TilePrefs.isAppLockArmed(svc) -> {
                compactLeftText?.text = "LOCK"
                compactLeftText?.setTextColor(Color.parseColor("#FF60A5FA"))
                compactRightText?.text = "ON"
                compactRightText?.setTextColor(Color.parseColor("#FF94A3B8"))
            }
            else -> {
                compactLeftText?.text = ""
                compactRightText?.text = ""
            }
        }
    }

    private fun showBanner(title: String, sub: String, durationMs: Long) {
        val svc = serviceRef ?: return
        currentMode = IslandMode.BANNER
        rootFrame?.visibility = View.VISIBLE
        compactRow?.visibility = View.GONE
        expandedCol?.visibility = View.GONE
        bannerRow?.visibility = View.VISIBLE
        bannerTitle?.text = title
        bannerSub?.text = sub
        animateSize(svc, dp(svc, 308), dp(svc, 54), dp(svc, 27).toFloat())
        scheduleAutoCollapse(svc, durationMs)
    }

    private fun expandToCard(svc: TileDeckAccessibilityService) {
        currentMode = IslandMode.EXPANDED
        rootFrame?.visibility = View.VISIBLE
        compactRow?.visibility = View.GONE
        bannerRow?.visibility = View.GONE
        expandedCol?.visibility = View.VISIBLE
        renderExpandedContent(svc)
        animateSize(svc, dp(svc, 338), dp(svc, 134), dp(svc, 28).toFloat())
        scheduleAutoCollapse(svc, 8500L)
    }

    private fun renderExpandedContent(svc: TileDeckAccessibilityService) {
        val row = expPrimaryRow ?: return
        row.removeAllViews()
        val m = liveMedia
        val n = liveNotif
        val recentNotif = n != null && (System.currentTimeMillis() - n.timestampMs) < 15_000L

        when {
            m != null -> {
                expTitle?.text = m.title
                expSub?.text = m.artist
                if (m.art != null) {
                    expArtView?.setImageBitmap(m.art)
                    expArtView?.visibility = View.VISIBLE
                } else {
                    expArtView?.visibility = View.GONE
                }
                addWeightedChip(svc, row, "Prev", "#FF1E293B", "#FFE2E8F0") {
                    TileDeckNotificationListener.instance?.skipPrev()
                        ?: TileActionEngine.execute(svc, "media_prev", false)
                }
                addWeightedChip(svc, row, if (m.isPlaying) "Pause" else "Play", "#FF10B981", "#FF052E16") {
                    TileDeckNotificationListener.instance?.togglePlayPause()
                        ?: TileActionEngine.execute(svc, "media_play_pause", false)
                }
                addWeightedChip(svc, row, "Next", "#FF1E293B", "#FFE2E8F0") {
                    TileDeckNotificationListener.instance?.skipNext()
                        ?: TileActionEngine.execute(svc, "media_next", false)
                }
                addWeightedChip(svc, row, "Open", "#FF1E293B", "#FF93C5FD") {
                    TileDeckNotificationListener.instance?.openActivePlayer(svc)
                    collapseToCompact(svc)
                }
            }
            recentNotif && n != null -> {
                expArtView?.visibility = View.GONE
                expTitle?.text = "${n.appLabel} - ${n.title}"
                expSub?.text = n.text
                addWeightedChip(svc, row, "Open App", "#FF10B981", "#FF052E16") {
                    runCatching {
                        n.contentIntent?.send() ?: svc.packageManager.getLaunchIntentForPackage(n.packageName)?.let {
                            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            svc.startActivity(it)
                        }
                    }
                    collapseToCompact(svc)
                }
                addWeightedChip(svc, row, "Dismiss", "#FF1E293B", "#FFE2E8F0") {
                    liveNotif = null
                    collapseToCompact(svc)
                }
            }
            else -> {
                expArtView?.visibility = View.GONE
                syncBatterySnapshot(svc)
                expTitle?.text = "TileDeck Island - $batteryPct%"
                expSub?.text = if (isCharging) "Charging active (${batteryMa} mA)" else "Quick Controls - Moto G35 5G"
                addWeightedChip(svc, row, "Torch", "#FF1E293B", "#FFE2E8F0") {
                    TileActionEngine.execute(svc, "torch_toggle", false)
                }
                addWeightedChip(svc, row, "Shot", "#FF1E293B", "#FFE2E8F0") {
                    collapseToCompact(svc)
                    mainHandler.postDelayed({ svc.takeScreenshotNow() }, 280L)
                }
                addWeightedChip(svc, row, "Lock", "#FF1E293B", "#FFFCA5A5") {
                    collapseToCompact(svc)
                    svc.lockScreenNow()
                }
                val armed = TilePrefs.isAppLockArmed(svc)
                addWeightedChip(svc, row, if (armed) "Shield ON" else "Shield", if (armed) "#FF10B981" else "#FF1E293B", if (armed) "#FF052E16" else "#FFE2E8F0") {
                    TileActionEngine.execute(svc, "app_lock_toggle", false)
                    renderExpandedContent(svc)
                }
            }
        }
    }

    private fun collapseToCompact(svc: TileDeckAccessibilityService) {
        cancelAutoCollapse()
        currentMode = IslandMode.COMPACT
        bannerRow?.visibility = View.GONE
        expandedCol?.visibility = View.GONE
        compactRow?.visibility = View.VISIBLE
        renderCompactContent(svc)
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
            duration = 280L
            interpolator = OvershootInterpolator(0.85f)
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val w = (startW + (targetW - startW) * f).roundToInt().coerceAtLeast(dp(svc, 64))
                val h = (startH + (targetH - startH) * f).roundToInt().coerceAtLeast(dp(svc, 22))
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
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            batteryPct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
            batteryMa = abs(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) / 1000)
        }
    }

    private fun makeActionChip(context: Context, text: String, bgHex: String, fgHex: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            this.text = text
            setTextColor(Color.parseColor(fgHex))
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(context, 10), dp(context, 7), dp(context, 10), dp(context, 7))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(context, 12).toFloat()
            }
            setOnClickListener { onClick() }
        }
    }

    private fun addWeightedChip(context: Context, parent: LinearLayout, text: String, bgHex: String, fgHex: String, onClick: () -> Unit) {
        val chip = makeActionChip(context, text, bgHex, fgHex, onClick)
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(context, 6)
        }
        parent.addView(chip, lp)
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()
}
