package com.pulseforge.a16.booster

import android.content.Context
import com.pulseforge.a16.autodetect.AutoPrefs
import com.pulseforge.a16.telemetry.TelemetryCollector
import com.pulseforge.a16.telemetry.ThermalHeadroomMonitor

data class BoostResult(
    val modeName: String,
    val isJavaEmulator: Boolean,
    val ramFreedMb: Int,
    val freeRamAfterMb: Int,
    val tempC: Float,
    val headroom: Float,
    val alertLevel: String, // "OK", "WARN", "CRITICAL"
    val summaryTa: String
)

/**
 * Core Game Booster Pre-Launch Optimization Pipeline & Live Watchdog.
 * Runs automatically when GameAutoDetectService launches a game or Java emulator,
 * and on-demand from the Slide-Bar HUD.
 */
object BoostEngine {

    fun runPreGameBoost(context: Context, pkg: String): BoostResult {
        val isJava = JavaEmulatorTurbo.isJavaEmulator(pkg)
        val freedMb = TelemetryCollector.trimBackgroundApps(context, pkg)
        val m = TelemetryCollector.read(context)
        val adpf = ThermalHeadroomMonitor.sample(context, m.batteryTempC, m.isCharging)

        if (AutoPrefs.isAutoDnd(context)) {
            TelemetryCollector.setDndEnabled(context, true)
        }

        val (mode, alert) = when {
            m.ramFreeMb < 520 || adpf.headroom >= 0.95f -> "ANTI_FREEZE" to "CRITICAL"
            isJava -> "JAVA_TURBO" to if (m.ramFreeMb < 1400 || adpf.headroom >= 0.80f) "WARN" else "OK"
            adpf.headroom >= 0.80f -> "ECO_COOL" to "WARN"
            else -> "PRO_MAX" to "OK"
        }

        val msg = when {
            isJava -> "Java Turbo: +$freedMb MB காலி · Heap ${JavaEmulatorTurbo.buildPlan(pkg, m.ramFreeMb, m.batteryTempC).safeXmxMb}M பரிந்துரை"
            alert == "CRITICAL" -> "Anti-Freeze: +$freedMb MB காலி · உடனே பிரகாசம் குறைக்கவும்!"
            alert == "WARN" -> "Eco Guard: +$freedMb MB காலி · வெப்பம் ${m.batteryTempC}°C (ADPF ${adpf.headroom})"
            else -> "Pro Boost: +$freedMb MB காலி · ${m.ramFreeMb} MB கிடைக்கும்"
        }

        return BoostResult(
            modeName = mode,
            isJavaEmulator = isJava,
            ramFreedMb = freedMb,
            freeRamAfterMb = m.ramFreeMb,
            tempC = m.batteryTempC,
            headroom = adpf.headroom,
            alertLevel = alert,
            summaryTa = msg
        )
    }

    /** Returns true when live gameplay needs an emergency anti-freeze/cooling banner. */
    fun shouldTriggerWatchdog(freeRamMb: Int, headroom: Float): Boolean {
        return freeRamMb < 520 || headroom >= 0.90f
    }
}
