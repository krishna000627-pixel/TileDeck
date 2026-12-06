package com.krishna.tiledeck.essentials

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.krishna.tiledeck.tiles.TileActionEngine

/**
 * Core non-root Essentials engine powering Status Bar Icon Blacklist, Clock Seconds,
 * Rear LED Flash Pulse on notifications, and Dynamic Per-App Night Light.
 */
object EssentialsEngine {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var nightLightForcedByApp = false
    private var lastFlashMs = 0L

    fun applyStatusBarBlacklist(context: Context, hiddenSlots: Set<String>): Boolean {
        if (!TileActionEngine.hasWriteSecureSettings(context)) return false
        return runCatching {
            val value = hiddenSlots.joinToString(",")
            Settings.Secure.putString(context.contentResolver, "icon_blacklist", value.ifEmpty { null })
            true
        }.getOrDefault(false)
    }

    fun applyClockSeconds(context: Context, enabled: Boolean): Boolean {
        if (!TileActionEngine.hasWriteSecureSettings(context)) return false
        EssentialsPrefs.setClockSeconds(context, enabled)
        return runCatching {
            Settings.Secure.putInt(context.contentResolver, "clock_seconds", if (enabled) 1 else 0)
            true
        }.getOrDefault(false)
    }

    fun applyAlwaysOnDisplay(context: Context, enabled: Boolean): Boolean {
        if (!TileActionEngine.hasWriteSecureSettings(context)) return false
        return runCatching {
            Settings.Secure.putInt(context.contentResolver, "doze_always_on", if (enabled) 1 else 0)
            true
        }.getOrDefault(false)
    }

    fun setAnimationScale(context: Context, scale: Float): Boolean {
        if (!TileActionEngine.hasWriteSecureSettings(context)) return false
        return runCatching {
            Settings.Global.putFloat(context.contentResolver, Settings.Global.WINDOW_ANIMATION_SCALE, scale)
            Settings.Global.putFloat(context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, scale)
            Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
            true
        }.getOrDefault(false)
    }

    fun setPrivateDnsPreset(context: Context, mode: String, host: String): Boolean {
        if (!TileActionEngine.hasWriteSecureSettings(context)) return false
        return runCatching {
            if (host.isNotEmpty()) {
                Settings.Global.putString(context.contentResolver, "private_dns_specifier", host)
            }
            Settings.Global.putString(context.contentResolver, "private_dns_mode", mode)
            true
        }.getOrDefault(false)
    }

    fun triggerFlashPulse(context: Context, forcePreview: Boolean = false) {
        val cfg = EssentialsPrefs.load(context)
        if (!forcePreview && !cfg.flashOnNotif) return
        val now = System.currentTimeMillis()
        if (!forcePreview && now - lastFlashMs < 2500L) return
        lastFlashMs = now

        runCatching {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val rearId = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            } ?: return

            cm.setTorchMode(rearId, true)
            mainHandler.postDelayed({ runCatching { cm.setTorchMode(rearId, false) } }, 120L)
            mainHandler.postDelayed({ runCatching { cm.setTorchMode(rearId, true) } }, 260L)
            mainHandler.postDelayed({ runCatching { cm.setTorchMode(rearId, false) } }, 380L)
        }
    }

    fun onForegroundAppChanged(context: Context, pkg: String) {
        val cfg = EssentialsPrefs.load(context)
        if (!cfg.dynamicNightLight || !TileActionEngine.hasWriteSecureSettings(context)) return
        val shouldWarm = pkg in cfg.nightLightPackages
        if (shouldWarm && !nightLightForcedByApp) {
            nightLightForcedByApp = true
            runCatching { Settings.Secure.putInt(context.contentResolver, "night_display_activated", 1) }
        } else if (!shouldWarm && nightLightForcedByApp) {
            nightLightForcedByApp = false
            runCatching { Settings.Secure.putInt(context.contentResolver, "night_display_activated", 0) }
        }
    }
}
