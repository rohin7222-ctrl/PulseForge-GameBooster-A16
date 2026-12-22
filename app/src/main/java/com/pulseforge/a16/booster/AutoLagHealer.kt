package com.pulseforge.a16.booster

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.pulseforge.a16.telemetry.TelemetryCollector
import com.pulseforge.a16.telemetry.ThermalHeadroomMonitor

data class HealEvent(
    val triggered: Boolean,
    val severity: String, // "NONE", "RECOVERED", "SOFT", "CRITICAL"
    val actionsTaken: List<String>,
    val ramFreedMb: Int,
    val summaryTa: String
)

/**
 * Real-Time Automatic Lag, Freeze & Thermal Recovery Engine (Zero-Root Safe).
 * Does NOT just show advice — actively executes safe Android mitigations
 * the moment RAM drops low or thermal status rises, and restores brightness
 * automatically once the device cools back to THERMAL_STATUS_NONE.
 */
object AutoLagHealer {

    private const val COOLDOWN_MS = 25_000L
    private var lastHealAtMs = 0L
    private var savedBrightness: Int? = null
    private var brightnessLowered = false

    @Volatile
    var enabled: Boolean = true

    fun evaluateAndHeal(context: Context, force: Boolean = false, excludePkg: String? = null): HealEvent {
        val m = TelemetryCollector.read(context)
        val adpf = ThermalHeadroomMonitor.sample(context, m.batteryTempC, m.isCharging)
        val thermalStatus = readThermalStatus(context)

        val lowRam = m.ramFreeMb < 750
        val criticalRam = m.ramFreeMb < 520
        val warm = thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE || adpf.headroom >= 0.80f || m.batteryTempC >= 40.5f
        val hot = thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE || adpf.headroom >= 0.92f || m.batteryTempC >= 42.5f

        // Auto-recovery: restore user's original brightness once phone cools down!
        if (!warm && !lowRam && brightnessLowered) {
            restoreBrightnessIfSaved(context)
            return HealEvent(
                triggered = true,
                severity = "RECOVERED",
                actionsTaken = listOf("RESTORE_BRIGHTNESS"),
                ramFreedMb = 0,
                summaryTa = "குளிர்ந்தது ✓ பழைய திரைப் பிரகாசம் மீட்டெடுக்கப்பட்டது"
            )
        }

        if (!enabled && !force) {
            return HealEvent(false, "NONE", emptyList(), 0, "Auto-Heal நிறுத்தப்பட்டுள்ளது")
        }
        if (!lowRam && !warm && !force) {
            return HealEvent(false, "NONE", emptyList(), 0, "எல்லாம் சீராக இயங்குகிறது")
        }

        val now = System.currentTimeMillis()
        if (!force && (now - lastHealAtMs) < COOLDOWN_MS) {
            return HealEvent(false, if (hot || criticalRam) "CRITICAL" else "SOFT", emptyList(), 0, "Auto-Heal கண்காணிக்கிறது…")
        }
        lastHealAtMs = now

        val taken = mutableListOf<String>()
        var freedMb = 0

        // 1. Automatic safe RAM trim (zero root)
        if (lowRam || force) {
            freedMb = TelemetryCollector.trimBackgroundApps(context, excludePkg)
            taken.add("RAM +${freedMb}MB")
        }

        // 2. Automatic DND Focus (stops pop-up notification banners freezing SystemUI!)
        if ((criticalRam || hot || force) && TelemetryCollector.setDndEnabled(context, true)) {
            taken.add("DND ON")
        }

        // 3. Automatic screen brightness relief (-20% when warm/hot, only if WRITE_SETTINGS granted)
        if ((warm || force) && !brightnessLowered && lowerBrightnessSafely(context, 0.80f)) {
            taken.add("பிரகாசம் -20%")
        }

        val sev = if (criticalRam || hot) "CRITICAL" else "SOFT"
        val summary = if (taken.isEmpty()) {
            "கண்காணிப்பு: பிரகாசத்தைக் குறைத்து 5 நிமிடம் ஓய்வு கொடுக்கவும்"
        } else {
            "தானாகச் சரிசெய்தது: ${taken.joinToString(" · ")}"
        }
        return HealEvent(true, sev, taken, freedMb, summary)
    }

    private fun readThermalStatus(context: Context): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
            } catch (_: Throwable) {
                PowerManager.THERMAL_STATUS_NONE
            }
        } else {
            PowerManager.THERMAL_STATUS_NONE
        }
    }

    private fun lowerBrightnessSafely(context: Context, factor: Float): Boolean {
        if (!Settings.System.canWrite(context)) return false
        return try {
            val cur = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 160)
            if (savedBrightness == null) savedBrightness = cur
            val target = (cur * factor).toInt().coerceAtLeast(45)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, target)
            brightnessLowered = true
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun restoreBrightnessIfSaved(context: Context) {
        val old = savedBrightness ?: return
        if (!Settings.System.canWrite(context)) return
        try {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, old)
        } catch (_: Throwable) {
            // Ignore safely
        } finally {
            savedBrightness = null
            brightnessLowered = false
        }
    }

    /** Optional Shizuku/ADB one-time command to cut SystemUI blur & animation jank. */
    fun buildAntiBlurCommands(): String =
        "settings put global window_animation_scale 0.5\n" +
            "settings put global transition_animation_scale 0.5\n" +
            "settings put global animator_duration_scale 0.5\n" +
            "settings put global window_manager_blur_enabled 0"
}
