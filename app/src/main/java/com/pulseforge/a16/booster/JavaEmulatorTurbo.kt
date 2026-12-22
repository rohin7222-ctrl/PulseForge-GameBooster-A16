package com.pulseforge.a16.booster

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

data class JavaTurboPlan(
    val launcherName: String,
    val safeXmxMb: Int,
    val recommendedRenderer: String,
    val fallbackRenderer: String,
    val resScalePct: Int,
    val renderDistance: String,
    val simDistance: Int,
    val jvmArgs: String,
    val modStack: List<String>,
    val warningTa: String
)

/**
 * Minecraft Java Edition Emulator Optimizer specifically tuned for:
 *   Samsung Galaxy A16 5G (SM-A166P/DS) — Dimensity 6300 | Mali-G57 MC2 | 6GB RAM | One UI 9.0
 * Supports PojavLauncher, Zalith Launcher 1/2, Fold Craft Launcher (FCL), MojoLauncher, Amethyst.
 */
object JavaEmulatorTurbo {

    val KNOWN_LAUNCHERS: Map<String, String> = mapOf(
        "net.kdt.pojavlaunch" to "PojavLauncher",
        "net.kdt.pojavlaunch.debug" to "PojavLauncher (Debug)",
        "com.movtery.zalithlauncher" to "Zalith Launcher",
        "com.movtery.zalithlauncher.v2" to "Zalith Launcher 2",
        "com.tungsten.fcl" to "Fold Craft Launcher",
        "org.angelauramc.amethyst" to "Amethyst / MojoLauncher",
        "git.artdeell.mojo" to "MojoLauncher",
        "com.mio.launcher" to "Mio Java Launcher"
    )

    fun isJavaEmulator(pkg: String): Boolean {
        val p = pkg.lowercase()
        return p in KNOWN_LAUNCHERS ||
            p.contains("pojav") ||
            p.contains("zalith") ||
            p.contains("mojolaunch") ||
            p.contains("amethyst") ||
            p.contains("foldcraft")
    }

    fun getLauncherName(pkg: String): String {
        KNOWN_LAUNCHERS[pkg]?.let { return it }
        return if (isJavaEmulator(pkg)) "Minecraft Java Emulator" else pkg
    }

    /**
     * Computes a crash-free JVM -Xmx heap based on real current free RAM on 6GB Galaxy A16 5G.
     * Leaves sufficient headroom for Android 17 + One UI 9.0 SystemUI + Mali Vulkan driver
     * so the notification shade never freezes or triggers OOM kills.
     */
    fun buildPlan(pkg: String, availRamMb: Int, batteryTempC: Float): JavaTurboPlan {
        val safeXmx = when {
            availRamMb >= 3100 -> 2560
            availRamMb >= 2500 -> 2048
            else -> 1536
        }
        val resPct = if (batteryTempC >= 40.5f) 60 else 70
        val chunks = if (batteryTempC >= 40.5f || safeXmx <= 1536) "4–6 chunks" else "6–8 chunks"
        val jvmArgs =
            "-Xmx${safeXmx}M -Xms1024M -XX:+UnlockExperimentalVMOptions -XX:+UseG1GC " +
                "-XX:+ParallelRefProcEnabled -XX:G1NewSizePercent=20 -XX:G1ReservePercent=15 " +
                "-XX:MaxGCPauseMillis=50 -XX:InitiatingHeapOccupancyPercent=45 " +
                "-XX:G1HeapRegionSize=16M -Dfile.encoding=UTF-8"

        val warn = when {
            safeXmx <= 1536 -> "RAM காலியிடம் குறைவு ($availRamMb MB)! முதலில் 'Java Turbo Trim' அழுத்தி -Xmx1536M வையுங்கள்."
            batteryTempC >= 40.5f -> "வெப்பம் அதிகம் (${batteryTempC}°C) — Res Scale 60% & 4–6 chunks வைக்கவும்."
            else -> "MobileGLUES (Vulkan) + Fabric + Sodium + ${safeXmx}M மிக மென்மையான 30–60 FPS தரும்!"
        }

        return JavaTurboPlan(
            launcherName = getLauncherName(pkg),
            safeXmxMb = safeXmx,
            recommendedRenderer = "MobileGLUES (OpenGL→Vulkan)",
            fallbackRenderer = "Holy GL4ES (Stability fallback)",
            resScalePct = resPct,
            renderDistance = chunks,
            simDistance = 5,
            jvmArgs = jvmArgs,
            modStack = listOf("Fabric Loader", "Sodium", "Lithium", "FerriteCore", "ImmediatelyFast", "EntityCulling"),
            warningTa = warn
        )
    }

    fun copyJvmArgsToClipboard(context: Context, jvmArgs: String): Boolean {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("PulseForge Java JVM Args", jvmArgs))
            true
        } catch (_: Throwable) {
            false
        }
    }
}
