package com.krishna.tiledeck.ui

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.krishna.tiledeck.R
import com.krishna.tiledeck.accessibility.TileDeckAccessibilityService
import com.krishna.tiledeck.essentials.EdgeLightingController
import com.krishna.tiledeck.essentials.EssentialsEngine
import com.krishna.tiledeck.essentials.EssentialsPrefs
import com.krishna.tiledeck.island.DynamicIslandController
import com.krishna.tiledeck.island.DynamicIslandPrefs
import com.krishna.tiledeck.island.GitHubMonitor
import com.krishna.tiledeck.island.TileDeckNotificationListener
import com.krishna.tiledeck.tiles.TileActionEngine

private enum class IslandSubPage(val label: String, val iconRes: Int) {
    LIVE("Live", R.drawable.ic_qs_dynamic_island),
    SHAPE("Shape", R.drawable.ic_island_split_pill),
    GLOW("Glow", R.drawable.ic_island_edge_glow),
    PLUGINS("Plugins", R.drawable.ic_island_github)
}

@Composable
fun DynamicIslandStudioScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var subPage by remember { mutableStateOf(IslandSubPage.LIVE) }
    var resumeTick by remember { mutableIntStateOf(0) }
    var cfg by remember { mutableStateOf(DynamicIslandPrefs.load(context)) }
    var ess by remember { mutableStateOf(EssentialsPrefs.load(context)) }
    var profileRepos by remember { mutableStateOf(DynamicIslandPrefs.getCachedProfileRepos(context)) }
    var repoFilter by remember { mutableStateOf("") }
    var calibStatus by remember { mutableStateOf("Moto G35 5G  |  1080x2400 Center Cutout") }
    var ghStatus by remember {
        mutableStateOf(
            GitHubMonitor.lastState?.let { "${it.headline} (${it.repo})" }
                ?: "Ready to monitor all repos on @${cfg.githubUsername}"
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                cfg = DynamicIslandPrefs.load(context)
                ess = EssentialsPrefs.load(context)
                profileRepos = DynamicIslandPrefs.getCachedProfileRepos(context)
                resumeTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val a11yReady = remember(resumeTick) { TileDeckAccessibilityService.instance != null }
    val notifReady = remember(resumeTick) { TileDeckNotificationListener.isEnabled(context) }
    val secureReady = remember(resumeTick) { TileActionEngine.hasWriteSecureSettings(context) }

    val obsidianBg = Color(0xFF04060A)
    val glassSurface = Color(0xFF0D1119)
    val hairline = Color(0xFF1E2636)
    val accent = when (cfg.islandTheme) {
        "glass" -> Color(0xFF38BDF8)
        "cyber" -> Color(0xFFC084FC)
        "sunset" -> Color(0xFFFB923C)
        else -> Color(0xFF34D399)
    }

    fun syncIsland() {
        cfg = DynamicIslandPrefs.load(context)
        DynamicIslandController.syncFromPrefs(context)
    }

    fun syncEss() {
        ess = EssentialsPrefs.load(context)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF080D16), obsidianBg, obsidianBg)
                )
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        // Sleek Shima+ Studio Header + Master Switch
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("ISLAND STUDIO", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                Text("Shima+ Engine", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
            Switch(
                checked = cfg.enabled,
                onCheckedChange = { on ->
                    if (on && !a11yReady) Toast.makeText(context, "Enable TileDeck Accessibility in Perms tab", Toast.LENGTH_SHORT).show()
                    DynamicIslandPrefs.setEnabled(context, on)
                    syncIsland()
                }
            )
        }

        Spacer(Modifier.height(12.dp))

        // Live Aesthetic Pill Preview Mockup
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.horizontalGradient(listOf(Color(0xFF0C121E), Color(0xFF101828), Color(0xFF0C121E))))
                .padding(vertical = 18.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.Black,
                    border = if (cfg.showBorder) BorderStroke(1.dp, accent.copy(alpha = 0.5f)) else null,
                    modifier = Modifier.width(156.dp).height(34.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Icon(
                            painter = painterResource(if (cfg.compactStyle == "waves_audio") R.drawable.ic_island_music else R.drawable.ic_island_bolt),
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF111827))
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_island_audio_sign),
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                if (cfg.splitSecondBall) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black,
                        border = if (cfg.showBorder) BorderStroke(1.dp, accent.copy(alpha = 0.55f)) else null,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(if (cfg.githubEnabled) R.drawable.ic_island_github else R.drawable.ic_island_bolt),
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Multi-Page Pill Sub-Navigation (Live | Shape | Glow | Plugins)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IslandSubPage.entries.forEach { page ->
                val selected = subPage == page
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (selected) accent.copy(alpha = 0.18f) else glassSurface,
                    border = BorderStroke(1.dp, if (selected) accent else hairline),
                    modifier = Modifier.clickable { subPage = page }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            painter = painterResource(page.iconRes),
                            contentDescription = page.label,
                            tint = if (selected) accent else Color(0xFF94A3B8),
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            page.label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) Color.White else Color(0xFF94A3B8)
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Multi-Page Content
        AnimatedContent(
            targetState = subPage,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            label = "island_subpage",
            modifier = Modifier.weight(1f)
        ) { page ->
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (page) {
                    IslandSubPage.LIVE -> {
                        StudioCard(glassSurface, hairline) {
                            Text("LIVE MORPH TRIGGERS (ISOLATED TEST DATA)", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                            Text("Expanding any test pill shows preview data, never real media. Tap 2nd Ball independently in Dual mode.", fontSize = 11.sp, color = Color(0xFF94A3B8))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StudioPillBtn("Music", R.drawable.ic_island_music, accent, Modifier.weight(1f)) {
                                    DynamicIslandController.triggerTestEvent(context, "music"); syncIsland()
                                }
                                StudioPillBtn("2nd Ball", R.drawable.ic_island_split_pill, accent, Modifier.weight(1f)) {
                                    DynamicIslandController.triggerTestEvent(context, "dual"); syncIsland()
                                }
                                StudioPillBtn("Notif", R.drawable.ic_island_bell, accent, Modifier.weight(1f)) {
                                    DynamicIslandController.triggerTestEvent(context, "notif"); syncIsland()
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StudioPillBtn("Charge", R.drawable.ic_island_bolt, accent, Modifier.weight(1f)) {
                                    DynamicIslandController.triggerTestEvent(context, "charge"); syncIsland()
                                }
                                StudioPillBtn("GitHub CI", R.drawable.ic_island_github, accent, Modifier.weight(1f)) {
                                    DynamicIslandController.triggerTestEvent(context, "github"); syncIsland()
                                }
                            }
                        }

                        StudioCard(glassSurface, hairline) {
                            Text("MOTO G35 5G AUTO-ALIGNMENT", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                            Text(calibStatus, fontSize = 12.sp, color = Color(0xFF94A3B8))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { calibStatus = DynamicIslandPrefs.autoCalibrateFromCutout(context); syncIsland() },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF02130D))
                                ) { Text("Auto-Detect Cutout", fontSize = 11.5.sp, fontWeight = FontWeight.Bold) }
                                OutlinedButton(
                                    onClick = { DynamicIslandPrefs.resetMotoG35Preset(context); calibStatus = "Moto G35 Preset restored"; syncIsland() },
                                    modifier = Modifier.weight(1f)
                                ) { Text("G35 Preset", fontSize = 11.5.sp) }
                            }
                        }

                        StudioCard(glassSurface, hairline) {
                            Text("ACTIVE MODULES & AUTO-HIDE", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                            if (!notifReady) {
                                Text("Enable Notification Access in Perms for Echo/YT/Amazon Music & Telegram.", fontSize = 11.5.sp, color = Color(0xFFF59E0B))
                            }
                            Text("Auto-Hide Alerts & CI After: ${cfg.autoHideSec} sec", fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = Color(0xFFCBD5E1))
                            Slider(
                                value = cfg.autoHideSec.toFloat(),
                                onValueChange = { DynamicIslandPrefs.setAutoHideSec(context, it.toInt()); syncIsland() },
                                valueRange = 3f..15f
                            )
                            StudioSwitch("Live Media Player & Scrubber", cfg.showMedia) { DynamicIslandPrefs.setShowMedia(context, it); syncIsland() }
                            StudioSwitch("Notification Banners", cfg.showNotifications) { DynamicIslandPrefs.setShowNotifications(context, it); syncIsland() }
                            StudioSwitch("TurboPower Charging HUD", cfg.showCharging) { DynamicIslandPrefs.setShowCharging(context, it); syncIsland() }
                            StudioSwitch("Auto-Hide in Landscape Games", cfg.hideInLandscape) { DynamicIslandPrefs.setHideInLandscape(context, it); syncIsland() }
                            StudioSwitch("Zero-Footprint (Hide When Idle)", cfg.hideWhenIdle) { DynamicIslandPrefs.setHideWhenIdle(context, it); syncIsland() }
                        }
                    }

                    IslandSubPage.SHAPE -> {
                        StudioCard(glassSurface, hairline) {
                            Text("SECOND BALL / TEARDROP SPLIT", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                            StudioSwitch("Hide Pill Boundary Border (Seamless)", !cfg.showBorder) {
                                DynamicIslandPrefs.setShowBorder(context, !it); syncIsland()
                            }
                            StudioSwitch("Detached Second Ball Bubble", cfg.splitSecondBall) {
                                DynamicIslandPrefs.setSplitSecondBall(context, it); syncIsland()
                            }
                            Text("COMPACT WING LAYOUT", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("waves_audio" to "Waves + Audio", "art_waves" to "Art + Waves", "minimal" to "Minimal").forEach { (id, lbl) ->
                                    val sel = cfg.compactStyle == id
                                    OutlinedButton(
                                        onClick = { DynamicIslandPrefs.setCompactStyle(context, id); syncIsland() },
                                        modifier = Modifier.weight(1f),
                                        border = BorderStroke(1.dp, if (sel) accent else hairline),
                                        contentPadding = PaddingValues(6.dp)
                                    ) { Text(lbl, fontSize = 10.5.sp, color = if (sel) accent else Color(0xFFCBD5E1)) }
                                }
                            }
                            Text("STRETCH DIRECTION", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("left" to "Stretch Left", "center" to "Center", "right" to "Stretch Right").forEach { (id, lbl) ->
                                    val sel = cfg.stretchMode == id
                                    OutlinedButton(
                                        onClick = { DynamicIslandPrefs.setStretchMode(context, id); syncIsland() },
                                        modifier = Modifier.weight(1f),
                                        border = BorderStroke(1.dp, if (sel) accent else hairline),
                                        contentPadding = PaddingValues(6.dp)
                                    ) { Text(lbl, fontSize = 10.5.sp, color = if (sel) accent else Color(0xFFCBD5E1)) }
                                }
                            }
                        }

                        StudioCard(glassSurface, hairline) {
                            Text("FINE GEOMETRY (MOTO G35)", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                            Text("Vertical Y: ${cfg.offsetYDp} dp  |  Horizontal X: ${cfg.offsetXDp} dp", fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = Color(0xFFCBD5E1))
                            Slider(value = cfg.offsetYDp.toFloat(), onValueChange = { DynamicIslandPrefs.setOffsetYDp(context, it.toInt()); syncIsland() }, valueRange = -12f..40f)
                            Slider(value = cfg.offsetXDp.toFloat(), onValueChange = { DynamicIslandPrefs.setOffsetXDp(context, it.toInt()); syncIsland() }, valueRange = -40f..40f)
                            Text("Height: ${cfg.pillHeightDp} dp  |  Compact Width: ${cfg.collapsedWidthDp} dp", fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = Color(0xFFCBD5E1))
                            Slider(value = cfg.pillHeightDp.toFloat(), onValueChange = { DynamicIslandPrefs.setPillHeightDp(context, it.toInt()); syncIsland() }, valueRange = 24f..44f)
                            Slider(value = cfg.collapsedWidthDp.toFloat(), onValueChange = { DynamicIslandPrefs.setCollapsedWidthDp(context, it.toInt()); syncIsland() }, valueRange = 96f..190f)
                        }
                    }

                    IslandSubPage.GLOW -> {
                        StudioCard(glassSurface, hairline) {
                            Text("ISLAND AESTHETIC THEME", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("obsidian" to "Obsidian", "glass" to "Frosted", "emerald" to "Emerald", "cyber" to "Cyber", "sunset" to "Sunset").forEach { (id, lbl) ->
                                    val sel = cfg.islandTheme == id
                                    OutlinedButton(
                                        onClick = { DynamicIslandPrefs.setIslandTheme(context, id); syncIsland() },
                                        border = BorderStroke(1.dp, if (sel) accent else hairline),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) { Text(lbl, fontSize = 11.5.sp, color = if (sel) accent else Color(0xFFCBD5E1)) }
                                }
                            }
                        }

                        StudioCard(glassSurface, hairline) {
                            Text("NOTIFICATION EDGE LIGHTING", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                            StudioSwitch("120Hz Screen-Edge Neon Glow", ess.edgeLightingEnabled) { on ->
                                EssentialsPrefs.setEdgeLightingEnabled(context, on); syncEss()
                                if (on) EdgeLightingController.triggerPulse(context, forcePreview = true)
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("cyber" to "Cyber", "emerald" to "Emerald", "sunset" to "Sunset", "white" to "White").forEach { (id, lbl) ->
                                    val sel = ess.edgeStyle == id
                                    OutlinedButton(
                                        onClick = { EssentialsPrefs.setEdgeStyle(context, id); syncEss(); EdgeLightingController.triggerPulse(context, forcePreview = true) },
                                        modifier = Modifier.weight(1f),
                                        border = BorderStroke(1.dp, if (sel) accent else hairline),
                                        contentPadding = PaddingValues(4.dp)
                                    ) { Text(lbl, fontSize = 10.5.sp, color = if (sel) accent else Color(0xFFCBD5E1)) }
                                }
                            }
                            Text("Width: ${ess.edgeStrokeDp} dp  |  Corner: ${ess.edgeCornerDp} dp", fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = Color(0xFFCBD5E1))
                            Slider(value = ess.edgeStrokeDp.toFloat(), onValueChange = { EssentialsPrefs.setEdgeStrokeDp(context, it.toInt()); syncEss() }, valueRange = 3f..14f)
                            Slider(value = ess.edgeCornerDp.toFloat(), onValueChange = { EssentialsPrefs.setEdgeCornerDp(context, it.toInt()); syncEss() }, valueRange = 16f..52f)
                            Button(
                                onClick = { EdgeLightingController.triggerPulse(context, forcePreview = true) },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF02130D))
                            ) { Text("Test Edge Glow", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                        }

                        StudioCard(glassSurface, hairline) {
                            Text("REAR FLASH ALERTS", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                            StudioSwitch("Double-Pulse Rear LED on Notifications", ess.flashOnNotif) {
                                EssentialsPrefs.setFlashOnNotif(context, it); syncEss()
                            }
                            OutlinedButton(
                                onClick = { EssentialsEngine.triggerFlashPulse(context, forcePreview = true) },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Test Rear Flash Pulse", fontSize = 11.5.sp) }
                        }
                    }

                    IslandSubPage.PLUGINS -> {
                        StudioCard(glassSurface, hairline) {
                            Text("GITHUB PROFILE REPO MANAGER", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                            StudioSwitch("Live GitHub CI Alerts (Auto-Hide ${cfg.autoHideSec}s)", cfg.githubEnabled) {
                                DynamicIslandPrefs.setGitHubEnabled(context, it); syncIsland()
                            }
                            StudioSwitch("Watch All Profile Repos (@${cfg.githubUsername})", cfg.githubWatchAll) {
                                DynamicIslandPrefs.setGitHubWatchAll(context, it); syncIsland()
                            }
                            Text(ghStatus, fontSize = 12.sp, color = Color.White)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        ghStatus = "Syncing repos for @${cfg.githubUsername}..."
                                        GitHubMonitor.fetchProfileRepos(context) { repos, err ->
                                            profileRepos = repos
                                            ghStatus = if (err != null) "Sync issue: $err"
                                            else "Loaded ${repos.size} repos from profile"
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF02130D)),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                                ) { Text("Sync Profile Repos", fontSize = 11.5.sp, fontWeight = FontWeight.Bold) }
                                OutlinedButton(
                                    onClick = {
                                        ghStatus = "Scanning profile CI runs..."
                                        GitHubMonitor.fetchLatestNow(context) { st ->
                                            ghStatus = "${st.headline} (${st.repo.substringAfter("/")})"
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                                ) { Text("Check CI Now", fontSize = 11.5.sp) }
                            }

                            if (profileRepos.isNotEmpty()) {
                                OutlinedTextField(
                                    value = repoFilter,
                                    onValueChange = { repoFilter = it },
                                    placeholder = { Text("Filter ${profileRepos.size} profile repos...", fontSize = 12.sp) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                val shownRepos = profileRepos.filter {
                                    repoFilter.isBlank() || it.name.contains(repoFilter, true)
                                }.take(15)
                                shownRepos.forEach { repo ->
                                    val selected = cfg.githubWatchAll || repo.fullName in cfg.githubSelectedRepos
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color(0xFF111723),
                                        border = BorderStroke(1.dp, if (selected) accent.copy(alpha = 0.45f) else hairline),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(repo.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(
                                                    "${if (repo.isPrivate) "PRIVATE" else "PUBLIC"} | ${repo.defaultBranch}",
                                                    fontSize = 10.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = accent
                                                )
                                            }
                                            TextButton(
                                                onClick = {
                                                    ghStatus = "Checking ${repo.name}..."
                                                    GitHubMonitor.checkSingleRepo(context, repo.fullName) { st ->
                                                        ghStatus = "${st.headline} (${repo.name})"
                                                    }
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                            ) { Text("CI", fontSize = 11.sp, color = accent) }
                                            if (!cfg.githubWatchAll) {
                                                Switch(
                                                    checked = repo.fullName in cfg.githubSelectedRepos,
                                                    onCheckedChange = { on ->
                                                        DynamicIslandPrefs.toggleGitHubSelectedRepo(context, repo.fullName, on)
                                                        syncIsland()
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                Text("Tap 'Sync Profile Repos' (or connect PAT in Perms tab) to manage all repos on your profile.", fontSize = 11.5.sp, color = Color(0xFF94A3B8))
                            }
                        }

                        StudioCard(glassSurface, hairline) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("STATUS BAR ICONS (ESSENTIALS)", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                                TextButton(onClick = {
                                    EssentialsPrefs.clearHiddenStatusIcons(context)
                                    EssentialsEngine.applyStatusBarBlacklist(context, emptySet())
                                    syncEss()
                                }) { Text("Restore All", fontSize = 11.sp) }
                            }
                            if (!secureReady) {
                                Text("Grant WRITE_SECURE_SETTINGS in Perms tab for status bar control.", fontSize = 11.5.sp, color = Color(0xFFF59E0B))
                            }
                            StudioSwitch("Show Clock Seconds (HH:MM:SS)", ess.clockSeconds) {
                                EssentialsEngine.applyClockSeconds(context, it); syncEss()
                            }
                            EssentialsPrefs.statusBarSlots.forEach { (slot, label) ->
                                val hidden = slot in ess.hiddenStatusIcons
                                StudioSwitch("Hide $label", hidden) { hide ->
                                    val next = EssentialsPrefs.toggleHiddenStatusIcon(context, slot, hide)
                                    EssentialsEngine.applyStatusBarBlacklist(context, next)
                                    syncEss()
                                }
                            }
                        }

                        StudioCard(glassSurface, hairline) {
                            Text("DYNAMIC NIGHT LIGHT (PER-APP)", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent)
                            StudioSwitch("Auto-Warm Display in Selected Apps", ess.dynamicNightLight) {
                                EssentialsPrefs.setDynamicNightLight(context, it); syncEss()
                            }
                            if (ess.dynamicNightLight) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("com.android.chrome" to "Chrome", "org.telegram.messenger" to "Telegram", "com.whatsapp" to "WhatsApp").forEach { (pkg, lbl) ->
                                        val sel = pkg in ess.nightLightPackages
                                        OutlinedButton(
                                            onClick = { EssentialsPrefs.toggleNightLightPackage(context, pkg, !sel); syncEss() },
                                            modifier = Modifier.weight(1f),
                                            border = BorderStroke(1.dp, if (sel) accent else hairline),
                                            contentPadding = PaddingValues(6.dp)
                                        ) { Text(lbl, fontSize = 11.sp, color = if (sel) accent else Color(0xFFCBD5E1)) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioCard(bg: Color, border: Color, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun StudioSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = Color(0xFFE2E8F0), modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun StudioPillBtn(label: String, iconRes: Int, accent: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF131926),
        border = BorderStroke(1.dp, Color(0xFF232D42)),
        modifier = modifier.clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painter = painterResource(iconRes), contentDescription = label, tint = accent, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
        }
    }
}
