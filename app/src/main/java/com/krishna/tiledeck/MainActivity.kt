package com.krishna.tiledeck

import android.Manifest
import android.app.AppOpsManager
import android.content.pm.PackageManager
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.krishna.tiledeck.accessibility.TileDeckAccessibilityService
import com.krishna.tiledeck.data.AppLockFeatures
import com.krishna.tiledeck.data.TileCatalog
import com.krishna.tiledeck.island.GitHubMonitor
import com.krishna.tiledeck.ui.AppLockActivity
import com.krishna.tiledeck.ui.DynamicIslandStudioScreen
import com.krishna.tiledeck.speed.SpeedMeterController
import com.krishna.tiledeck.speed.SpeedMeterPrefs
import com.krishna.tiledeck.ui.SpeedMeterScreen
import kotlinx.coroutines.delay
import com.krishna.tiledeck.data.TilePrefs
import com.krishna.tiledeck.data.TileSpec
import com.krishna.tiledeck.island.DynamicIslandController
import com.krishna.tiledeck.island.DynamicIslandPrefs
import com.krishna.tiledeck.essentials.EdgeLightingController
import com.krishna.tiledeck.essentials.EssentialsEngine
import com.krishna.tiledeck.essentials.EssentialsPrefs
import com.krishna.tiledeck.island.TileDeckNotificationListener
import com.krishna.tiledeck.tiles.TileActionEngine
import com.krishna.tiledeck.tiles.TileExecutionResult
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch

sealed interface PageRoute {
    data object Deck : PageRoute
    data class Category(val name: String) : PageRoute
    data class TileDetail(val id: String) : PageRoute
    data object AppLock : PageRoute
    data object SelfTester : PageRoute
    data object Permissions : PageRoute
    data object DynamicIsland : PageRoute
    data object Essentials : PageRoute
    data object SpeedMeter : PageRoute
}

data class InstalledAppRow(val label: String, val pkg: String, val icon: ImageBitmap?)
data class TestRecord(val spec: TileSpec, val result: TileExecutionResult)

private fun toImgBitmap(d: Drawable, px: Int = 72): ImageBitmap? = runCatching {
    val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    d.setBounds(0, 0, px, px)
    d.draw(c)
    b.asImageBitmap()
}.getOrNull()

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val qsComponent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME)
        }
        val qsSpec = qsComponent?.className?.let { TileCatalog.findByServiceClass(it) }
        val startRoute: PageRoute = when {
            qsSpec != null -> PageRoute.TileDetail(qsSpec.id)
            intent?.data?.host == "applock" -> PageRoute.AppLock
            intent?.data?.host == "permissions" -> PageRoute.Permissions
            intent?.data?.host == "island" -> PageRoute.DynamicIsland
            intent?.data?.host == "essentials" -> PageRoute.Essentials
            intent?.data?.host == "tester" -> PageRoute.SelfTester
            intent?.data?.host == "speed" -> PageRoute.SpeedMeter
            else -> PageRoute.Deck
        }

        setContent {
            var dark by remember { mutableStateOf(TilePrefs.isDarkTheme(this)) }
            val scheme = if (dark) {
                darkColorScheme(
                    primary = Color(0xFF10B981),
                    onPrimary = Color(0xFF041A12),
                    background = Color(0xFF09090B),
                    surface = Color(0xFF111114),
                    surfaceVariant = Color(0xFF18181B),
                    onBackground = Color(0xFFFAFAFA),
                    onSurface = Color(0xFFFAFAFA),
                    outline = Color(0xFF27272A)
                )
            } else {
                lightColorScheme(
                    primary = Color(0xFF059669),
                    onPrimary = Color.White,
                    background = Color(0xFFFAFAFA),
                    surface = Color(0xFFFFFFFF),
                    surfaceVariant = Color(0xFFF4F4F5),
                    onBackground = Color(0xFF09090B),
                    onSurface = Color(0xFF09090B),
                    outline = Color(0xFFE4E4E7)
                )
            }

            MaterialTheme(colorScheme = scheme) {
                TileDeckV8Shell(
                    startRoute = startRoute,
                    dark = dark,
                    onToggleTheme = {
                        dark = !dark
                        TilePrefs.setDarkTheme(this, dark)
                    }
                )
            }
        }
    }
}

