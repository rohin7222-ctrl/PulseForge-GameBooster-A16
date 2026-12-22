package com.pulseforge.a16.telemetry

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager

data class AdpfSnapshot(
    val headroom: Float,        // 0.0 (cool) -> 1.0 (throttling) -> >1.0 (severe)
    val isEstimated: Boolean,   // true when OEM doesn't expose real forecast headroom
    val minutesToThrottle: Int, // rough forecast until ~1.0
    val networkType: String,    // "Wi-Fi", "5G/Cellular", "Offline"
    val pingRisk: String        // "Low", "Medium", "High"
)

/**
 * Android 17 / One UI 9.0 ADPF Thermal Headroom & Network Quality Monitor.
 * Uses PowerManager.getThermalHeadroom(30) (API 30+) with safe fallback estimator
 * for Samsung devices where OEM thermal forecast returns NaN.
 */
object ThermalHeadroomMonitor {

    fun sample(context: Context, batteryTempC: Float, isCharging: Boolean): AdpfSnapshot {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        var hr = Float.NaN
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            hr = try {
                pm.getThermalHeadroom(30)
            } catch (_: Throwable) {
                Float.NaN
            }
        }
        val estimated = hr.isNaN() || hr < 0f || (batteryTempC < 37.5f && hr >= 0.85f)
        if (estimated) {
            hr = ((batteryTempC - 30.0f) / 13.5f).coerceIn(0f, 1.25f)
            if (isCharging) hr = (hr + 0.09f).coerceAtMost(1.25f)
        }
        val minsLeft = when {
            hr >= 1.0f -> 0
            hr >= 0.90f -> 1
            hr >= 0.80f -> 3
            hr >= 0.65f -> 8
            hr >= 0.45f -> 18
            else -> 30
        }

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val (netType, pingRisk) = when {
            caps == null -> "Offline" to "High"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi" to "Low"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                val weak = caps.linkDownstreamBandwidthKbps in 1..4999
                "Cellular/5G" to if (weak) "High" else "Medium"
            }
            else -> "Other" to "Medium"
        }

        return AdpfSnapshot(
            headroom = (hr * 100).toInt() / 100f,
            isEstimated = estimated,
            minutesToThrottle = minsLeft,
            networkType = netType,
            pingRisk = pingRisk
        )
    }
}
