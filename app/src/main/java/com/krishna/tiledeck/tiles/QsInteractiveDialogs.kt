package com.krishna.tiledeck.tiles

import android.Manifest
import android.app.ActivityManager
import android.app.Dialog
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.service.quicksettings.TileService
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.krishna.tiledeck.data.TilePrefs
import com.krishna.tiledeck.essentials.EInkTransitionController
import java.util.Locale

/**
 * Native Material You / Moto Hello UI style interactive Quick Settings dialogs (TileService.showDialog).
 * Mirrors stock Bluetooth / Internet QS sheet geometry: dynamic wallpaper colors, centered title + subtitle,
 * short divider, clean flat rows, and bottom-right pill Done button.
 */
object QsInteractiveDialogs {

    val interactiveTileIds = setOf(
        "private_dns",
        "sleep_timer",
        "reading_warmth",
        "sound_profile",
        "battery_stats",
        "anim_scale",
        "status_bar_clean"
    )

    val statusBarSlots: List<Pair<String, String>> = listOf(
        "rotate" to "Portrait Lock (Phone Bezel)",
        "volume" to "Vibrate / Silent Mode",
        "alarm_clock" to "Alarm Clock",
        "bluetooth" to "Bluetooth",
        "nfc" to "NFC",
        "zen" to "Do Not Disturb",
        "location" to "GPS / Location",
        "hotspot" to "Wi-Fi Hotspot",
        "vpn" to "VPN Key",
        "cast" to "Cast / Wireless Display",
        "headset" to "Headset / Earphones",
        "wifi" to "Wi-Fi Signal",
        "mobile" to "Mobile / 5G Signal",
        "battery" to "Battery Icon",
        "clock" to "Status Bar Clock"
    )

    private data class NativePalette(
        val surface: Int,
        val onSurface: Int,
        val onSurfaceMuted: Int,
        val divider: Int,
        val pillBg: Int,
        val pillFg: Int,
        val chipIdleBg: Int,
        val chipIdleFg: Int
    )