@Composable
private fun TileDeckV8Shell(startRoute: PageRoute, dark: Boolean, onToggleTheme: () -> Unit) {
    val context = LocalContext.current
    val stack = remember {
        mutableStateListOf<PageRoute>().apply {
            add(PageRoute.Deck)
            if (startRoute != PageRoute.Deck) add(startRoute)
        }
    }
    var forward by remember { mutableStateOf(true) }
    var tick by remember { mutableIntStateOf(0) }

    fun push(r: PageRoute) { if (stack.lastOrNull() != r) { forward = true; stack.add(r) } }
    fun pop() { if (stack.size > 1) { forward = false; stack.removeAt(stack.lastIndex) } }
    fun tab(r: PageRoute) {
        if (stack.lastOrNull() == r) return
        forward = r != PageRoute.Deck
        stack.clear(); stack.add(PageRoute.Deck)
        if (r != PageRoute.Deck) stack.add(r)
    }

    BackHandler(enabled = stack.size > 1) { pop() }
    val cur = stack.last()

    val nav = listOf(
        Triple("Deck", Icons.Rounded.GridView, PageRoute.Deck),
        Triple("Island", Icons.Rounded.AutoAwesome, PageRoute.DynamicIsland),
        Triple("Lock", Icons.Rounded.Lock, PageRoute.AppLock),
        Triple("Perms", Icons.Rounded.Tune, PageRoute.Permissions)
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                NavigationBar(containerColor = Color.Transparent, tonalElevation = 0.dp) {
                    nav.forEach { (label, icon, r) ->
                        val sel = (r == PageRoute.Deck && (cur is PageRoute.Deck || cur is PageRoute.Category || cur is PageRoute.TileDetail || cur is PageRoute.SpeedMeter)) || (r == PageRoute.Permissions && (cur is PageRoute.Permissions || cur is PageRoute.SelfTester)) || cur == r
                        NavigationBarItem(
                            selected = sel,
                            onClick = { tab(r) },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) }
                        )
                    }
                }
            }
        }
    ) { pad ->
        AnimatedContent(
            targetState = cur,
            modifier = Modifier.fillMaxSize().padding(pad),
            transitionSpec = {
                if (forward) {
                    (slideInHorizontally(tween(220)) { it / 4 } + fadeIn(tween(180)))
                        .togetherWith(slideOutHorizontally(tween(180)) { -it / 6 } + fadeOut(tween(130)))
                } else {
                    (slideInHorizontally(tween(220)) { -it / 4 } + fadeIn(tween(180)))
                        .togetherWith(slideOutHorizontally(tween(180)) { it / 6 } + fadeOut(tween(130)))
                }
            },
            label = "v8_nav"
        ) { route ->
            when (route) {
                is PageRoute.Deck -> DeckHomePage(
                    dark = dark, tick = tick, onToggleTheme = onToggleTheme,
                    onOpenCat = { push(PageRoute.Category(it)) },
                    onOpenTile = { push(PageRoute.TileDetail(it)) },
                    onOpenTester = { tab(PageRoute.SelfTester) },
                    onOpenIsland = { push(PageRoute.DynamicIsland) },
                    onOpenSpeed = { push(PageRoute.SpeedMeter) },
                    onQuickRun = { TileActionEngine.execute(context, it); tick++ },
                    onRemoveFromShade = { spec ->
                        TilePrefs.setTileEnabledInPanel(context, spec, false)
                        Toast.makeText(context, "Removed ${spec.name} from shade", Toast.LENGTH_SHORT).show()
                        tick++
                    }
                )
                is PageRoute.Category -> CategoryPage(
                    catName = route.name, tick = tick, onBack = { pop() },
                    onOpenTile = { push(PageRoute.TileDetail(it)) },
                    onChanged = { tick++ }
                )
                is PageRoute.TileDetail -> TileDetailPage(
                    tileId = route.id, tick = tick, onBack = { pop() }, onChanged = { tick++ }
                )
                is PageRoute.AppLock -> AppLockPage(onBack = { pop() })
                is PageRoute.SelfTester -> SelfTesterPage(onBack = { pop() })
                is PageRoute.Permissions -> PermissionsPage(onBack = { pop() }, onOpenTester = { push(PageRoute.SelfTester) })
                is PageRoute.DynamicIsland -> DynamicIslandStudioScreen()
                is PageRoute.Essentials -> DynamicIslandStudioScreen()
                is PageRoute.SpeedMeter -> SpeedMeterScreen(onBack = { pop() })
            }
        }
    }
}

@Composable
private fun PageHeader(title: String, meta: String, onBack: (() -> Unit)? = null, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            if (onBack != null) {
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
            }
            Column {
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
                Text(meta, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
            }
        }
        trailing?.invoke()
    }
}

