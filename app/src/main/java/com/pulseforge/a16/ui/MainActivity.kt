package com.pulseforge.a16.ui

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulseforge.a16.R
import com.pulseforge.a16.autodetect.AutoPrefs
import com.pulseforge.a16.autodetect.GameAutoDetectService
import com.pulseforge.a16.booster.AutoLagHealer
import com.pulseforge.a16.booster.JavaEmulatorTurbo
import com.pulseforge.a16.overlay.GameBoosterOverlayService
import com.pulseforge.a16.slm.SlmAdvice
import com.pulseforge.a16.slm.SlmEngine
import com.pulseforge.a16.telemetry.TelemetryCollector
import com.pulseforge.a16.telemetry.ThermalHeadroomMonitor

data class PermissionState(
    val overlay: Boolean,
    val accessibility: Boolean,
    val batteryUnrestricted: Boolean,
    val writeSettings: Boolean,
    val dndPolicy: Boolean
) {
    val coreReady: Boolean get() = overlay && accessibility && batteryUnrestricted
    val count: Int get() = listOf(overlay, accessibility, batteryUnrestricted, writeSettings, dndPolicy).count { it }
}

class MainActivity : ComponentActivity() {
    private var refreshTick by mutableIntStateOf(0)
    override fun onResume() { super.onResume(); refreshTick++ }

    private fun checkPerms(): PermissionState {
        val overlay = Settings.canDrawOverlays(this)
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        val exp = ComponentName(this, GameAutoDetectService::class.java).flattenToString()
        val a11y = enabled.contains(exp, ignoreCase = true) || enabled.contains(GameAutoDetectService::class.java.simpleName, ignoreCase = true)
        val batt = (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        val writeS = Settings.System.canWrite(this)
        val dnd = (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).isNotificationPolicyAccessGranted
        return PermissionState(overlay, a11y, batt, writeS, dnd)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val slm = SlmEngine(this)
        setContent {
            val perms = remember(refreshTick) { checkPerms() }
            CleanPulseForgeApp(
                ctx = this,
                slm = slm,
                perms = perms,
                onOverlayPerm = { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) },
                onA11yPerm = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                onBattPerm = { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) },
                onWritePerm = { startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))) },
                onDndPerm = { startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) },
                onAppInfo = { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) },
                onShowOverlay = { pkg ->
                    if (Settings.canDrawOverlays(this)) {
                        startForegroundService(Intent(this, GameBoosterOverlayService::class.java).apply {
                            action = GameBoosterOverlayService.ACTION_SHOW_FOR_GAME
                            putExtra(GameBoosterOverlayService.EXTRA_GAME_PKG, pkg)
                        })
                    }
                },
                onHideOverlay = {
                    startService(Intent(this, GameBoosterOverlayService::class.java).apply { action = GameBoosterOverlayService.ACTION_HIDE })
                }
            )
        }
    }
}

/**
 * Calm, Uncluttered One UI 9.0 Design:
 * - Only 3 bottom-weighted tabs: Boost | Games | Setup
 * - Generous spacing, soft tonal cards, progressive disclosure for advanced tools.
 */
