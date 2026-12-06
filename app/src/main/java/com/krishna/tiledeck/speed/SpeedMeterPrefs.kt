package com.krishna.tiledeck.speed

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SpeedMeterConfig(
    val enabled: Boolean,
    val highPriorityStatusBar: Boolean,  // Uses silent IMPORTANCE_DEFAULT channel + sortKey 0000 to stay first in Status Bar
    val showOnLockScreen: Boolean,       // VISIBILITY_PUBLIC so speed shows on lock screen
    val showUpDown: Boolean,             // Show Download + Upload breakdown in shade
    val hideWhenZero: Boolean,           // Hide status bar icon when speed < 1 KB/s
    val intervalMs: Long                 // 1000L (Fast 1s) or 2000L (Battery 2s)
)

object SpeedMeterPrefs {
    private const val PREF_NAME = "tiledeck_speed_meter_v24"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): SpeedMeterConfig {
        val p = prefs(context)
        return SpeedMeterConfig(
            enabled = p.getBoolean("enabled", false),
            highPriorityStatusBar = p.getBoolean("high_priority_bar", true),
            showOnLockScreen = p.getBoolean("show_lockscreen", true),
            showUpDown = p.getBoolean("show_up_down", true),
            hideWhenZero = p.getBoolean("hide_when_zero", false),
            intervalMs = p.getLong("interval_ms", 1000L).coerceIn(1000L, 3000L)
        )
    }

    fun setEnabled(context: Context, value: Boolean) = prefs(context).edit().putBoolean("enabled", value).apply()
    fun setHighPriorityStatusBar(context: Context, value: Boolean) = prefs(context).edit().putBoolean("high_priority_bar", value).apply()
    fun setShowOnLockScreen(context: Context, value: Boolean) = prefs(context).edit().putBoolean("show_lockscreen", value).apply()
    fun setShowUpDown(context: Context, value: Boolean) = prefs(context).edit().putBoolean("show_up_down", value).apply()
    fun setHideWhenZero(context: Context, value: Boolean) = prefs(context).edit().putBoolean("hide_when_zero", value).apply()
    fun setIntervalMs(context: Context, value: Long) = prefs(context).edit().putLong("interval_ms", value.coerceIn(1000L, 3000L)).apply()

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