    private fun resolvePalette(ctx: Context): NativePalette {
        val isDark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return if (isDark) {
                NativePalette(
                    surface = ctx.getColor(android.R.color.system_neutral1_800),
                    onSurface = ctx.getColor(android.R.color.system_neutral1_50),
                    onSurfaceMuted = ctx.getColor(android.R.color.system_neutral2_200),
                    divider = ctx.getColor(android.R.color.system_neutral2_600),
                    pillBg = ctx.getColor(android.R.color.system_accent1_100),
                    pillFg = ctx.getColor(android.R.color.system_accent1_900),
                    chipIdleBg = ctx.getColor(android.R.color.system_neutral1_700),
                    chipIdleFg = ctx.getColor(android.R.color.system_neutral1_100)
                )
            } else {
                NativePalette(
                    surface = ctx.getColor(android.R.color.system_neutral1_50),
                    onSurface = ctx.getColor(android.R.color.system_neutral1_900),
                    onSurfaceMuted = ctx.getColor(android.R.color.system_neutral2_600),
                    divider = ctx.getColor(android.R.color.system_neutral2_200),
                    pillBg = ctx.getColor(android.R.color.system_accent1_600),
                    pillFg = Color.WHITE,
                    chipIdleBg = ctx.getColor(android.R.color.system_neutral2_100),
                    chipIdleFg = ctx.getColor(android.R.color.system_neutral1_900)
                )
            }
        }
        return NativePalette(
            surface = Color.parseColor("#2E2E2E"),
            onSurface = Color.WHITE,
            onSurfaceMuted = Color.parseColor("#BDBDBD"),
            divider = Color.parseColor("#4D4D4D"),
            pillBg = Color.WHITE,
            pillFg = Color.parseColor("#1A1A1A"),
            chipIdleBg = Color.parseColor("#3F3F3F"),
            chipIdleFg = Color.WHITE
        )
    }

    fun buildDialog(service: TileService, tileId: String, onUpdated: () -> Unit): Dialog? {
        if (tileId !in interactiveTileIds) return null
        if (!TilePrefs.isInteractivePopupsEnabled(service)) return null
        if (!TilePrefs.isTilePopupEnabled(service, tileId)) return null

        val dialog = Dialog(service, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = createHelloUiSheet(service, dialog, tileId, onUpdated)
        dialog.setContentView(root)
        return dialog
    }

    private fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    private fun hasSecure(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun safeSecureInt(ctx: Context, key: String, fallback: Int = 0): Int =
        runCatching { Settings.Secure.getInt(ctx.contentResolver, key, fallback) }.getOrDefault(fallback)

    private fun safeGlobalInt(ctx: Context, key: String, fallback: Int = 0): Int =
        runCatching { Settings.Global.getInt(ctx.contentResolver, key, fallback) }.getOrDefault(fallback)

    private fun safeGlobalStr(ctx: Context, key: String, fallback: String = ""): String =
        runCatching { Settings.Global.getString(ctx.contentResolver, key) ?: fallback }.getOrDefault(fallback)

    private fun safeSecureStr(ctx: Context, key: String, fallback: String = ""): String =
        runCatching { Settings.Secure.getString(ctx.contentResolver, key) ?: fallback }.getOrDefault(fallback)

    private fun createHelloUiSheet(
        ctx: Context,
        dialog: Dialog,
        tileId: String,
        onUpdated: () -> Unit
    ): View {
        val pal = resolvePalette(ctx)

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 28).toFloat()
                setColor(pal.surface)
            }
            setPadding(dp(ctx, 22), dp(ctx, 22), dp(ctx, 22), dp(ctx, 18))
            minimumWidth = dp(ctx, 320)
        }

        val (title, subtitle) = when (tileId) {
            "private_dns" -> "Private DNS" to "Tap a provider to apply immediately"
            "sleep_timer" -> "Sleep Timer" to "Auto-pauses media when countdown ends"
            "reading_warmth" -> "Display & E-Ink" to "Reading comfort, 120Hz & brightness"
            "sound_profile" -> "Sound & DND" to "Ringer mode, DND & live sliders"
            "battery_stats" -> "System Telemetry" to "Live battery, memory & network"
            "anim_scale" -> "Speed & Dev" to "Animation scale, BG limit & ADB"
            "status_bar_clean" -> "Status Bar Icons" to "Toggle icons to hide from top bar"
            else -> "Quick Controls" to ""
        }

        // Centered Hello UI Title + Subtitle + Short Divider (matches stock Bluetooth dialog)
        card.addView(TextView(ctx).apply {
            text = title
            gravity = Gravity.CENTER
            setTextColor(pal.onSurface)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        })

        card.addView(TextView(ctx).apply {
            text = subtitle
            gravity = Gravity.CENTER
            setTextColor(pal.onSurfaceMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(ctx, 4) }
        })

        card.addView(View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 2).toFloat()
                setColor(pal.divider)
            }
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 120), dp(ctx, 2)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(ctx, 12)
                bottomMargin = dp(ctx, 14)
            }
        })

        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        when (tileId) {
            "private_dns" -> populatePrivateDns(ctx, pal, body, dialog, onUpdated)
            "sleep_timer" -> populateSleepTimer(ctx, pal, body, dialog, onUpdated)
            "reading_warmth" -> populateDisplayDeck(ctx, pal, body, onUpdated)
            "sound_profile" -> populateAudioDndMixer(ctx, pal, body, onUpdated)
            "battery_stats" -> populateTelemetry(ctx, pal, body)
            "anim_scale" -> populateAnimDev(ctx, pal, body, onUpdated)
            "status_bar_clean" -> populateStatusBarHider(ctx, pal, body, onUpdated)
        }

        scroll.addView(body)
        card.addView(scroll)

        // Bottom-right native pill "Done" button (matches stock Bluetooth dialog)
        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(ctx, 16) }
        }
        footer.addView(makePillButton(ctx, pal, "Done", selected = true) { dialog.dismiss() })
        card.addView(footer)

        return card
    }

    private fun sectionLabel(ctx: Context, pal: NativePalette, text: String): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(pal.onSurfaceMuted)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTypeface(Typeface.DEFAULT_BOLD)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(ctx, 10)
            bottomMargin = dp(ctx, 6)
        }
    }

    private fun makePillButton(ctx: Context, pal: NativePalette, label: String, selected: Boolean, onClick: () -> Unit): TextView {
        return TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(if (selected) pal.pillFg else pal.chipIdleFg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(dp(ctx, 18), dp(ctx, 10), dp(ctx, 18), dp(ctx, 10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 20).toFloat()
                setColor(if (selected) pal.pillBg else pal.chipIdleBg)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makeFlatRow(ctx: Context, pal: NativePalette, title: String, sub: String, selected: Boolean, onClick: () -> Unit): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 8), dp(ctx, 11), dp(ctx, 8), dp(ctx, 11))
            if (selected) {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(ctx, 14).toFloat()
                    setColor(pal.chipIdleBg)
                }
            }
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(ctx).apply {
                text = title
                setTextColor(pal.onSurface)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            })
            if (sub.isNotBlank()) {
                col.addView(TextView(ctx).apply {
                    text = sub
                    setTextColor(pal.onSurfaceMuted)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                })
            }
            addView(col)
            if (selected) {
                addView(TextView(ctx).apply {
                    text = "ON"
                    setTextColor(pal.pillBg)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.MONOSPACE
                    setTypeface(typeface, Typeface.BOLD)
                })
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makeFlatSwitchRow(ctx: Context, pal: NativePalette, title: String, sub: String, checked: Boolean, onToggle: (Boolean) -> Unit): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 9), dp(ctx, 4), dp(ctx, 9))

            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(ctx, 8)
                }
            }
            col.addView(TextView(ctx).apply {
                text = title
                setTextColor(pal.onSurface)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            })
            if (sub.isNotBlank()) {
                col.addView(TextView(ctx).apply {
                    text = sub
                    setTextColor(pal.onSurfaceMuted)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                })
            }
            addView(col)

            addView(Switch(ctx).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
            })
        }
    }

    // 1. Private DNS Picker
    private fun populatePrivateDns(ctx: Context, pal: NativePalette, body: LinearLayout, dialog: Dialog, onUpdated: () -> Unit) {
        if (!hasSecure(ctx)) {
            body.addView(sectionLabel(ctx, pal, "Grant WRITE_SECURE_SETTINGS in Perms tab first"))
            return
        }
        val mode = safeGlobalStr(ctx, "private_dns_mode", "opportunistic")
        val host = safeGlobalStr(ctx, "private_dns_specifier", "")

        val options = listOf(
            Triple("Auto (Opportunistic)", "System default DNS", "opportunistic" to ""),
            Triple("AdGuard Ad-Block", "dns.adguard-dns.com", "hostname" to "dns.adguard-dns.com"),
            Triple("Cloudflare 1.1.1.1", "one.one.one.one", "hostname" to "one.one.one.one"),
            Triple("Quad9 Security", "dns.quad9.net", "hostname" to "dns.quad9.net"),
            Triple("Off", "Disable Private DNS", "off" to "")
        )

        options.forEach { (title, sub, pair) ->
            val isSel = (mode == pair.first) && (pair.first != "hostname" || host.equals(pair.second, ignoreCase = true))
            body.addView(makeFlatRow(ctx, pal, title, sub, isSel) {
                runCatching {
                    Settings.Global.putString(ctx.contentResolver, "private_dns_mode", pair.first)
                    if (pair.second.isNotBlank()) {
                        Settings.Global.putString(ctx.contentResolver, "private_dns_specifier", pair.second)
                    }
                    val shortSub = when {
                        pair.first == "off" -> "Off"
                        pair.second.contains("adguard") -> "AdGuard"
                        pair.second.contains("one.one") -> "Cloudflare"
                        pair.second.contains("quad9") -> "Quad9"
                        else -> "Auto"
                    }
                    TilePrefs.setTileActive(ctx, "private_dns", pair.first != "off")
                    TilePrefs.setSubtitle(ctx, "private_dns", shortSub)
                    onUpdated()
                    Toast.makeText(ctx, "Private DNS: $shortSub", Toast.LENGTH_SHORT).show()
                }
                dialog.dismiss()
            })
        }
    }

    // 2. Sleep Timer Sheet
    private fun populateSleepTimer(ctx: Context, pal: NativePalette, body: LinearLayout, dialog: Dialog, onUpdated: () -> Unit) {
        val rem = SleepTimerController.remainingMinutes()
        val selectedMin = SleepTimerController.selectedPresetMinutes()
        body.addView(sectionLabel(ctx, pal, if (rem > 0) "Active: ${rem}m remaining" else "Select countdown"))

        val presets = listOf(0 to "Off", 10 to "10m", 15 to "15m", 30 to "30m", 45 to "45m", 60 to "60m")
        presets.chunked(3).forEach { rowItems ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(ctx, 8) }
            }
            rowItems.forEachIndexed { idx, (mins, lbl) ->
                val btn = makePillButton(ctx, pal, lbl, selected = selectedMin == mins) {
                    SleepTimerController.setDurationMinutes(ctx, mins)
                    onUpdated()
                    Toast.makeText(ctx, if (mins == 0) "Sleep Timer Off" else "Sleep Timer: ${mins}m", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }
                btn.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(ctx, 6)
                }
                row.addView(btn)
            }
            body.addView(row)
        }

        body.addView(makeFlatSwitchRow(
            ctx, pal,
            "Lock screen on end",
            "Turns off display after pausing media",
            TilePrefs.isSleepTimerLockScreen(ctx)
        ) { on ->
            TilePrefs.setSleepTimerLockScreen(ctx, on)
        })
    }

    // 3. E-Ink & Display Deck
    private fun populateDisplayDeck(ctx: Context, pal: NativePalette, body: LinearLayout, onUpdated: () -> Unit) {
        val secureOk = hasSecure(ctx)
        val einkOn = safeSecureInt(ctx, "accessibility_display_daltonizer_enabled", 0) == 1
        val nightOn = safeSecureInt(ctx, "night_display_activated", 0) == 1
        val dimOn = safeSecureInt(ctx, "reduce_bright_colors_activated", 0) == 1
        val hz120 = runCatching { Settings.System.getFloat(ctx.contentResolver, "min_refresh_rate", 60f) >= 90f }.getOrDefault(false)

        body.addView(makeFlatSwitchRow(ctx, pal, "E-Ink Mode", "Paper monochrome transition", einkOn) { on ->
            if (!secureOk) { Toast.makeText(ctx, "Grant WRITE_SECURE_SETTINGS in Perms", Toast.LENGTH_SHORT).show(); return@makeFlatSwitchRow }
            EInkTransitionController.runFullScreenTransition(on) {
                Settings.Secure.putInt(ctx.contentResolver, "accessibility_display_daltonizer", 0)
                Settings.Secure.putInt(ctx.contentResolver, "accessibility_display_daltonizer_enabled", if (on) 1 else 0)
            }
            TilePrefs.setTileActive(ctx, "grayscale_mode", on)
            TilePrefs.setSubtitle(ctx, "grayscale_mode", if (on) "E-Ink On" else "Color")
            onUpdated()
        })

        body.addView(makeFlatSwitchRow(ctx, pal, "Night Light", "Warm amber display filter", nightOn) { on ->
            if (!secureOk) { Toast.makeText(ctx, "Grant WRITE_SECURE_SETTINGS in Perms", Toast.LENGTH_SHORT).show(); return@makeFlatSwitchRow }
            runCatching { Settings.Secure.putInt(ctx.contentResolver, "night_display_activated", if (on) 1 else 0) }
            TilePrefs.setTileActive(ctx, "night_light", on)
            onUpdated()
        })

        body.addView(makeFlatSwitchRow(ctx, pal, "Extra Dim", "Ultra-low night brightness", dimOn) { on ->
            if (!secureOk) { Toast.makeText(ctx, "Grant WRITE_SECURE_SETTINGS in Perms", Toast.LENGTH_SHORT).show(); return@makeFlatSwitchRow }
            runCatching { Settings.Secure.putInt(ctx.contentResolver, "reduce_bright_colors_activated", if (on) 1 else 0) }
            TilePrefs.setTileActive(ctx, "extra_dim", on)
            onUpdated()
        })

        body.addView(makeFlatSwitchRow(ctx, pal, "Force 120Hz", "Lock smooth 120Hz everywhere", hz120) { on ->
            if (!Settings.System.canWrite(ctx)) { Toast.makeText(ctx, "Grant Modify System Settings in Perms", Toast.LENGTH_SHORT).show(); return@makeFlatSwitchRow }
            runCatching {
                Settings.System.putFloat(ctx.contentResolver, "min_refresh_rate", if (on) 120f else 60f)
                Settings.System.putFloat(ctx.contentResolver, "peak_refresh_rate", 120f)
            }
            TilePrefs.setTileActive(ctx, "refresh_120hz", on)
            TilePrefs.setSubtitle(ctx, "refresh_120hz", if (on) "120Hz Lock" else "Auto/60Hz")
            onUpdated()
        })

        body.addView(sectionLabel(ctx, pal, "Brightness"))
        val curBri = runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) }.getOrDefault(128)
        body.addView(SeekBar(ctx).apply {
            max = 255
            progress = curBri.coerceIn(1, 255)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser && Settings.System.canWrite(ctx)) {
                        runCatching {
                            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, p.coerceAtLeast(1))
                        }
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
    }

    // 4. Audio & DND Mixer
    private fun populateAudioDndMixer(ctx: Context, pal: NativePalette, body: LinearLayout, onUpdated: () -> Unit) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        body.addView(sectionLabel(ctx, pal, "Ringer & DND"))
        val modes = listOf(
            "Ring" to {
                if (nm.isNotificationPolicyAccessGranted) {
                    nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                    am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                    TilePrefs.setSubtitle(ctx, "sound_profile", "Normal")
                    onUpdated()
                } else Toast.makeText(ctx, "Grant DND Policy in Perms", Toast.LENGTH_SHORT).show()
            },
            "Vibrate" to {
                if (nm.isNotificationPolicyAccessGranted) {
                    nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                    am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    TilePrefs.setSubtitle(ctx, "sound_profile", "Vibrate")
                    onUpdated()
                } else Toast.makeText(ctx, "Grant DND Policy in Perms", Toast.LENGTH_SHORT).show()
            },
            "Silent" to {
                if (nm.isNotificationPolicyAccessGranted) {
                    am.ringerMode = AudioManager.RINGER_MODE_SILENT
                    TilePrefs.setSubtitle(ctx, "sound_profile", "Silent")
                    onUpdated()
                } else Toast.makeText(ctx, "Grant DND Policy in Perms", Toast.LENGTH_SHORT).show()
            },
            "DND" to {
                if (nm.isNotificationPolicyAccessGranted) {
                    nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                    TilePrefs.setSubtitle(ctx, "sound_profile", "Priority")
                    onUpdated()
                } else Toast.makeText(ctx, "Grant DND Policy in Perms", Toast.LENGTH_SHORT).show()
            }
        )

        val modeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 8) }
        }
        modes.forEachIndexed { idx, (lbl, act) ->
            val btn = makePillButton(ctx, pal, lbl, selected = false) {
                runCatching { act() }
                Toast.makeText(ctx, "Mode: $lbl", Toast.LENGTH_SHORT).show()
            }
            btn.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) marginStart = dp(ctx, 5)
            }
            modeRow.addView(btn)
        }
        body.addView(modeRow)

        listOf(
            "Media" to AudioManager.STREAM_MUSIC,
            "Ring" to AudioManager.STREAM_RING,
            "Alarm" to AudioManager.STREAM_ALARM
        ).forEach { (label, stream) ->
            val maxV = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            val curV = am.getStreamVolume(stream)
            body.addView(sectionLabel(ctx, pal, "$label (${(curV * 100) / maxV}%)"))
            body.addView(SeekBar(ctx).apply {
                max = maxV
                progress = curV
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) runCatching { am.setStreamVolume(stream, p, 0) }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            })
        }
    }

    // 5. System Telemetry Dashboard
    @Suppress("DEPRECATION")
    private fun populateTelemetry(ctx: Context, pal: NativePalette, body: LinearLayout) {
        val bIntent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tempC = (bIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val voltMv = bIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val lvl = bIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val curMa = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) / 1000

        val actMgr = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        actMgr.getMemoryInfo(mi)
        val availRamGb = mi.availMem / (1024.0 * 1024.0 * 1024.0)
        val totalRamGb = mi.totalMem / (1024.0 * 1024.0 * 1024.0)

        val stat = StatFs(Environment.getDataDirectory().path)
        val freeStorageGb = (stat.availableBlocksLong * stat.blockSizeLong) / (1024.0 * 1024.0 * 1024.0)

        val wifiInfo = runCatching {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val info = wm.connectionInfo
            val ssid = info?.ssid?.trim('"').orEmpty().ifBlank { "Offline" }
            "$ssid (${info?.rssi ?: 0} dBm)"
        }.getOrDefault("Unavailable")

        val btInfo = runCatching {
            val btm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            val dev = btm.adapter?.bondedDevices?.firstOrNull { d ->
                runCatching { d.javaClass.getMethod("isConnected").invoke(d) as? Boolean ?: false }.getOrDefault(false)
            }
            if (dev != null) {
                val bl = runCatching { dev.javaClass.getMethod("getBatteryLevel").invoke(dev) as? Int ?: -1 }.getOrDefault(-1)
                if (bl in 0..100) "${dev.name} ($bl%)" else "${dev.name} (Connected)"
            } else "None connected"
        }.getOrDefault("BT permission needed")

        val rows = listOf(
            "Battery" to String.format(Locale.US, "%d%%  |  %.1f C  |  %d mV  |  %d mA", lvl, tempC, voltMv, curMa),
            "Memory (RAM)" to String.format(Locale.US, "%.2f GB free / %.1f GB", availRamGb, totalRamGb),
            "Storage" to String.format(Locale.US, "%.1f GB free", freeStorageGb),
            "Wi-Fi" to wifiInfo,
            "Bluetooth" to btInfo
        )

        rows.forEach { (k, v) ->
            body.addView(makeFlatRow(ctx, pal, v, k, selected = false) {})
        }

        val copyBtn = makePillButton(ctx, pal, "Copy All", selected = false) {
            val report = rows.joinToString("\n") { "${it.first}: ${it.second}" }
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("TileDeck Telemetry", report))
            Toast.makeText(ctx, "Copied live telemetry", Toast.LENGTH_SHORT).show()
        }
        copyBtn.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(ctx, 8) }
        body.addView(copyBtn)
    }

    // 6. Animation & Dev Tweaks
    private fun populateAnimDev(ctx: Context, pal: NativePalette, body: LinearLayout, onUpdated: () -> Unit) {
        val secureOk = hasSecure(ctx)
        body.addView(sectionLabel(ctx, pal, "Animation Scale"))
        val curScale = runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f)
        val scaleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 8) }
        }
        listOf(0f to "0x", 0.5f to "0.5x", 0.7f to "0.7x", 1.0f to "1.0x").forEachIndexed { idx, (v, lbl) ->
            val sel = kotlin.math.abs(curScale - v) < 0.08f
            val btn = makePillButton(ctx, pal, lbl, selected = sel) {
                if (!secureOk) { Toast.makeText(ctx, "Grant WRITE_SECURE_SETTINGS in Perms", Toast.LENGTH_SHORT).show(); return@makePillButton }
                runCatching {
                    Settings.Global.putFloat(ctx.contentResolver, Settings.Global.WINDOW_ANIMATION_SCALE, v)
                    Settings.Global.putFloat(ctx.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, v)
                    Settings.Global.putFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, v)
                }
                TilePrefs.setTileActive(ctx, "anim_scale", v < 1f)
                TilePrefs.setSubtitle(ctx, "anim_scale", lbl)
                onUpdated()
                Toast.makeText(ctx, "Animation speed: $lbl", Toast.LENGTH_SHORT).show()
            }
            btn.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) marginStart = dp(ctx, 5)
            }
            scaleRow.addView(btn)
        }
        body.addView(scaleRow)

        body.addView(sectionLabel(ctx, pal, "Background Process Limit"))
        val bgRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 8) }
        }
        listOf(-1 to "Std", 4 to "4", 2 to "2", 0 to "0").forEachIndexed { idx, (limitVal, lbl) ->
            val btn = makePillButton(ctx, pal, lbl, selected = false) {
                runCatching {
                    val amClass = Class.forName("android.app.ActivityManager")
                    val iAm = amClass.getMethod("getService").invoke(null)
                    iAm.javaClass.getMethod("setProcessLimit", Int::class.javaPrimitiveType).invoke(iAm, limitVal)
                    TilePrefs.setTileActive(ctx, "bg_process_limit", limitVal >= 0)
                    TilePrefs.setSubtitle(ctx, "bg_process_limit", lbl)
                    onUpdated()
                    Toast.makeText(ctx, "BG Process Limit: $lbl", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(ctx, "Grant SET_PROCESS_LIMIT in Perms", Toast.LENGTH_SHORT).show()
                }
            }
            btn.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) marginStart = dp(ctx, 5)
            }
            bgRow.addView(btn)
        }
        body.addView(bgRow)

        val wifiAdb = safeGlobalInt(ctx, "adb_wifi_enabled", 0) == 1
        val usbAdb = safeGlobalInt(ctx, Settings.Global.ADB_ENABLED, 0) == 1
        body.addView(makeFlatSwitchRow(ctx, pal, "Wireless ADB", "ADB over Wi-Fi", wifiAdb) { on ->
            if (!secureOk) { Toast.makeText(ctx, "Grant WRITE_SECURE_SETTINGS in Perms", Toast.LENGTH_SHORT).show(); return@makeFlatSwitchRow }
            runCatching { Settings.Global.putInt(ctx.contentResolver, "adb_wifi_enabled", if (on) 1 else 0) }
            onUpdated()
        })
        body.addView(makeFlatSwitchRow(ctx, pal, "USB Debugging", "ADB over USB", usbAdb) { on ->
            if (!secureOk) { Toast.makeText(ctx, "Grant WRITE_SECURE_SETTINGS in Perms", Toast.LENGTH_SHORT).show(); return@makeFlatSwitchRow }
            runCatching { Settings.Global.putInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, if (on) 1 else 0) }
            onUpdated()
        })
    }

    // 7. Status Bar Icon Hider (icon_blacklist — hides rotate/bezel, vibrate, alarm, NFC, BT, etc.)
    private fun populateStatusBarHider(ctx: Context, pal: NativePalette, body: LinearLayout, onUpdated: () -> Unit) {
        if (!hasSecure(ctx)) {
            body.addView(sectionLabel(ctx, pal, "Grant WRITE_SECURE_SETTINGS in Perms tab first"))
            return
        }
        val currentRaw = safeSecureStr(ctx, "icon_blacklist", "rotate")
        val hiddenSet = currentRaw.split(",").map { it.trim() }.filter { it.isNotBlank() }.toMutableSet()

        fun persistHidden() {
            val joined = hiddenSet.joinToString(",")
            runCatching {
                Settings.Secure.putString(ctx.contentResolver, "icon_blacklist", joined.ifBlank { null })
            }
            TilePrefs.setTileActive(ctx, "status_bar_clean", hiddenSet.isNotEmpty())
            TilePrefs.setSubtitle(ctx, "status_bar_clean", if (hiddenSet.isEmpty()) "Default" else "${hiddenSet.size} Hidden")
            onUpdated()
        }

        statusBarSlots.forEach { (slot, label) ->
            body.addView(makeFlatSwitchRow(ctx, pal, label, "Hide '$slot' icon", hiddenSet.contains(slot)) { hide ->
                if (hide) hiddenSet.add(slot) else hiddenSet.remove(slot)
                persistHidden()
            })
        }

        val resetBtn = makePillButton(ctx, pal, "Restore Stock Defaults", selected = false) {
            hiddenSet.clear()
            runCatching { Settings.Secure.putString(ctx.contentResolver, "icon_blacklist", null) }
            TilePrefs.setTileActive(ctx, "status_bar_clean", false)
            TilePrefs.setSubtitle(ctx, "status_bar_clean", "Default")
            onUpdated()
            Toast.makeText(ctx, "Restored default status bar icons", Toast.LENGTH_SHORT).show()
        }
        resetBtn.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(ctx, 8) }
        body.addView(resetBtn)
    }
}
