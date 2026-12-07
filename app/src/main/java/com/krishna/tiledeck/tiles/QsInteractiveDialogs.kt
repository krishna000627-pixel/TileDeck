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
 * Stock-style interactive Quick Settings Dialogs (via TileService.showDialog).
 * Pops up natively right over the Quick Settings shade like stock Internet & Bluetooth.
 */
object QsInteractiveDialogs {

    val interactiveTileIds = setOf(
        "private_dns",
        "sleep_timer",
        "reading_warmth",
        "sound_profile",
        "battery_stats",
        "anim_scale"
    )

    fun buildDialog(service: TileService, tileId: String, onUpdated: () -> Unit): Dialog? {
        if (tileId !in interactiveTileIds) return null
        val dialog = Dialog(service, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = createSheetContainer(service, dialog, tileId, onUpdated)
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

    private fun createSheetContainer(
        ctx: Context,
        dialog: Dialog,
        tileId: String,
        onUpdated: () -> Unit
    ): View {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 24).toFloat()
                setColor(Color.parseColor("#131722"))
                setStroke(dp(ctx, 1), Color.parseColor("#2A3447"))
            }
            setPadding(dp(ctx, 18), dp(ctx, 18), dp(ctx, 18), dp(ctx, 16))
            minimumWidth = dp(ctx, 316)
        }

        val (title, subtitle) = when (tileId) {
            "private_dns" -> "Private DNS" to "Tap a provider to apply immediately"
            "sleep_timer" -> "Sleep Timer" to "Auto-pauses media when countdown ends"
            "reading_warmth" -> "E-Ink & Display Deck" to "Display comfort, refresh rate & brightness"
            "sound_profile" -> "Audio & DND Mixer" to "Ringer mode, DND & live volume sliders"
            "battery_stats" -> "System Telemetry" to "Live hardware, battery & network stats"
            "anim_scale" -> "Animation & Dev Tweaks" to "Speed scale, BG process limit & ADB"
            else -> "Quick Controls" to ""
        }

