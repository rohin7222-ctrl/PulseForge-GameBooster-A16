package com.pulseforge.a16.telemetry

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

data class LiveMetrics(
    val ramTotalMb: Int,
    val ramUsedMb: Int,
    val ramFreeMb: Int,
    val batteryPct: Int,
    val batteryTempC: Float,
    val isCharging: Boolean
)

/**
 * Level-1 No-Root Telemetry & Safe Optimization Controller for One UI 9.0 / Android 17.
 * Level-2 Shizuku commands (cmd game / dumpsys gfxinfo) are provided as optional helpers.
 */
object TelemetryCollector {

    fun read(context: Context): LiveMetrics {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)

        val totalMb = (mi.totalMem / (1024L * 1024L)).toInt()
        val availMb = (mi.availMem / (1024L * 1024L)).toInt()
        val usedMb = (totalMb - availMb).coerceAtLeast(0)

        val battIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
        val tempTenths = battIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 350) ?: 350
        val status = battIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        return LiveMetrics(
            ramTotalMb = totalMb,
            ramUsedMb = usedMb,
            ramFreeMb = availMb,
            batteryPct = pct,
            batteryTempC = tempTenths / 10f,
            isCharging = charging
        )
    }

    /**
     * Safe Level-1 RAM trim without root.
     * Note: On Android 14–17, runningAppProcesses only returns our own process!
     * Instead, we iterate non-system installed user apps (allowed via QUERY_ALL_PACKAGES),
     * skip our own app, the active game, Shizuku, launchers, and keyboards, and request
     * ActivityManager to reclaim their cached background memory.
     */
    fun trimBackgroundApps(context: Context, excludePkg: String? = null): Int {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val before = read(context).ramFreeMb
        val keepPkgs = setOf(
            context.packageName,
            "moe.shizuku.privileged.api",
            "com.sec.android.app.launcher",
            "com.samsung.android.honeyboard",
            "com.google.android.inputmethod.latin",
            "com.samsung.android.game.gamehome",
            "com.samsung.android.game.gametools"
        )
        try {
            val pm = context.packageManager
            val apps = pm.getInstalledApplications(0)
            for (app in apps) {
                val p = app.packageName
                val isSystem = (app.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (app.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                if (!isSystem && p != excludePkg && p !in keepPkgs) {
                    try {
                        am.killBackgroundProcesses(p)
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (_: Throwable) {
        }
        val after = read(context).ramFreeMb
        return (after - before).coerceAtLeast(0)
    }

    /** Toggle Do Not Disturb focus mode if policy permission is granted. */
    fun setDndEnabled(context: Context, enabled: Boolean): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) return false
        nm.setInterruptionFilter(
            if (enabled) NotificationManager.INTERRUPTION_FILTER_PRIORITY
            else NotificationManager.INTERRUPTION_FILTER_ALL
        )
        return true
    }

    /** Returns the optional Shizuku / ADB Level-2 command for Android 17 Game Mode API. */
    fun buildShizukuCommand(packageName: String, mode: String, downscale: Double): String {
        return "cmd game mode ${mode.lowercase()} $packageName\n# Optional (build-dependent):\n# cmd game set --downscale $downscale $packageName"
    }
}
