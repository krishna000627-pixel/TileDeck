package com.krishna.tiledeck.speed

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SpeedMeterConfig(
    val enabled: Boolean,
    val statusBarIcon: Boolean,      // Crisp live KB/s or MB/s icon in Android Status Bar
    val floatingPill: Boolean,       // Independent draggable mini pill (NOT on Dynamic Island)
    val showUpDown: Boolean,         // Show both DL + UL vs compact total
    val hideWhenZero: Boolean,       // Hide floating pill when speed < 1 KB/s
    val hideInLandscape: Boolean,    // Auto-hide floating pill in landscape games/video
    val pillPosition: String,        // "top_left", "top_right", "bottom_right", "custom"
    val customXDp: Int,
    val customYDp: Int
)

object SpeedMeterPrefs {
    private const val PREF_NAME = "tiledeck_speed_meter_v24"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): SpeedMeterConfig {
        val p = prefs(context)
        return SpeedMeterConfig(
            enabled = p.getBoolean("enabled", false),
            statusBarIcon = p.getBoolean("status_bar_icon", true),
            floatingPill = p.getBoolean("floating_pill", true),
            showUpDown = p.getBoolean("show_up_down", true),
            hideWhenZero = p.getBoolean("hide_when_zero", false),
            hideInLandscape = p.getBoolean("hide_landscape", true),
            pillPosition = p.getString("pill_pos", "top_left") ?: "top_left",
            customXDp = p.getInt("custom_x_dp", 12),
            customYDp = p.getInt("custom_y_dp", 42)
        )
    }

    fun setEnabled(context: Context, value: Boolean) = prefs(context).edit().putBoolean("enabled", value).apply()
    fun setStatusBarIcon(context: Context, value: Boolean) = prefs(context).edit().putBoolean("status_bar_icon", value).apply()
    fun setFloatingPill(context: Context, value: Boolean) = prefs(context).edit().putBoolean("floating_pill", value).apply()
    fun setShowUpDown(context: Context, value: Boolean) = prefs(context).edit().putBoolean("show_up_down", value).apply()
    fun setHideWhenZero(context: Context, value: Boolean) = prefs(context).edit().putBoolean("hide_when_zero", value).apply()
    fun setHideInLandscape(context: Context, value: Boolean) = prefs(context).edit().putBoolean("hide_landscape", value).apply()
    fun setPillPosition(context: Context, value: String) = prefs(context).edit().putString("pill_pos", value).apply()
    fun setCustomXYDp(context: Context, xDp: Int, yDp: Int) {
        prefs(context).edit()
            .putString("pill_pos", "custom")
            .putInt("custom_x_dp", xDp)
            .putInt("custom_y_dp", yDp)
            .apply()
    }

    private fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun addTodayBytes(context: Context, rxDelta: Long, txDelta: Long): Pair<Long, Long> {
        val p = prefs(context)
        val key = todayKey()
        val storedKey = p.getString("today_key", "")
        val prevRx = if (storedKey == key) p.getLong("today_rx", 0L) else 0L
        val prevTx = if (storedKey == key) p.getLong("today_tx", 0L) else 0L
        val nextRx = (prevRx + rxDelta.coerceAtLeast(0L)).coerceAtLeast(0L)
        val nextTx = (prevTx + txDelta.coerceAtLeast(0L)).coerceAtLeast(0L)
        p.edit()
            .putString("today_key", key)
            .putLong("today_rx", nextRx)
            .putLong("today_tx", nextTx)
            .apply()
        return nextRx to nextTx
    }

    fun getTodayBytes(context: Context): Pair<Long, Long> {
        val p = prefs(context)
        val key = todayKey()
        if (p.getString("today_key", "") != key) return 0L to 0L
        return p.getLong("today_rx", 0L) to p.getLong("today_tx", 0L)
    }

    fun resetTodayBytes(context: Context) {
        prefs(context).edit()
            .putString("today_key", todayKey())
            .putLong("today_rx", 0L)
            .putLong("today_tx", 0L)
            .apply()
    }
}