        // Header
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(ctx).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTypeface(Typeface.DEFAULT_BOLD)
        })
        titleCol.addView(TextView(ctx).apply {
            text = subtitle
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        })
        header.addView(titleCol)

        val doneBtn = makePillButton(ctx, "Done", selected = false) { dialog.dismiss() }
        header.addView(doneBtn)
        card.addView(header)

        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(ctx, 14) }
        }
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        when (tileId) {
            "private_dns" -> populatePrivateDns(ctx, body, dialog, onUpdated)
            "sleep_timer" -> populateSleepTimer(ctx, body, dialog, onUpdated)
            "reading_warmth" -> populateDisplayDeck(ctx, body, onUpdated)
            "sound_profile" -> populateAudioDndMixer(ctx, body, onUpdated)
            "battery_stats" -> populateTelemetry(ctx, body)
            "anim_scale" -> populateAnimDev(ctx, body, onUpdated)
        }

        scroll.addView(body)
        card.addView(scroll)
        return card
    }

    private fun sectionLabel(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text.uppercase()
        setTextColor(Color.parseColor("#38BDF8"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = Typeface.MONOSPACE
        setTypeface(typeface, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(ctx, 10)
            bottomMargin = dp(ctx, 6)
        }
    }

    private fun makePillButton(ctx: Context, label: String, selected: Boolean, onClick: () -> Unit): TextView {
        return TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(if (selected) Color.parseColor("#0B1120") else Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 12).toFloat()
                setColor(if (selected) Color.parseColor("#38BDF8") else Color.parseColor("#1E293B"))
                setStroke(dp(ctx, 1), if (selected) Color.parseColor("#38BDF8") else Color.parseColor("#334155"))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makeRowCard(ctx: Context, title: String, sub: String, selected: Boolean, onClick: () -> Unit): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 14), dp(ctx, 11), dp(ctx, 14), dp(ctx, 11))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 14).toFloat()
                setColor(if (selected) Color.parseColor("#1D3557") else Color.parseColor("#1B2232"))
                setStroke(dp(ctx, 1), if (selected) Color.parseColor("#38BDF8") else Color.parseColor("#2A3447"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 8) }

            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(ctx).apply {
                text = title
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(Typeface.DEFAULT_BOLD)
            })
            col.addView(TextView(ctx).apply {
                text = sub
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            })
            addView(col)

            addView(TextView(ctx).apply {
                text = if (selected) "ACTIVE" else "SELECT"
                setTextColor(if (selected) Color.parseColor("#38BDF8") else Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
            })
            setOnClickListener { onClick() }
        }
    }

    private fun makeSwitchRow(ctx: Context, title: String, sub: String, checked: Boolean, onToggle: (Boolean) -> Unit): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 12), dp(ctx, 9))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 12).toFloat()
                setColor(Color.parseColor("#1B2232"))
                setStroke(dp(ctx, 1), Color.parseColor("#2A3447"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 7) }

            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(ctx).apply {
                text = title
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(Typeface.DEFAULT_BOLD)
            })
            col.addView(TextView(ctx).apply {
                text = sub
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            })
            addView(col)

            val sw = Switch(ctx).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
            }
            addView(sw)
        }
    }

    // 1. Private DNS Picker
    private fun populatePrivateDns(ctx: Context, body: LinearLayout, dialog: Dialog, onUpdated: () -> Unit) {
        if (!hasSecure(ctx)) {
            body.addView(sectionLabel(ctx, "Grant WRITE_SECURE_SETTINGS in Perms tab first"))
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
            body.addView(makeRowCard(ctx, title, sub, isSel) {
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
    private fun populateSleepTimer(ctx: Context, body: LinearLayout, dialog: Dialog, onUpdated: () -> Unit) {
        val rem = SleepTimerController.remainingMinutes()
        val selectedMin = SleepTimerController.selectedPresetMinutes()
        body.addView(sectionLabel(ctx, if (rem > 0) "Active: ${rem}m remaining" else "Timer Inactive"))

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
                val btn = makePillButton(ctx, lbl, selected = selectedMin == mins) {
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

        body.addView(makeSwitchRow(
            ctx,
            "Lock screen when timer ends",
            "Uses Accessibility Service after pausing media",
            TilePrefs.isSleepTimerLockScreen(ctx)
        ) { on ->
            TilePrefs.setSleepTimerLockScreen(ctx, on)
        })
    }

    // 3. E-Ink & Display Deck
    private fun populateDisplayDeck(ctx: Context, body: LinearLayout, onUpdated: () -> Unit) {
        val secureOk = hasSecure(ctx)
        val einkOn = safeSecureInt(ctx, "accessibility_display_daltonizer_enabled", 0) == 1
        val nightOn = safeSecureInt(ctx, "night_display_activated", 0) == 1
        val dimOn = safeSecureInt(ctx, "reduce_bright_colors_activated", 0) == 1
        val hz120 = runCatching { Settings.System.getFloat(ctx.contentResolver, "min_refresh_rate", 60f) >= 90f }.getOrDefault(false)

        body.addView(makeSwitchRow(ctx, "E-Ink Mode", "Paper monochrome with full-screen transition", einkOn) { on ->
            if (!secureOk) { Toast.makeText(ctx, "Grant WRITE_SECURE_SETTINGS in Perms", Toast.LENGTH_SHORT).show(); return@makeSwitchRow }
            EInkTransitionController.runFullScreenTransition(on) {
                Settings.Secure.putInt(ctx.contentResolver, "accessibility_display_daltonizer", 0)
                Settings.Secure.putInt(ctx.contentResolver, "accessibility_display_daltonizer_enabled", if (on) 1 else 0)
            }
            TilePrefs.setTileActive(ctx, "grayscale_mode", on)
            TilePrefs.setSubtitle(ctx, "grayscale_mode", if (on) "E-Ink On" else "Color")
            onUpdated()
        })

        body.addView(makeSwitchRow(ctx, "Night Light", "Warm amber display filter", nightOn) { on ->
            if (!secureOk) { Toast.makeText(ctx, "Grant WRITE_SECURE_SETTINGS in Perms", Toast.LENGTH_SHORT).show(); return@makeSwitchRow }
            runCatching { Settings.Secure.putInt(ctx.contentResolver, "night_display_activated", if (on) 1 else 0) }
            TilePrefs.setTileActive(ctx, "night_light", on)
            onUpdated()
        })

        body.addView(makeSwitchRow(ctx, "Extra Dim", "Ultra-low night brightness", dimOn) { on ->
            if (!secureOk) { Toast.makeText(ctx, "Grant WRITE_SECURE_SETTINGS in Perms", Toast.LENGTH_SHORT).show(); return@makeSwitchRow }
            runCatching { Settings.Secure.putInt(ctx.contentResolver, "reduce_bright_colors_activated", if (on) 1 else 0) }
            TilePrefs.setTileActive(ctx, "extra_dim", on)
            onUpdated()
        })

        body.addView(makeSwitchRow(ctx, "Force 120Hz", "Lock smooth 120Hz refresh rate everywhere", hz120) { on ->
            if (!Settings.System.canWrite(ctx)) { Toast.makeText(ctx, "Grant Modify System Settings in Perms", Toast.LENGTH_SHORT).show(); return@makeSwitchRow }
            runCatching {
                Settings.System.putFloat(ctx.contentResolver, "min_refresh_rate", if (on) 120f else 60f)
                Settings.System.putFloat(ctx.contentResolver, "peak_refresh_rate", 120f)
            }
            TilePrefs.setTileActive(ctx, "refresh_120hz", on)
            TilePrefs.setSubtitle(ctx, "refresh_120hz", if (on) "120Hz Lock" else "Auto/60Hz")
            onUpdated()
        })

        // Live Brightness Slider
        body.addView(sectionLabel(ctx, "Screen Brightness"))
        val curBri = runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) }.getOrDefault(128)
        val briBar = SeekBar(ctx).apply {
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
        }
        body.addView(briBar)
    }

    // 4. Audio & DND Mixer
    private fun populateAudioDndMixer(ctx: Context, body: LinearLayout, onUpdated: () -> Unit) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        body.addView(sectionLabel(ctx, "Ringer & Do Not Disturb"))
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
            "Priority" to {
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
            ).apply { bottomMargin = dp(ctx, 10) }
        }
        modes.forEachIndexed { idx, (lbl, act) ->
            val btn = makePillButton(ctx, lbl, selected = false) {
                runCatching { act() }
                Toast.makeText(ctx, "Mode: $lbl", Toast.LENGTH_SHORT).show()
            }
            btn.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) marginStart = dp(ctx, 5)
            }
            modeRow.addView(btn)
        }
        body.addView(modeRow)

        val streams = listOf(
            "Media Volume" to AudioManager.STREAM_MUSIC,
            "Ring Volume" to AudioManager.STREAM_RING,
            "Alarm Volume" to AudioManager.STREAM_ALARM
        )
        streams.forEach { (label, stream) ->
            val maxV = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            val curV = am.getStreamVolume(stream)
            body.addView(sectionLabel(ctx, "$label (${(curV * 100) / maxV}%)"))
            val bar = SeekBar(ctx).apply {
                max = maxV
                progress = curV
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) runCatching { am.setStreamVolume(stream, p, 0) }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
            body.addView(bar)
        }
    }

    // 5. System Telemetry Dashboard
    @Suppress("DEPRECATION")
    private fun populateTelemetry(ctx: Context, body: LinearLayout) {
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
            "Memory (RAM)" to String.format(Locale.US, "%.2f GB free / %.1f GB total", availRamGb, totalRamGb),
            "Internal Storage" to String.format(Locale.US, "%.1f GB available", freeStorageGb),
            "Wi-Fi" to wifiInfo,
            "Bluetooth" to btInfo
        )

        rows.forEach { (k, v) ->
            body.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 12), dp(ctx, 9))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(ctx, 12).toFloat()
                    setColor(Color.parseColor("#1B2232"))
                    setStroke(dp(ctx, 1), Color.parseColor("#2A3447"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(ctx, 7) }

                addView(TextView(ctx).apply {
                    text = k.uppercase()
                    setTextColor(Color.parseColor("#38BDF8"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.MONOSPACE
                    setTypeface(typeface, Typeface.BOLD)
                })
                addView(TextView(ctx).apply {
                    text = v
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTypeface(Typeface.DEFAULT_BOLD)
                })
            })
        }

        val copyBtn = makePillButton(ctx, "Copy All Telemetry", selected = true) {
            val report = rows.joinToString("\n") { "${it.first}: ${it.second}" }
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("TileDeck Telemetry", report))
            Toast.makeText(ctx, "Copied live telemetry", Toast.LENGTH_SHORT).show()
        }
        copyBtn.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(ctx, 6) }
        body.addView(copyBtn)
    }

    // 6. Animation & Dev Tweaks
    private fun populateAnimDev(ctx: Context, body: LinearLayout, onUpdated: () -> Unit) {
        val secureOk = hasSecure(ctx)
        body.addView(sectionLabel(ctx, "Animation Scale"))
        val curScale = runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f)
        val scaleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 10) }
        }
        listOf(0f to "0x", 0.5f to "0.5x", 0.7f to "0.7x", 1.0f to "1.0x").forEachIndexed { idx, (v, lbl) ->
            val sel = kotlin.math.abs(curScale - v) < 0.08f
            val btn = makePillButton(ctx, lbl, selected = sel) {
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

        body.addView(sectionLabel(ctx, "Background Process Limit"))
        val bgRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 10) }
        }
        listOf(-1 to "Std", 4 to "Max 4", 2 to "Max 2", 0 to "No BG").forEachIndexed { idx, (limitVal, lbl) ->
            val btn = makePillButton(ctx, lbl, selected = false) {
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
        body.addView(makeSwitchRow(ctx, "Wireless ADB", "ADB over Wi-Fi debugging", wifiAdb) { on ->
            if (!secureOk) { Toast.makeText(ctx, "Grant WRITE_SECURE_SETTINGS in Perms", Toast.LENGTH_SHORT).show(); return@makeSwitchRow }
            runCatching { Settings.Global.putInt(ctx.contentResolver, "adb_wifi_enabled", if (on) 1 else 0) }
            onUpdated()
        })
        body.addView(makeSwitchRow(ctx, "USB Debugging", "ADB over USB", usbAdb) { on ->
            if (!secureOk) { Toast.makeText(ctx, "Grant WRITE_SECURE_SETTINGS in Perms", Toast.LENGTH_SHORT).show(); return@makeSwitchRow }
            runCatching { Settings.Global.putInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, if (on) 1 else 0) }
            onUpdated()
        })
    }
}