@Composable
private fun CleanPulseForgeApp(
    ctx: Context,
    slm: SlmEngine,
    perms: PermissionState,
    onOverlayPerm: () -> Unit,
    onA11yPerm: () -> Unit,
    onBattPerm: () -> Unit,
    onWritePerm: () -> Unit,
    onDndPerm: () -> Unit,
    onAppInfo: () -> Unit,
    onShowOverlay: (String) -> Unit,
    onHideOverlay: () -> Unit
) {
    val bg = Color(0xFF070B12)
    val card = Color(0xFF101724)
    val cardAlt = Color(0xFF162033)
    val accent = Color(0xFF38BDF8)
    val ok = Color(0xFF34D399)
    val warn = Color(0xFFFBBF24)
    val muted = Color(0xFF94A3B8)

    var tab by remember { mutableIntStateOf(if (perms.coreReady) 0 else 2) }
    var autoHeal by remember { mutableStateOf(AutoLagHealer.enabled) }
    var autoLaunch by remember { mutableStateOf(AutoPrefs.isAutoEnabled(ctx)) }
    var metrics by remember { mutableStateOf(TelemetryCollector.read(ctx)) }
    var statusText by remember { mutableStateOf("System ready") }
    var showAi by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var advice by remember { mutableStateOf<SlmAdvice?>(null) }

    val adpf = remember(metrics) { ThermalHeadroomMonitor.sample(ctx, metrics.batteryTempC, metrics.isCharging) }
    val games = remember { slm.listGameProfiles() }
    val javaPlan = remember(metrics) { JavaEmulatorTurbo.buildPlan("net.kdt.pojavlaunch", metrics.ramFreeMb, metrics.batteryTempC) }

    Column(Modifier.fillMaxSize().background(bg).systemBarsPadding()) {
        // Minimal One UI header
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(painterResource(id = R.drawable.pulseforge_logo), contentDescription = "PulseForge", modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("PulseForge", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (perms.coreReady) "Auto-Detect Ready · Close app anytime" else "Setup: ${perms.count}/5 permissions",
                    color = if (perms.coreReady) ok else warn, fontSize = 12.sp
                )
            }
        }

        // Spacious Content Area
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (tab) {
                0 -> {
                    // Calm Hero Status Card
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(card).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            if (metrics.ramFreeMb < 750 || adpf.headroom >= 0.80f) "Needs Attention" else "Smooth & Ready",
                            color = if (metrics.ramFreeMb < 750 || adpf.headroom >= 0.80f) warn else ok,
                            fontSize = 22.sp, fontWeight = FontWeight.Bold
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            SimpleStat("Free RAM", "${metrics.ramFreeMb} MB", Color.White, muted)
                            SimpleStat("Temp", "${metrics.batteryTempC}°C", Color.White, muted)
                            SimpleStat("Headroom", "${adpf.headroom}", Color.White, muted)
                        }
                        Button(
                            onClick = {
                                val res = AutoLagHealer.evaluateAndHeal(ctx, force = true)
                                metrics = TelemetryCollector.read(ctx)
                                statusText = res.summaryTa
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("Auto-Fix Lag Now", fontSize = 14.sp, modifier = Modifier.padding(vertical = 4.dp)) }
                        Text(statusText, color = muted, fontSize = 12.sp)
                    }

                    // Simple Switches Card
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(card).padding(horizontal = 18.dp, vertical = 10.dp)) {
                        SwitchLine("Auto-Heal on Lag / Heat", "Trims RAM, DND & brightness automatically", autoHeal, muted) {
                            autoHeal = it; AutoLagHealer.enabled = it
                        }
                        HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
                        SwitchLine("Auto-Show Slide-Bar", "Appears when any game opens", autoLaunch, muted) {
                            autoLaunch = it; AutoPrefs.setAutoEnabled(ctx, it)
                        }
                    }

                    // Compact Preview Row
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { onShowOverlay("com.pubg.imobile") }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                            Text("Preview Bar", fontSize = 13.sp)
                        }
                        OutlinedButton(onClick = onHideOverlay, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                            Text("Hide", fontSize = 13.sp)
                        }
                    }
                }

                1 -> {
                    // Clean Minecraft Java Card
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(card).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Minecraft Java Turbo", color = accent, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("Safe Heap: -Xmx${javaPlan.safeXmxMb}M · ${javaPlan.recommendedRenderer} · ${javaPlan.resScalePct}%", color = Color.White, fontSize = 12.5.sp)
                        Text("PojavLauncher, Zalith 1/2, FCL, MojoLauncher auto-detected.", color = muted, fontSize = 11.5.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                JavaEmulatorTurbo.copyJvmArgsToClipboard(ctx, javaPlan.jvmArgs)
                                statusText = "JVM flags copied"
                            }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("Copy JVM Flags", fontSize = 12.sp) }
                            OutlinedButton(onClick = { onShowOverlay("net.kdt.pojavlaunch") }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("Test Bar", fontSize = 12.sp) }
                        }
                    }

                    // Neat Game Profiles List
                    games.forEach { g ->
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(card).padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(g.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text("${g.graphics}  ·  ${g.fpsSetting}", color = ok, fontSize = 12.sp)
                        }
                    }
                }

                2 -> {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(card).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("One-Time Setup", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("Allow once, then close PulseForge. Slide-Bar opens automatically inside games.", color = muted, fontSize = 12.sp)
                        PermLine("Display Over Other Apps", perms.overlay, onOverlayPerm, ok, warn)
                        PermLine("Game Auto-Detect (Accessibility)", perms.accessibility, onA11yPerm, ok, warn)
                        PermLine("Battery Unrestricted", perms.batteryUnrestricted, onBattPerm, ok, warn)
                        PermLine("Auto Brightness Relief (Optional)", perms.writeSettings, onWritePerm, ok, accent)
                        PermLine("Do Not Disturb Focus (Optional)", perms.dndPolicy, onDndPerm, ok, accent)
                        TextButton(onClick = onAppInfo) { Text("Samsung Never Sleeping Apps guide →", color = warn, fontSize = 12.sp) }
                    }

                    // Progressive disclosure for AI Helper
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(card).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth().clickable { showAi = !showAi }, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Ask AI Helper (${slm.modelName})", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(if (showAi) "▴" else "▾", color = muted)
                        }
                        if (showAi) {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                label = { Text("Describe lag / freeze") },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                    cursorColor = accent,
                                    focusedBorderColor = accent,
                                    unfocusedBorderColor = muted.copy(alpha = 0.45f),
                                    focusedLabelColor = accent,
                                    unfocusedLabelColor = muted
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(onClick = { advice = slm.classify(query) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Text("Analyze") }
                            advice?.let { Text("${it.titleTa}: ${it.adviceTa}", color = Color(0xFFDCE7F5), fontSize = 12.5.sp) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        // One UI Bottom Navigation Bar (3 clean thumb-zone tabs!)
        Row(
            Modifier.fillMaxWidth().background(cardAlt).padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            listOf("Boost", "Games", "Setup").forEachIndexed { idx, label ->
                val sel = tab == idx
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp))
                        .background(if (sel) accent.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { tab = idx }
                        .padding(horizontal = 24.dp, vertical = 9.dp)
                ) {
                    Text(label, color = if (sel) accent else muted, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, fontSize = 13.5.sp)
                }
            }
        }
    }
}

@Composable
private fun SimpleStat(label: String, value: String, vColor: Color, lColor: Color) {
    Column {
        Text(value, color = vColor, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(label, color = lColor, fontSize = 11.sp)
    }
}

@Composable
private fun SwitchLine(title: String, sub: String, checked: Boolean, muted: Color, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(sub, color = muted, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PermLine(label: String, okFlag: Boolean, onClick: () -> Unit, okColor: Color, pendColor: Color) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF162033))
            .clickable { onClick() }.padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color.White, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
        Text(if (okFlag) "Done ✓" else "Allow →", color = if (okFlag) okColor else pendColor, fontWeight = FontWeight.Bold, fontSize = 12.sp)
    }
}
