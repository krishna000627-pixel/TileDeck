package com.krishna.tiledeck.speed

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SpeedMeterConfig(
    val enabled: Boolean,
    val slotPreset: String,          // "right_native", "left_clock", "below_clock"
    val displayStyle: String,        // "stacked", "single", "dual"
    val offsetXDp: Int,
    val offsetYDp: Int,
    val textSizeSp: Int,             // 9..14 sp
    val hideWhenZero: Boolean,       // Hide text when speed < 1 KB/s
    val hideInLandscape: Boolean,    // Auto-hide in landscape fullscreen games/video
    val intervalMs: Long             // 1000L (1s Fast) or 2000L (2s Battery)
)

object SpeedMeterPrefs {
    private const val PREF_NAME = "tiledeck_speed_meter_v27"

    // Calibrated for Motorola Moto G35 5G status bar (right of center punch-hole, left of VoNR/Wi-Fi)
    const val G35_RIGHT_X_DP = 122
    const val G35_RIGHT_Y_DP = 8
    const val G35_LEFT_X_DP = 54
    const val G35_LEFT_Y_DP = 8

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): SpeedMeterConfig {
        val p = prefs(context)
        return SpeedMeterConfig(
            enabled = p.getBoolean("enabled", false),
            slotPreset = p.getString("slot_preset", "right_native") ?: "right_native",
            displayStyle = p.getString("display_style", "stacked") ?: "stacked",
            offsetXDp = p.getInt("offset_x_dp", G35_RIGHT_X_DP),
            offsetYDp = p.getInt("offset_y_dp", G35_RIGHT_Y_DP),
            textSizeSp = p.getInt("text_size_sp", 10).coerceIn(8, 15),
            hideWhenZero = p.getBoolean("hide_when_zero", false),
            hideInLandscape = p.getBoolean("hide_landscape", true),
            intervalMs = p.getLong("interval_ms", 1000L).coerceIn(1000L, 3000L)
        )
    }

    fun setEnabled(context: Context, value: Boolean) = prefs(context).edit().putBoolean("enabled", value).apply()
    fun setDisplayStyle(context: Context, value: String) = prefs(context).edit().putString("display_style", value).apply()
    fun setOffsetXDp(context: Context, value: Int) = prefs(context).edit().putInt("offset_x_dp", value.coerceIn(0, 220)).apply()
    fun setOffsetYDp(context: Context, value: Int) = prefs(context).edit().putInt("offset_y_dp", value.coerceIn(0, 64)).apply()
    fun setTextSizeSp(context: Context, value: Int) = prefs(context).edit().putInt("text_size_sp", value.coerceIn(8, 15)).apply()
    fun setHideWhenZero(context: Context, value: Boolean) = prefs(context).edit().putBoolean("hide_when_zero", value).apply()
    fun setHideInLandscape(context: Context, value: Boolean) = prefs(context).edit().putBoolean("hide_landscape", value).apply()
    fun setIntervalMs(context: Context, value: Long) = prefs(context).edit().putLong("interval_ms", value.coerceIn(1000L, 3000L)).apply()

    fun applySlotPreset(context: Context, preset: String) {
        val (x, y) = when (preset) {
            "left_clock" -> G35_LEFT_X_DP to G35_LEFT_Y_DP
            "below_clock" -> 12 to 36
            else -> G35_RIGHT_X_DP to G35_RIGHT_Y_DP
        }
        prefs(context).edit()
            .putString("slot_preset", preset)
            .putInt("offset_x_dp", x)
            .putInt("offset_y_dp", y)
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
