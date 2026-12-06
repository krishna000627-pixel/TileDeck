package com.krishna.tiledeck.essentials

import android.content.Context

data class EssentialsConfig(
    val edgeLightingEnabled: Boolean,
    val edgeStyle: String, // "emerald", "cyber", "sunset", "white"
    val edgeStrokeDp: Int,
    val edgeCornerDp: Int,
    val flashOnNotif: Boolean,
    val dynamicNightLight: Boolean,
    val nightLightPackages: Set<String>,
    val clockSeconds: Boolean,
    val hiddenStatusIcons: Set<String>
)

object EssentialsPrefs {
    private const val PREF_NAME = "tiledeck_essentials_v21"

    val statusBarSlots: List<Pair<String, String>> = listOf(
        "bluetooth" to "Bluetooth",
        "alarm_clock" to "Alarm Clock",
        "nfc" to "NFC",
        "headset" to "Headset",
        "volume" to "Volume / Vibrate",
        "wifi" to "Wi-Fi",
        "mobile" to "Mobile / 5G",
        "battery" to "Battery Icon"
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): EssentialsConfig {
        val p = prefs(context)
        return EssentialsConfig(
            edgeLightingEnabled = p.getBoolean("edge_enabled", false),
            edgeStyle = p.getString("edge_style", "cyber") ?: "cyber",
            edgeStrokeDp = p.getInt("edge_stroke_dp", 6),
            edgeCornerDp = p.getInt("edge_corner_dp", 36), // Calibrated for Moto G35 5G display corners
            flashOnNotif = p.getBoolean("flash_notif", false),
            dynamicNightLight = p.getBoolean("dyn_night_light", false),
            nightLightPackages = p.getStringSet("night_pkgs", emptySet())?.toSet() ?: emptySet(),
            clockSeconds = p.getBoolean("clock_seconds", false),
            hiddenStatusIcons = p.getStringSet("hidden_icons", emptySet())?.toSet() ?: emptySet()
        )
    }

    fun setEdgeLightingEnabled(context: Context, on: Boolean) = prefs(context).edit().putBoolean("edge_enabled", on).apply()
    fun setEdgeStyle(context: Context, style: String) = prefs(context).edit().putString("edge_style", style).apply()
    fun setEdgeStrokeDp(context: Context, dp: Int) = prefs(context).edit().putInt("edge_stroke_dp", dp.coerceIn(3, 14)).apply()
    fun setEdgeCornerDp(context: Context, dp: Int) = prefs(context).edit().putInt("edge_corner_dp", dp.coerceIn(16, 52)).apply()
    fun setFlashOnNotif(context: Context, on: Boolean) = prefs(context).edit().putBoolean("flash_notif", on).apply()
    fun setDynamicNightLight(context: Context, on: Boolean) = prefs(context).edit().putBoolean("dyn_night_light", on).apply()
    fun setClockSeconds(context: Context, on: Boolean) = prefs(context).edit().putBoolean("clock_seconds", on).apply()

    fun toggleHiddenStatusIcon(context: Context, slot: String, hide: Boolean): Set<String> {
        val next = load(context).hiddenStatusIcons.toMutableSet()
        if (hide) next.add(slot) else next.remove(slot)
        prefs(context).edit().putStringSet("hidden_icons", next).apply()
        return next
    }

    fun clearHiddenStatusIcons(context: Context) {
        prefs(context).edit().putStringSet("hidden_icons", emptySet()).apply()
    }

    fun toggleNightLightPackage(context: Context, pkg: String, enabled: Boolean) {
        val next = load(context).nightLightPackages.toMutableSet()
        if (enabled) next.add(pkg) else next.remove(pkg)
        prefs(context).edit().putStringSet("night_pkgs", next).apply()
    }
}