@Composable
private fun DeckHomePage(
    dark: Boolean,
    tick: Int,
    onToggleTheme: () -> Unit,
    onOpenCat: (String) -> Unit,
    onOpenTile: (String) -> Unit,
    onOpenTester: () -> Unit,
    onOpenIsland: () -> Unit,
    onOpenSpeed: () -> Unit,
    onQuickRun: (String) -> Unit,
    onRemoveFromShade: (TileSpec) -> Unit
) {
    val context = LocalContext.current
    val enabledTiles = remember(tick) { TileCatalog.allTiles.filter { TilePrefs.isTileEnabledInPanel(context, it) } }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        PageHeader(
            title = "TILEDECK",
            meta = "v27.0 | 125 TILES + SPEED METER",
            trailing = {
                OutlinedButton(onClick = onToggleTheme, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(if (dark) "LIGHT" else "DARK", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
        )

        // Prioritized Live Status Bar Speed Meter Card
        var speedOn by remember(tick) { mutableStateOf(SpeedMeterPrefs.load(context).enabled) }
        var speedSnap by remember { mutableStateOf(SpeedMeterController.latestSnapshot) }
        LaunchedEffect(speedOn) {
            while (true) {
                speedSnap = SpeedMeterController.latestSnapshot
                delay(1000L)
            }
        }
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, if (speedOn) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth().clickable { onOpenSpeed() }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_qs_net_speed),
                            contentDescription = "Net Speed Meter",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            if (speedOn) "LIVE SPEED  |  ${SpeedMeterController.formatCompactSpeed(speedSnap.downBps + speedSnap.upBps)}"
                            else "STATUS BAR SPEED METER",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1
                        )
                        Text(
                            if (speedOn) "D ${SpeedMeterController.formatCompactSpeed(speedSnap.downBps)}  |  U ${SpeedMeterController.formatCompactSpeed(speedSnap.upBps)}  |  ${SpeedMeterController.formatBytes(speedSnap.todayRxBytes + speedSnap.todayTxBytes)}"
                            else "Native Status Bar speed text, zero notification (tap for graph)",
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Switch(
                    checked = speedOn,
                    onCheckedChange = { on ->
                        speedOn = on
                        SpeedMeterPrefs.setEnabled(context, on)
                        SpeedMeterController.syncFromPrefs(context)
                    }
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // 3 Crisp Metric Cards
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricBox("IN SHADE", "${enabledTiles.size}", Modifier.weight(1f))
            MetricBox("CATALOG", "${TileCatalog.allTiles.size}", Modifier.weight(1f))
            MetricBox("ROOT", "NONE", Modifier.weight(1f))
        }

        Spacer(Modifier.height(10.dp))
        var globalQuery by remember { mutableStateOf("") }
        OutlinedTextField(
            value = globalQuery,
            onValueChange = { globalQuery = it },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            placeholder = { Text("Search all 125 tiles...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )
        if (globalQuery.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            val matches = TileCatalog.allTiles.filter {
                it.name.contains(globalQuery, true) || it.description.contains(globalQuery, true) || it.id.contains(globalQuery, true)
            }.take(8)
            matches.forEach { spec ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).clickable { onOpenTile(spec.id) }
                ) {
                    Row(modifier = Modifier.padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(painter = painterResource(spec.iconRes), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(spec.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(spec.category, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Quick Essentials System Strip (inline on Deck)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                Triple("0.5x", "Anim") { EssentialsEngine.setAnimationScale(context, 0.5f) },
                Triple("AdGuard", "DNS") { EssentialsEngine.setPrivateDnsPreset(context, "hostname", "dns.adguard-dns.com") },
                Triple("Auto", "DNS") { EssentialsEngine.setPrivateDnsPreset(context, "opportunistic", "") }
            ).forEach { (title, sub, action) ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.weight(1f).clickable {
                        val ok = action()
                        Toast.makeText(context, if (ok) "Applied $title $sub" else "Grant WRITE_SECURE_SETTINGS in Perms", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp)) {
                        Text(title, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(sub, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                    }
                }
            }

        }

        Spacer(Modifier.height(16.dp))
        Text("ACTIVE IN SHADE (HOLD 3S TO REMOVE)", fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
        Spacer(Modifier.height(8.dp))

        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            enabledTiles.forEach { spec ->
                val active = TilePrefs.isTileActive(context, spec.id)
                val sub = TilePrefs.getSubtitle(context, spec.id, "Ready")
                Hold3sShadeTile(
                    spec = spec,
                    active = active,
                    sub = sub,
                    onTap = { onQuickRun(spec.id) },
                    onHold3sRemove = { onRemoveFromShade(spec) }
                )
            }
        }

        Spacer(Modifier.height(18.dp))
        Text("CATEGORIES", fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
        Spacer(Modifier.height(8.dp))

        TileCatalog.categories.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { cat ->
                    val list = TileCatalog.allTiles.filter { it.category == cat }
                    val onCount = list.count { TilePrefs.isTileEnabledInPanel(context, it) }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.weight(1f).clickable { onOpenCat(cat) }
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Icon(painter = painterResource(list.first().iconRes), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                                Text("${list.size}", fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(cat, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("$onCount active in panel", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MetricBox(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(label, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f))
            Spacer(Modifier.height(4.dp))
            Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun CategoryPage(catName: String, tick: Int, onBack: () -> Unit, onOpenTile: (String) -> Unit, onChanged: () -> Unit) {
    val context = LocalContext.current
    var q by remember { mutableStateOf("") }
    val tiles = remember(catName, q, tick) {
        TileCatalog.allTiles.filter { it.category == catName && (q.isBlank() || it.name.contains(q, true) || it.description.contains(q, true)) }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        PageHeader(title = catName, meta = "${tiles.size} TILES | DEDICATED SVG ICONS", onBack = onBack)
        OutlinedTextField(
            value = q, onValueChange = { q = it },
            placeholder = { Text("Filter $catName...") },
            singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)
        )
        Spacer(Modifier.height(10.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            items(tiles, key = { it.id }) { spec ->
                val enabled = TilePrefs.isTileEnabledInPanel(context, spec)
                val sub = TilePrefs.getSubtitle(context, spec.id, "Off")
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth().clickable { onOpenTile(spec.id) }
                ) {
                    Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Icon(painter = painterResource(spec.iconRes), contentDescription = spec.name, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(spec.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text("${spec.permissionTier} | $sub", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                                Text(spec.description, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f), maxLines = 2)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = enabled, onCheckedChange = { TilePrefs.setTileEnabledInPanel(context, spec, it); onChanged() })
                    }
                }
            }
        }
    }
}

@Composable
private fun TileDetailPage(tileId: String, tick: Int, onBack: () -> Unit, onChanged: () -> Unit) {
    val context = LocalContext.current
    val spec = TileCatalog.findById(tileId) ?: return
    val enabled = remember(tick) { TilePrefs.isTileEnabledInPanel(context, spec) }
    val sub = remember(tick) { TilePrefs.getSubtitle(context, spec.id, "Off") }
    var lastTest by remember { mutableStateOf<TileExecutionResult?>(null) }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageHeader(title = spec.name, meta = "${spec.category} | ${spec.permissionTier}", onBack = onBack)
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    Icon(painter = painterResource(spec.iconRes), contentDescription = spec.name, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                }
                Spacer(Modifier.height(12.dp))
                Text(spec.description, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f))
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { lastTest = TileActionEngine.execute(context, spec.id, dryRunTest = false); onChanged() }) { Text("Run Now") }
                    if (!enabled) {
                        OutlinedButton(onClick = { TilePrefs.setTileEnabledInPanel(context, spec, true); onChanged() }) { Text("Add to Shade") }
                    }
                }
                if (enabled) {
                    Spacer(Modifier.height(12.dp))
                    Hold3sRemoveButton(
                        label = "Hold 3s to Remove from Shade",
                        onRemoved = {
                            TilePrefs.setTileEnabledInPanel(context, spec, false)
                            Toast.makeText(context, "Removed ${spec.name} from shade", Toast.LENGTH_SHORT).show()
                            onChanged()
                        }
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text("State: $sub", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                lastTest?.let {
                    Spacer(Modifier.height(6.dp))
                    Text("Diagnostic: ${if (it.ok) "PASS" else "FAIL"} - ${it.diagnostic}", fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = if (it.ok) MaterialTheme.colorScheme.primary else Color(0xFFEF4444))
                }
            }
        }
        if (spec.id.startsWith("custom_app_")) {
            val slotNum = spec.id.removePrefix("custom_app_").toIntOrNull() ?: 1
            var assigned by remember(tick) { mutableStateOf(TilePrefs.getCustomAppSlot(context, slotNum)) }
            val launchables = remember {
                val pm = context.packageManager
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                    .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
                    .distinctBy { it.second }
                    .sortedBy { it.first.lowercase() }
            }
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Assign App for Slot $slotNum", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (assigned.isBlank()) "Currently unassigned" else "Assigned: $assigned", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                    var appQuery by remember { mutableStateOf("") }
                    OutlinedTextField(
                        value = appQuery,
                        onValueChange = { appQuery = it },
                        placeholder = { Text("Search installed apps...", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )
                    launchables.filter { appQuery.isBlank() || it.first.contains(appQuery, true) || it.second.contains(appQuery, true) }.take(24).forEach { (label, pkg) ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                                TilePrefs.setCustomAppSlot(context, slotNum, pkg)
                                assigned = pkg
                                onChanged()
                                Toast.makeText(context, "Slot $slotNum -> $label", Toast.LENGTH_SHORT).show()
                            }.padding(vertical = 6.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(label, fontSize = 13.sp, fontWeight = if (pkg == assigned) FontWeight.Bold else FontWeight.Normal)
                            if (pkg == assigned) Text("SET", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelfTesterPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var results by remember { mutableStateOf<List<TestRecord>>(emptyList()) }
    var failedOnly by remember { mutableStateOf(false) }

    fun runAll() {
        results = TileCatalog.allTiles.map { spec ->
            TestRecord(spec, TileActionEngine.execute(context, spec.id, dryRunTest = true))
        }
    }

    LaunchedEffect(Unit) { if (results.isEmpty()) runAll() }

    val failed = results.filter { !it.result.ok }
    val passed = results.size - failed.size
    val shown = if (failedOnly) failed else results

    fun copyFailedReport() {
        val text = if (failed.isEmpty()) {
            "TileDeck v27.0 Self-Test: ALL ${results.size} tiles PASSED (0 failures)."
        } else {
            buildString {
                appendLine("TileDeck v27.0 Failed Tiles (${failed.size}/${results.size}):")
                failed.forEach { rec ->
                    appendLine("- ${rec.spec.id} (${rec.spec.name} | ${rec.spec.permissionTier}): ${rec.result.diagnostic}")
                }
            }.trim()
        }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("TileDeck Broken Tiles", text))
        Toast.makeText(context, if (failed.isEmpty()) "All passed report copied" else "Copied ${failed.size} non-working tiles", Toast.LENGTH_SHORT).show()
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        PageHeader(title = "Self-Tester", meta = "PASS: $passed | FAIL: ${failed.size} / ${results.size}", onBack = onBack)

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { runAll() }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) {
                Text("Test All 125", fontSize = 12.sp)
            }
            OutlinedButton(onClick = { copyFailedReport() }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) {
                Text("Copy Broken (${failed.size})", fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !failedOnly, onClick = { failedOnly = false }, label = { Text("All (${results.size})") })
            FilterChip(selected = failedOnly, onClick = { failedOnly = true }, label = { Text("Not Working (${failed.size})") })
        }
        Spacer(Modifier.height(8.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
            items(shown, key = { it.spec.id }) { rec ->
                val ok = rec.result.ok
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, if (ok) MaterialTheme.colorScheme.outline else Color(0xFFEF4444).copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${rec.spec.name} (${rec.spec.id})", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(rec.result.diagnostic, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = if (ok) MaterialTheme.colorScheme.primary else Color(0xFFEF4444))
                        }
                        if (!ok) {
                            TextButton(onClick = {
                                val line = "${rec.spec.id} (${rec.spec.name}): ${rec.result.diagnostic}"
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Tile Error", line))
                                Toast.makeText(context, "Copied failure", Toast.LENGTH_SHORT).show()
                            }) { Text("Copy", fontSize = 11.sp) }
                        } else {
                            Text("PASS", fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppLockPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var vaultUnlocked by remember { mutableStateOf(false) }
    var gateInput by remember { mutableStateOf("") }
    var gateError by remember { mutableStateOf(false) }

    if (!vaultUnlocked) {
        val currentPin = remember { TilePrefs.getAppLockPin(context) }
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("APP LOCK SETTINGS", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(6.dp))
            Text("Enter PIN to Continue", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(currentPin.length.coerceAtLeast(4)) { i ->
                    Box(
                        modifier = Modifier.size(12.dp).clip(CircleShape).background(
                            when {
                                gateError -> Color(0xFFEF4444)
                                i < gateInput.length -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.outline
                            }
                        )
                    )
                }
            }
            if (gateError) {
                Spacer(Modifier.height(8.dp))
                Text("Incorrect PIN", fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = Color(0xFFEF4444))
            }
            Spacer(Modifier.height(22.dp))
            listOf(listOf("1","2","3"), listOf("4","5","6"), listOf("7","8","9"), listOf("C","0","OK")).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                    row.forEach { k ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.size(64.dp).clickable {
                                gateError = false
                                when (k) {
                                    "C" -> gateInput = ""
                                    "OK" -> if (gateInput == currentPin) vaultUnlocked = true else { gateError = true; gateInput = "" }
                                    else -> if (gateInput.length < 8) {
                                        gateInput += k
                                        if (gateInput == currentPin) vaultUnlocked = true
                                        else if (gateInput.length >= currentPin.length) { gateError = true; gateInput = "" }
                                    }
                                }
                            }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(k, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = onBack) { Text("Back") }
        }
        return
    }

    var subTab by remember { mutableIntStateOf(0) } // 0=Apps, 1=Security (System-style PIN), 2=100 Features, 3=Intruders
    var q by remember { mutableStateOf("") }
    var featCat by remember { mutableStateOf("All") }
    var armed by remember { mutableStateOf(TilePrefs.isAppLockArmed(context)) }
    var tick by remember { mutableIntStateOf(0) }

    // System-lock-style 3-step Change PIN wizard state
    var pinStep by remember { mutableIntStateOf(0) } // 0=Verify Current, 1=Enter New, 2=Confirm New
    var stepInput by remember { mutableStateOf("") }
    var pendingNewPin by remember { mutableStateOf("") }
    var stepMsg by remember { mutableStateOf("Verify your current PIN to change passcode.") }
    var stepIsError by remember { mutableStateOf(false) }

    var duressInput by remember { mutableStateOf(AppLockFeatures.getDuressPin(context)) }
    var hintInput by remember { mutableStateOf(AppLockFeatures.getHint(context)) }

    val apps = remember {
        val pm = context.packageManager
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { InstalledAppRow(it.loadLabel(pm).toString(), it.activityInfo.packageName, toImgBitmap(it.loadIcon(pm))) }
            .distinctBy { it.pkg }
            .filter { it.pkg != context.packageName }
            .sortedBy { it.label.lowercase() }
    }
    val filteredApps = remember(q, apps) { apps.filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) } }
    val enabledFeatCount = remember(tick) { AppLockFeatures.enabledCount(context) }
    val logs = remember(tick) { AppLockFeatures.getIntruderLogs(context) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        PageHeader(
            title = "App Lock Vault",
            meta = "$enabledFeatCount / 100 FEATURES | 3S RELOCK GRACE",
            onBack = onBack,
            trailing = {
                TextButton(onClick = { vaultUnlocked = false; gateInput = "" }) {
                    Text("Lock", fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                }
            }
        )

        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = subTab == 0, onClick = { subTab = 0 }, label = { Text("Apps", fontSize = 11.5.sp) })
            FilterChip(selected = subTab == 1, onClick = { subTab = 1 }, label = { Text("Passcode", fontSize = 11.5.sp) })
            FilterChip(selected = subTab == 2, onClick = { subTab = 2 }, label = { Text("100 Features", fontSize = 11.5.sp) })
            FilterChip(selected = subTab == 3, onClick = { subTab = 3 }, label = { Text("Intruders (${logs.size})", fontSize = 11.5.sp) })
        }
        Spacer(Modifier.height(8.dp))

        when (subTab) {
            0 -> {
                // Clean normal view — NO test buttons cluttering the screen
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("App Lock Shield", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                            Text("3-second grace timer & file-picker safe", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                        }
                        Switch(checked = armed, onCheckedChange = { armed = it; TilePrefs.setAppLockArmed(context, it) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = q, onValueChange = { q = it }, placeholder = { Text("Search apps...") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                Spacer(Modifier.height(8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
                    items(filteredApps, key = { it.pkg }) { app ->
                        val locked = remember(tick) { app.pkg in TilePrefs.getLockedPackages(context) }
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                    if (app.icon != null) Image(bitmap = app.icon, contentDescription = app.label, modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)))
                                    else Box(contentAlignment = Alignment.Center, modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) { Icon(Icons.Rounded.Android, contentDescription = null) }
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(app.label, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(app.pkg, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Switch(checked = locked, onCheckedChange = { TilePrefs.setPackageLocked(context, app.pkg, it); tick++ })
                            }
                        }
                    }
                }
            }
            1 -> {
                // System-Lock-style Passcode & Security Settings
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                when (pinStep) {
                                    0 -> "Step 1 of 3: Verify Current PIN"
                                    1 -> "Step 2 of 3: Enter New PIN (4-8 digits)"
                                    else -> "Step 3 of 3: Confirm New PIN"
                                },
                                fontSize = 14.sp, fontWeight = FontWeight.SemiBold
                            )
                            Text(stepMsg, fontSize = 11.5.sp, color = if (stepIsError) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                            OutlinedTextField(
                                value = stepInput,
                                onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) { stepInput = it; stepIsError = false } },
                                label = { Text(when (pinStep) { 0 -> "Current PIN"; 1 -> "New PIN"; else -> "Confirm New PIN" }) },
                                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    val saved = TilePrefs.getAppLockPin(context)
                                    when (pinStep) {
                                        0 -> if (stepInput == saved) {
                                            pinStep = 1; stepInput = ""; stepIsError = false
                                            stepMsg = "Verified. Enter your new 4 to 8 digit PIN."
                                        } else {
                                            stepIsError = true; stepMsg = "Current PIN does not match."
                                        }
                                        1 -> if (stepInput.length >= 4) {
                                            pendingNewPin = stepInput; pinStep = 2; stepInput = ""; stepIsError = false
                                            stepMsg = "Re-enter your new PIN to confirm."
                                        } else {
                                            stepIsError = true; stepMsg = "PIN must be at least 4 digits."
                                        }
                                        else -> if (stepInput == pendingNewPin) {
                                            TilePrefs.setAppLockPin(context, pendingNewPin)
                                            pinStep = 0; stepInput = ""; pendingNewPin = ""; stepIsError = false
                                            stepMsg = "PIN updated successfully."
                                            Toast.makeText(context, "PIN changed", Toast.LENGTH_SHORT).show()
                                        } else {
                                            stepIsError = true; stepInput = ""
                                            stepMsg = "PINs did not match. Try confirming again."
                                        }
                                    }
                                }) { Text(if (pinStep == 2) "Confirm & Save" else "Next") }
                                if (pinStep > 0) {
                                    OutlinedButton(onClick = { pinStep = 0; stepInput = ""; pendingNewPin = ""; stepIsError = false; stepMsg = "Cancelled." }) { Text("Cancel") }
                                }
                            }
                        }
                    }

                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Duress / Panic PIN", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text("Entering this PIN silently exits to Home and logs a HIGH ALERT.", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(value = duressInput, onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) duressInput = it }, label = { Text("Panic PIN") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp))
                                Button(onClick = { AppLockFeatures.setDuressPin(context, duressInput); Toast.makeText(context, "Panic PIN saved", Toast.LENGTH_SHORT).show() }) { Text("Save") }
                            }
                        }
                    }

                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Security Hint", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(value = hintInput, onValueChange = { hintInput = it }, label = { Text("Optional Hint") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp))
                                Button(onClick = { AppLockFeatures.setHint(context, hintInput); Toast.makeText(context, "Hint saved", Toast.LENGTH_SHORT).show() }) { Text("Save") }
                            }
                        }
                    }

                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Emergency Failsafe", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "If stealth or decoy settings ever make unlocking hard: press Volume Up 5x rapidly OR tap the top-left corner 5x on any lock screen to force Safe Mode (standard PIN + Biometric).",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    AppLockFeatures.resetStealthToSafeMode(context)
                                    tick++
                                    Toast.makeText(context, "All stealth & decoy modes reset to Safe Mode", Toast.LENGTH_SHORT).show()
                                }) { Text("Safe Mode Reset", fontSize = 11.5.sp) }
                                OutlinedButton(onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("TileDeck Config", AppLockFeatures.exportSummaryJson(context)))
                                    Toast.makeText(context, "Config JSON copied", Toast.LENGTH_SHORT).show()
                                }) { Text("Export JSON", fontSize = 11.5.sp) }
                            }
                        }
                    }
                }
            }
            2 -> {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf("All") + AppLockFeatures.categories).forEach { cat ->
                        FilterChip(selected = featCat == cat, onClick = { featCat = cat }, label = { Text(cat, fontSize = 11.sp) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                val shownFeats = remember(featCat, tick) { AppLockFeatures.all.filter { featCat == "All" || it.category == featCat } }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
                    items(shownFeats, key = { it.key }) { feat ->
                        val on = remember(tick) { AppLockFeatures.isEnabled(context, feat.key) }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("#${feat.number}  ${feat.title}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text(feat.category, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                                    Text(feat.description, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f))
                                }
                                Spacer(Modifier.width(8.dp))
                                Switch(checked = on, onCheckedChange = { AppLockFeatures.setEnabled(context, feat.key, it); tick++ })
                            }
                        }
                    }
                }
            }
            else -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val txt = if (logs.isEmpty()) "No intruder attempts logged." else logs.joinToString("\n")
                        cm.setPrimaryClip(ClipData.newPlainText("Intruder Log", txt))
                        Toast.makeText(context, "Intruder log copied", Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.weight(1f)) { Text("Copy Log", fontSize = 12.sp) }
                    OutlinedButton(onClick = { AppLockFeatures.clearIntruderLogs(context); tick++ }, modifier = Modifier.weight(1f)) { Text("Clear Log", fontSize = 12.sp) }
                }
                Spacer(Modifier.height(10.dp))
                if (logs.isEmpty()) {
                    Text("No failed unlock attempts recorded yet.", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
                        items(logs) { line ->
                            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.4f)), modifier = Modifier.fillMaxWidth()) {
                                Text(line, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(10.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionsPage(onBack: () -> Unit, onOpenTester: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) tick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val a11y = remember(tick) { TileDeckAccessibilityService.instance != null }
    val write = remember(tick) { Settings.System.canWrite(context) }
    val dnd = remember(tick) { (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).isNotificationPolicyAccessGranted }
    val notifAccess = remember(tick) { TileDeckNotificationListener.isEnabled(context) }
    val usage = remember(tick) {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val m = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        else @Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        m == AppOpsManager.MODE_ALLOWED
    }
    val writeSecure = remember(tick) {
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
    }
    val dumpPerm = remember(tick) {
        context.checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED
    }
    val changeConfigPerm = remember(tick) {
        context.checkSelfPermission(Manifest.permission.CHANGE_CONFIGURATION) == PackageManager.PERMISSION_GRANTED
    }

    var expandSecure by remember(writeSecure) { mutableStateOf(!writeSecure) }
    val ghConfigured = remember(tick) { DynamicIslandPrefs.isGitHubConfigured(context) }
    var expandGitHub by remember(ghConfigured) { mutableStateOf(!ghConfigured) }

    var userInput by remember { mutableStateOf(DynamicIslandPrefs.load(context).githubUsername) }
    var tokenInput by remember { mutableStateOf(DynamicIslandPrefs.load(context).githubToken) }

    val pkg = context.packageName
    val secureCmd = "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS"
    val allAdbCmd = "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS && pm grant $pkg android.permission.DUMP && pm grant $pkg android.permission.CHANGE_CONFIGURATION"

    val list = listOf(
        Triple("Accessibility Service", "Shima+ Island, Edge Glow, App Lock, Instant Lock, Screenshot", a11y to Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)),
        Triple("Notification Access", "Dynamic Island Live Music (Echo/YT/Amazon) & Notification Pop-ups", notifAccess to Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)),
        Triple("Modify System Settings", "Direct Brightness, Timeout, Rotation, Haptics", write to Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$pkg"))),
        Triple("Do Not Disturb Policy", "Sound Profile, Study Mode, Meeting, Exam, Total Silence", dnd to Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)),
        Triple("Usage Access", "Foreground App Detection for App Lock", usage to Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
    )

    val grantedTotal = list.count { it.third.first } + (if (writeSecure) 1 else 0) + (if (ghConfigured) 1 else 0)
    val totalCount = list.size + 2

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        PageHeader(title = "Permissions", meta = "$grantedTotal / $totalCount READY (ZERO ROOT, ZERO OVERLAY)", onBack = onBack)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 1. Auto-shrinking Write Secure Settings Card
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, if (writeSecure) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth().clickable { expandSecure = !expandSecure }
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Write Secure Settings (Shizuku)", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (writeSecure) "SECURE: OK | DUMP: ${if (dumpPerm) "OK" else "NO"} | CONFIG: ${if (changeConfigPerm) "OK" else "NO"}"
                                    else "Unlocks Secure Settings tiles, Status Bar customizer & Private DNS",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            if (writeSecure) {
                                Text("READY", fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            } else {
                                Text("SETUP", fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = Color(0xFFF59E0B))
                            }
                        }
                        if (expandSecure) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.background,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(secureCmd, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(10.dp))
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("TileDeck Secure", secureCmd))
                                        Toast.makeText(context, "Copied pm grant command", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                ) { Text("Copy Cmd", fontSize = 11.5.sp) }
                                OutlinedButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("TileDeck All", allAdbCmd))
                                        Toast.makeText(context, "Copied all 3 pm grant commands", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                ) { Text("Copy All 3", fontSize = 11.5.sp) }
                                OutlinedButton(
                                    onClick = { tick++ },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) { Text("Check", fontSize = 11.5.sp) }
                            }
                        }
                    }
                }
            }

            // 2. Auto-shrinking GitHub Repo Permission / Token Card
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, if (ghConfigured) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth().clickable { expandGitHub = !expandGitHub }
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("GitHub Profile & Repo Access", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (ghConfigured) "Profile @${DynamicIslandPrefs.load(context).githubUsername} connected (all repos managed in Island -> Plugins)"
                                    else "Connect GitHub username + optional PAT to manage all repos on your profile",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            if (ghConfigured) {
                                Text("READY", fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            } else {
                                Text("CONNECT", fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = Color(0xFFF59E0B))
                            }
                        }
                        if (expandGitHub) {
                            OutlinedTextField(
                                value = userInput,
                                onValueChange = { userInput = it },
                                label = { Text("GitHub Username (e.g. krishna000627-pixel)", fontSize = 11.5.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = tokenInput,
                                onValueChange = { tokenInput = it },
                                label = { Text("Personal Access Token (ghp_... for private repos)", fontSize = 11.5.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        val cleanUser = userInput.trim().removePrefix("@")
                                        DynamicIslandPrefs.setGitHubUsername(context, cleanUser)
                                        DynamicIslandPrefs.setGitHubToken(context, tokenInput.trim())
                                        DynamicIslandPrefs.setGitHubEnabled(context, true)
                                        DynamicIslandPrefs.setGitHubWatchAll(context, true)
                                        GitHubMonitor.fetchProfileRepos(context) { repos, err ->
                                            val msg = if (err != null) "Saved ($err)" else "Connected! Loaded ${repos.size} profile repos"
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            GitHubMonitor.fetchLatestNow(context)
                                        }
                                        tick++
                                        if (cleanUser.isNotBlank() || tokenInput.isNotBlank()) {
                                            expandGitHub = false
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Save & Sync All Repos", fontSize = 11.5.sp) }
                            }
                        }
                    }
                }
            }

            // 3. Standard Android Permissions
            items(list) { (t, d, pair) ->
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, if (pair.first) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline), modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(t, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(d, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                        }
                        Spacer(Modifier.width(8.dp))
                        if (pair.first) Text("READY", fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        else Button(onClick = { pair.second.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); runCatching { context.startActivity(pair.second) }; tick++ }) { Text("Grant") }
                    }
                }
            }

            // 4. Quiet Self-Tester utility tucked inside Perms (removed from Home)
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth().clickable { onOpenTester() }
                ) {
                    Row(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Tile Self-Tester (125 Tiles)", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                            Text("Run silent diagnostics across all Quick Settings tiles", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                        }
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                }
            }
        }
    }
}

