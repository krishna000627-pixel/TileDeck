package com.krishna.tiledeck.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.krishna.tiledeck.speed.SpeedMeterController
import com.krishna.tiledeck.speed.SpeedMeterPrefs
import kotlinx.coroutines.delay

@Composable
fun SpeedMeterScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var cfg by remember { mutableStateOf(SpeedMeterPrefs.load(context)) }
    var snap by remember { mutableStateOf(SpeedMeterController.latestSnapshot) }
    var resumeTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifPermOk = remember(resumeTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    LaunchedEffect(cfg.enabled) {
        while (true) {
            snap = SpeedMeterController.latestSnapshot
            delay(1000L)
        }
    }

    fun sync() {
        cfg = SpeedMeterPrefs.load(context)
        SpeedMeterController.syncFromPrefs(context)
    }

    val accent = MaterialTheme.colorScheme.primary

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.size(38.dp).clickable { onBack() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Net Speed Meter", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("PRIORITY STATUS BAR SPEED ICON", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = accent)
                }
            }
            Switch(
                checked = cfg.enabled,
                onCheckedChange = { on ->
                    SpeedMeterPrefs.setEnabled(context, on)
                    sync()
                    if (on && !notifPermOk) {
                        Toast.makeText(context, "Allow Notifications below to show Speed Icon in Status Bar", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }

        // Live Speedometer Hero + Sparkline Graph
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color(0xFF0A0F18),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                    Column {
                        Text("LIVE THROUGHPUT", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = accent)
                        Text(
                            SpeedMeterController.formatCompactSpeed(snap.downBps + snap.upBps),
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("PEAK", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF94A3B8))
                        Text(
                            SpeedMeterController.formatCompactSpeed(snap.peakDownBps),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            color = accent
                        )
                    }
                }

                // 30-second live sparkline
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .background(Color(0xFF060910), RoundedCornerShape(12.dp))
                        .padding(horizontal = 6.dp, vertical = 8.dp)
                ) {
                    val pts = snap.historyDownKbps
                    if (pts.size >= 2) {
                        val maxVal = (pts.maxOrNull() ?: 10f).coerceAtLeast(10f)
                        val stepX = size.width / (pts.size - 1).coerceAtLeast(1)
                        val strokePath = Path()
                        val fillPath = Path()
                        pts.forEachIndexed { idx, v ->
                            val x = idx * stepX
                            val y = size.height - (v / maxVal).coerceIn(0f, 1f) * size.height
                            if (idx == 0) {
                                strokePath.moveTo(x, y)
                                fillPath.moveTo(x, size.height)
                                fillPath.lineTo(x, y)
                            } else {
                                strokePath.lineTo(x, y)
                                fillPath.lineTo(x, y)
                            }
                        }
                        fillPath.lineTo(size.width, size.height)
                        fillPath.close()
                        drawPath(
                            path = fillPath,
                            brush = Brush.verticalGradient(listOf(accent.copy(alpha = 0.28f), Color.Transparent))
                        )
                        drawPath(
                            path = strokePath,
                            color = accent,
                            style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    } else {
                        drawLine(
                            color = accent.copy(alpha = 0.35f),
                            start = Offset(0f, size.height - 2f),
                            end = Offset(size.width, size.height - 2f),
                            strokeWidth = 2f
                        )
                    }
                }

                // 3 Crisp Telemetry Columns
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpeedStatMini("DOWNLOAD", SpeedMeterController.formatCompactSpeed(snap.downBps), Color(0xFF34D399), Modifier.weight(1f))
                    SpeedStatMini("UPLOAD", SpeedMeterController.formatCompactSpeed(snap.upBps), Color(0xFF38BDF8), Modifier.weight(1f))
                    SpeedStatMini("TODAY", SpeedMeterController.formatBytes(snap.todayRxBytes + snap.todayTxBytes), Color(0xFFFBBF24), Modifier.weight(1f))
                }
            }
        }

        // Status Bar Priority Settings Card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("STATUS BAR PRIORITY & BEHAVIOR", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                if (!notifPermOk) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Allow Notifications so the live KB/s icon renders in Status Bar.", fontSize = 11.5.sp, color = Color(0xFFF59E0B), modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching { context.startActivity(i) }
                        }) { Text("Allow", fontSize = 11.5.sp) }
                    }
                }
                SpeedSwitchRow("Pin to Front of Status Bar (High Priority, Silent)", cfg.highPriorityStatusBar) {
                    SpeedMeterPrefs.setHighPriorityStatusBar(context, it); sync()
                }
                SpeedSwitchRow("Show Live Speed on Lock Screen", cfg.showOnLockScreen) {
                    SpeedMeterPrefs.setShowOnLockScreen(context, it); sync()
                }
                SpeedSwitchRow("Show Download + Upload in Shade", cfg.showUpDown) {
                    SpeedMeterPrefs.setShowUpDown(context, it); sync()
                }
                SpeedSwitchRow("Hide Status Bar Icon at 0 KB/s", cfg.hideWhenZero) {
                    SpeedMeterPrefs.setHideWhenZero(context, it); sync()
                }

                Text("REFRESH INTERVAL", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1000L to "1s Fast", 2000L to "2s Battery").forEach { (ms, lbl) ->
                        val sel = cfg.intervalMs == ms
                        OutlinedButton(
                            onClick = { SpeedMeterPrefs.setIntervalMs(context, ms); sync() },
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, if (sel) accent else MaterialTheme.colorScheme.outline),
                            contentPadding = PaddingValues(6.dp)
                        ) { Text(lbl, fontSize = 11.5.sp, color = if (sel) accent else MaterialTheme.colorScheme.onSurface) }
                    }
                }

                OutlinedButton(
                    onClick = {
                        SpeedMeterController.resetPeakAndToday(context)
                        snap = SpeedMeterController.latestSnapshot
                        Toast.makeText(context, "Reset today's data & peak speed", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Reset Today's Data & Peak", fontSize = 12.sp) }
            }
        }
    }
}

@Composable
private fun SpeedStatMini(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF111827),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(label, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF94A3B8))
            Spacer(Modifier.height(2.dp))
            Text(value, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = color, maxLines = 1)
        }
    }
}

@Composable
private fun SpeedSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
