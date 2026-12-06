package com.krishna.tiledeck.island

import android.content.Context
import android.os.Build
import android.view.WindowManager
import kotlin.math.roundToInt

data class IslandConfig(
    val enabled: Boolean,
    val offsetYDp: Int,
    val offsetXDp: Int,
    val pillHeightDp: Int,
    val collapsedWidthDp: Int,
    val showMedia: Boolean,
    val showNotifications: Boolean,
    val showCharging: Boolean,
    val hideInLandscape: Boolean,
    val hideWhenIdle: Boolean,
    val splitSecondBall: Boolean,       // Detached teardrop/second bubble beside main pill
    val stretchMode: String,            // "center", "left", "right"
    val compactStyle: String,           // "waves_audio", "art_waves", "telemetry", "minimal"
    val islandTheme: String,            // "obsidian", "glass", "emerald", "cyber", "sunset"
    val githubEnabled: Boolean,
    val githubRepo: String,             // e.g. "krishna000627-pixel/TileDeck"
    val githubToken: String             // Optional PAT for private repos / 5000 req/hr
)

object DynamicIslandPrefs {
    private const val PREF_NAME = "tiledeck_island_v19"

    // Calibrated defaults for Motorola Moto G35 5G (6.72" FHD+ 1080x2400, 392ppi, center punch-hole)
    const val MOTO_G35_Y_DP = 8
    const val MOTO_G35_X_DP = 0
    const val MOTO_G35_HEIGHT_DP = 32
    const val MOTO_G35_WIDTH_DP = 132

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): IslandConfig {
        val p = prefs(context)
        return IslandConfig(
            enabled = p.getBoolean("enabled", false),
            offsetYDp = p.getInt("offset_y_dp", MOTO_G35_Y_DP),
            offsetXDp = p.getInt("offset_x_dp", MOTO_G35_X_DP),
            pillHeightDp = p.getInt("pill_height_dp", MOTO_G35_HEIGHT_DP),
            collapsedWidthDp = p.getInt("collapsed_width_dp", MOTO_G35_WIDTH_DP),
            showMedia = p.getBoolean("show_media", true),
            showNotifications = p.getBoolean("show_notifs", true),
            showCharging = p.getBoolean("show_charging", true),
            hideInLandscape = p.getBoolean("hide_landscape", true),
            hideWhenIdle = p.getBoolean("hide_idle", false),
            splitSecondBall = p.getBoolean("split_second_ball", true),
            stretchMode = p.getString("stretch_mode", "center") ?: "center",
            compactStyle = p.getString("compact_style", "waves_audio") ?: "waves_audio",
            islandTheme = p.getString("island_theme", "obsidian") ?: "obsidian",
            githubEnabled = p.getBoolean("github_enabled", false),
            githubRepo = p.getString("github_repo", "krishna000627-pixel/TileDeck") ?: "krishna000627-pixel/TileDeck",
            githubToken = p.getString("github_token", "") ?: ""
        )
    }

    fun setEnabled(context: Context, value: Boolean) = prefs(context).edit().putBoolean("enabled", value).apply()
    fun setOffsetYDp(context: Context, value: Int) = prefs(context).edit().putInt("offset_y_dp", value.coerceIn(-16, 48)).apply()
    fun setOffsetXDp(context: Context, value: Int) = prefs(context).edit().putInt("offset_x_dp", value.coerceIn(-48, 48)).apply()
    fun setPillHeightDp(context: Context, value: Int) = prefs(context).edit().putInt("pill_height_dp", value.coerceIn(24, 46)).apply()
    fun setCollapsedWidthDp(context: Context, value: Int) = prefs(context).edit().putInt("collapsed_width_dp", value.coerceIn(96, 196)).apply()
    fun setShowMedia(context: Context, value: Boolean) = prefs(context).edit().putBoolean("show_media", value).apply()
    fun setShowNotifications(context: Context, value: Boolean) = prefs(context).edit().putBoolean("show_notifs", value).apply()
    fun setShowCharging(context: Context, value: Boolean) = prefs(context).edit().putBoolean("show_charging", value).apply()
    fun setHideInLandscape(context: Context, value: Boolean) = prefs(context).edit().putBoolean("hide_landscape", value).apply()
    fun setHideWhenIdle(context: Context, value: Boolean) = prefs(context).edit().putBoolean("hide_idle", value).apply()
    fun setSplitSecondBall(context: Context, value: Boolean) = prefs(context).edit().putBoolean("split_second_ball", value).apply()
    fun setStretchMode(context: Context, value: String) = prefs(context).edit().putString("stretch_mode", value).apply()
    fun setCompactStyle(context: Context, value: String) = prefs(context).edit().putString("compact_style", value).apply()
    fun setIslandTheme(context: Context, value: String) = prefs(context).edit().putString("island_theme", value).apply()
    fun setGitHubEnabled(context: Context, value: Boolean) = prefs(context).edit().putBoolean("github_enabled", value).apply()
    fun setGitHubRepo(context: Context, value: String) = prefs(context).edit().putString("github_repo", value.trim()).apply()
    fun setGitHubToken(context: Context, value: String) = prefs(context).edit().putString("github_token", value.trim()).apply()

    fun isGitHubConfigured(context: Context): Boolean {
        val c = load(context)
        return c.githubToken.isNotBlank() && c.githubRepo.contains("/")
    }

    fun resetMotoG35Preset(context: Context) {
        prefs(context).edit()
            .putInt("offset_y_dp", MOTO_G35_Y_DP)
            .putInt("offset_x_dp", MOTO_G35_X_DP)
            .putInt("pill_height_dp", MOTO_G35_HEIGHT_DP)
            .putInt("collapsed_width_dp", MOTO_G35_WIDTH_DP)
            .putString("stretch_mode", "center")
            .apply()
    }

    fun autoCalibrateFromCutout(context: Context): String {
        val density = context.resources.displayMetrics.density
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            val metrics = wm?.maximumWindowMetrics
            val cutout = metrics?.windowInsets?.displayCutout
            val topRect = cutout?.boundingRectTop
            if (topRect != null && topRect.height() > 0) {
                val screenW = metrics.bounds.width()
                val cutoutCenterX = topRect.centerX()
                val xOffsetDp = ((cutoutCenterX - screenW / 2f) / density).roundToInt().coerceIn(-48, 48)
                val cutoutTopDp = (topRect.top / density).roundToInt()
                val cutoutHeightDp = (topRect.height() / density).roundToInt()
                val targetHeight = (cutoutHeightDp + 4).coerceIn(28, 40)
                val targetY = (cutoutTopDp - 2).coerceIn(2, 24)
                prefs(context).edit()
                    .putInt("offset_y_dp", targetY)
                    .putInt("offset_x_dp", xOffsetDp)
                    .putInt("pill_height_dp", targetHeight)
                    .putInt("collapsed_width_dp", MOTO_G35_WIDTH_DP)
                    .apply()
                return "Locked to cutout: Y=${targetY}dp, H=${targetHeight}dp, X=${xOffsetDp}dp (${topRect.width()}x${topRect.height()}px)"
            }
        }
        resetMotoG35Preset(context)
        return "Applied Moto G35 5G preset (Y=${MOTO_G35_Y_DP}dp, H=${MOTO_G35_HEIGHT_DP}dp, W=${MOTO_G35_WIDTH_DP}dp)"
    }
}