@Composable
private fun Hold3sShadeTile(
    spec: TileSpec,
    active: Boolean,
    sub: String,
    onTap: () -> Unit,
    onHold3sRemove: () -> Unit
) {
    val progress = remember(spec.id) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (progress.value > 0.02f) Color(0xFFEF4444)
            else if (active) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier
            .width(140.dp)
            .pointerInput(spec.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onPress = {
                        val job = scope.launch {
                            progress.snapTo(0f)
                            progress.animateTo(1f, tween(durationMillis = 3000, easing = LinearEasing))
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onHold3sRemove()
                            progress.snapTo(0f)
                        }
                        tryAwaitRelease()
                        if (job.isActive) {
                            job.cancel()
                            scope.launch { progress.animateTo(0f, tween(150)) }
                        }
                    }
                )
            }
    ) {
        Column {
            Column(modifier = Modifier.padding(12.dp)) {
                Icon(
                    painter = painterResource(spec.iconRes),
                    contentDescription = spec.name,
                    tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    spec.name,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    if (progress.value > 0.05f) "Removing ${(3.0f * (1f - progress.value)).toInt() + 1}s..." else sub,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    color = if (progress.value > 0.05f) Color(0xFFEF4444)
                    else if (active) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Color.Transparent)
            ) {
                if (progress.value > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(progress.value)
                            .background(Color(0xFFEF4444))
                    )
                }
            }
        }
    }
}

@Composable
private fun Hold3sRemoveButton(label: String, onRemoved: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0x1AEF4444),
        border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        val job = scope.launch {
                            progress.snapTo(0f)
                            progress.animateTo(1f, tween(durationMillis = 3000, easing = LinearEasing))
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onRemoved()
                            progress.snapTo(0f)
                        }
                        tryAwaitRelease()
                        if (job.isActive) {
                            job.cancel()
                            scope.launch { progress.animateTo(0f, tween(150)) }
                        }
                    }
                )
            }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (progress.value > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progress.value)
                        .background(Color(0x55EF4444))
                )
            }
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (progress.value > 0.05f) "Keep holding (${(3.0f * (1f - progress.value)).toInt() + 1}s)..." else label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFFEF4444)
                )
            }
        }
    }
}
