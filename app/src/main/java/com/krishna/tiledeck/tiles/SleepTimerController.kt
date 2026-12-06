package com.krishna.tiledeck.tiles

import android.content.ComponentName
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.view.KeyEvent
import android.widget.Toast
import com.krishna.tiledeck.accessibility.TileDeckAccessibilityService
import com.krishna.tiledeck.data.TilePrefs
import kotlin.math.ceil

/**
 * Real working non-root Sleep Timer engine for TileDeck v30.
 * Cycles Off -> 10m -> 15m -> 30m -> 45m -> 60m -> Off.
 * Updates the QS tile subtitle live and pauses media (+ optionally locks screen) on expiry.
 */
object SleepTimerController {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val presetsMinutes = listOf(0, 10, 15, 30, 45, 60)

    @Volatile private var appContext: Context? = null
    @Volatile private var endElapsedMs: Long = 0L
    @Volatile private var selectedMinutes: Int = 0

    private val tickRunnable = object : Runnable {
        override fun run() {
            val ctx = appContext ?: return
            val end = endElapsedMs
            if (end <= 0L) return

            val remainingMs = end - SystemClock.elapsedRealtime()
            if (remainingMs <= 0L) {
                triggerExpiry(ctx)
                return
            }

            val minsLeft = ceil(remainingMs / 60_000.0).toInt().coerceAtLeast(1)
            val sub = if (remainingMs < 60_000L) "<1m left" else "${minsLeft}m left"
            TilePrefs.setTileActive(ctx, "sleep_timer", true)
            TilePrefs.setSubtitle(ctx, "sleep_timer", sub)
            requestTileRefresh(ctx)

            val delayMs = if (remainingMs <= 65_000L) 10_000L else 30_000L
            mainHandler.postDelayed(this, delayMs)
        }
    }

    fun isRunning(): Boolean = endElapsedMs > SystemClock.elapsedRealtime()

    fun remainingMinutes(): Int {
        val rem = endElapsedMs - SystemClock.elapsedRealtime()
        return if (rem <= 0L) 0 else ceil(rem / 60_000.0).toInt().coerceAtLeast(1)
    }

    fun selectedPresetMinutes(): Int = if (isRunning()) selectedMinutes else 0

    fun cyclePreset(context: Context, dryRun: Boolean): TileExecutionResult {
        val currentIdx = if (isRunning()) {
            presetsMinutes.indexOf(selectedMinutes).takeIf { it >= 0 } ?: 0
        } else {
            0
        }
        val nextMinutes = presetsMinutes[(currentIdx + 1) % presetsMinutes.size]
        if (dryRun) {
            val active = nextMinutes > 0
            val sub = if (active) "${nextMinutes}m left" else "Off"
            return TileExecutionResult(active, sub, true, "OK (Real Sleep Timer: Off/10/15/30/45/60m)")
        }
        return setDurationMinutes(context, nextMinutes)
    }

    fun setDurationMinutes(context: Context, minutes: Int): TileExecutionResult {
        val app = context.applicationContext
        appContext = app
        mainHandler.removeCallbacks(tickRunnable)

        if (minutes <= 0) {
            endElapsedMs = 0L
            selectedMinutes = 0
            TilePrefs.setTileActive(app, "sleep_timer", false)
            TilePrefs.setSubtitle(app, "sleep_timer", "Off")
            requestTileRefresh(app)
            return TileExecutionResult(false, "Off", true, "Sleep Timer cancelled")
        }

        selectedMinutes = minutes
        endElapsedMs = SystemClock.elapsedRealtime() + minutes * 60_000L
        val sub = "${minutes}m left"
        TilePrefs.setTileActive(app, "sleep_timer", true)
        TilePrefs.setSubtitle(app, "sleep_timer", sub)
        requestTileRefresh(app)
        mainHandler.postDelayed(tickRunnable, 30_000L)
        return TileExecutionResult(true, sub, true, "Sleep Timer armed for ${minutes}m")
    }

    private fun triggerExpiry(context: Context) {
        mainHandler.removeCallbacks(tickRunnable)
        endElapsedMs = 0L
        selectedMinutes = 0
        TilePrefs.setTileActive(context, "sleep_timer", false)
        TilePrefs.setSubtitle(context, "sleep_timer", "Done")
        requestTileRefresh(context)

        // 1. Pause active media cleanly via KeyEvent + transient audio focus steal
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setOnAudioFocusChangeListener { }
                    .build()
                am.requestAudioFocus(req)
                mainHandler.postDelayed({ runCatching { am.abandonAudioFocusRequest(req) } }, 1200L)
            }
        }

        // 2. Optionally lock screen via Accessibility if enabled
        if (TilePrefs.isSleepTimerLockScreen(context)) {
            mainHandler.postDelayed({
                runCatching { TileDeckAccessibilityService.instance?.lockScreenNow() }
            }, 600L)
        }

        mainHandler.post {
            Toast.makeText(context, "Sleep Timer finished - media paused", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestTileRefresh(context: Context) {
        runCatching {
            val cn = ComponentName(context.packageName, "${context.packageName}.tiles.SleepTimerTileService")
            TileService.requestListeningState(context, cn)
        }
    }
}
