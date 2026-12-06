package com.krishna.tiledeck.island

import android.content.Context
import android.os.Build
import android.view.WindowManager
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

data class GitHubRepoItem(
    val fullName: String,
    val name: String,
    val isPrivate: Boolean,
    val defaultBranch: String,
    val pushedAt: String,
    val stars: Int
)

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
    val autoHideSec: Int,               // Auto-hide transient alerts/GitHub/previews (default 5s)
    val showBorder: Boolean,            // Hide boundary by default for seamless punch-hole blend
    val splitSecondBall: Boolean,       // Detached teardrop/second bubble beside main pill
    val stretchMode: String,            // "center", "left", "right"
    val compactStyle: String,           // "waves_audio", "art_waves", "minimal"
    val islandTheme: String,            // "obsidian", "glass", "emerald", "cyber", "sunset"
    val githubEnabled: Boolean,
    val githubUsername: String,         // Profile username e.g. "krishna000627-pixel"
    val githubRepo: String,             // Legacy/pinned primary repo
    val githubToken: String,            // Optional PAT for private repos + 5000 req/hr
    val githubWatchAll: Boolean,        // Monitor all recently pushed repos on profile
    val githubSelectedRepos: Set<String>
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
        val savedRepo = p.getString("github_repo", "krishna000627-pixel/TileDeck") ?: "krishna000627-pixel/TileDeck"
        val defaultUser = savedRepo.substringBefore("/").ifBlank { "krishna000627-pixel" }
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
            autoHideSec = p.getInt("auto_hide_sec", 5).coerceIn(3, 15),
            showBorder = p.getBoolean("show_border", false),
            splitSecondBall = p.getBoolean("split_second_ball", true),
            stretchMode = p.getString("stretch_mode", "center") ?: "center",
            compactStyle = p.getString("compact_style", "waves_audio") ?: "waves_audio",
            islandTheme = p.getString("island_theme", "obsidian") ?: "obsidian",
            githubEnabled = p.getBoolean("github_enabled", false),
            githubUsername = p.getString("github_username", defaultUser) ?: defaultUser,
            githubRepo = savedRepo,
            githubToken = p.getString("github_token", "") ?: "",
            githubWatchAll = p.getBoolean("github_watch_all", true),
            githubSelectedRepos = p.getStringSet("github_selected_repos", emptySet())?.toSet() ?: emptySet()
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
    fun setAutoHideSec(context: Context, value: Int) = prefs(context).edit().putInt("auto_hide_sec", value.coerceIn(3, 15)).apply()
    fun setShowBorder(context: Context, value: Boolean) = prefs(context).edit().putBoolean("show_border", value).apply()
    fun setSplitSecondBall(context: Context, value: Boolean) = prefs(context).edit().putBoolean("split_second_ball", value).apply()
    fun setStretchMode(context: Context, value: String) = prefs(context).edit().putString("stretch_mode", value).apply()
    fun setCompactStyle(context: Context, value: String) = prefs(context).edit().putString("compact_style", value).apply()
    fun setIslandTheme(context: Context, value: String) = prefs(context).edit().putString("island_theme", value).apply()
    fun setGitHubEnabled(context: Context, value: Boolean) = prefs(context).edit().putBoolean("github_enabled", value).apply()
    fun setGitHubUsername(context: Context, value: String) = prefs(context).edit().putString("github_username", value.trim().removePrefix("@")).apply()
    fun setGitHubRepo(context: Context, value: String) = prefs(context).edit().putString("github_repo", value.trim()).apply()
    fun setGitHubToken(context: Context, value: String) = prefs(context).edit().putString("github_token", value.trim()).apply()
    fun setGitHubWatchAll(context: Context, value: Boolean) = prefs(context).edit().putBoolean("github_watch_all", value).apply()

    fun toggleGitHubSelectedRepo(context: Context, fullName: String, selected: Boolean): Set<String> {
        val current = load(context).githubSelectedRepos.toMutableSet()
        if (selected) current.add(fullName) else current.remove(fullName)
        prefs(context).edit().putStringSet("github_selected_repos", current).apply()
        return current
    }

    fun saveCachedProfileRepos(context: Context, repos: List<GitHubRepoItem>) {
        val arr = JSONArray()
        repos.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("fullName", r.fullName)
                    put("name", r.name)
                    put("isPrivate", r.isPrivate)
                    put("defaultBranch", r.defaultBranch)
                    put("pushedAt", r.pushedAt)
                    put("stars", r.stars)
                }
            )
        }
        prefs(context).edit().putString("github_cached_repos", arr.toString()).apply()
    }

    fun getCachedProfileRepos(context: Context): List<GitHubRepoItem> {
        val raw = prefs(context).getString("github_cached_repos", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        GitHubRepoItem(
                            fullName = o.optString("fullName"),
                            name = o.optString("name"),
                            isPrivate = o.optBoolean("isPrivate", false),
                            defaultBranch = o.optString("defaultBranch", "main"),
                            pushedAt = o.optString("pushedAt", ""),
                            stars = o.optInt("stars", 0)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun isGitHubConfigured(context: Context): Boolean {
        val c = load(context)
        return c.githubToken.isNotBlank() || (c.githubEnabled && c.githubUsername.isNotBlank())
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
