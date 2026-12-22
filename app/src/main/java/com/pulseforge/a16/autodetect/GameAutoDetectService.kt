package com.pulseforge.a16.autodetect

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.pulseforge.a16.booster.JavaEmulatorTurbo
import com.pulseforge.a16.overlay.GameBoosterOverlayService
import com.pulseforge.a16.slm.SlmEngine
import com.pulseforge.a16.telemetry.TelemetryCollector

/**
 * Zero-Touch Foreground Game Auto-Detector (One UI 9.0 / Android 17).
 * - Grant Accessibility + Overlay ONCE, close PulseForge completely.
 * - Uses TYPE_WINDOW_STATE_CHANGED only (canRetrieveWindowContent=false -> near-zero battery!).
 * - Ignores SystemUI (notification shade), keyboards, volume dialogs, and PulseForge itself
 *   so the slide-bar NEVER flickers during gameplay.
 * - Automatically shows GameBoosterOverlayService when ANY game opens (CATEGORY_GAME,
 *   32 profiled game packages, or user-added custom apps), and auto-hides on exit!
 */
class GameAutoDetectService : AccessibilityService() {

    private var knownGamePackages: Set<String> = emptySet()
    private var activeGamePkg: String? = null
    private var lastNonTransientPkg: String? = null

    private val transientSystemPkgs = setOf(
        "com.android.systemui",
        "android",
        "com.google.android.permissioncontroller",
        "com.samsung.android.honeyboard",
        "com.google.android.inputmethod.latin",
        "com.samsung.android.game.gametools",
        "com.google.android.play.games"
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        knownGamePackages = try {
            SlmEngine(this).listGameProfiles().map { it.pkg }.filter { it != "*" }.toSet()
        } catch (_: Throwable) {
            emptySet()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (!AutoPrefs.isAutoEnabled(this)) return
        if (!Settings.canDrawOverlays(this)) return

        val pkg = event.packageName?.toString() ?: return
        if (pkg in transientSystemPkgs || pkg.contains("inputmethod")) return
        if (pkg == packageName) {
            if (activeGamePkg != null && AutoPrefs.isAutoHide(this)) {
                activeGamePkg = null
                startService(Intent(this, GameBoosterOverlayService::class.java).apply { action = GameBoosterOverlayService.ACTION_HIDE })
            }
            return
        }
        if (pkg == lastNonTransientPkg) return
        lastNonTransientPkg = pkg

        val isGame = isGamePackage(pkg)
        if (isGame) {
            if (activeGamePkg != pkg) {
                activeGamePkg = pkg
                AutoPrefs.setLastGame(this, pkg)
                val showIntent = Intent(this, GameBoosterOverlayService::class.java).apply {
                    action = GameBoosterOverlayService.ACTION_SHOW_FOR_GAME
                    putExtra(GameBoosterOverlayService.EXTRA_GAME_PKG, pkg)
                }
                startForegroundService(showIntent)
                if (AutoPrefs.isAutoDnd(this)) {
                    TelemetryCollector.setDndEnabled(this, true)
                }
            }
        } else {
            // User exited game to Home / WhatsApp / Settings -> cleanly auto-hide!
            if (activeGamePkg != null && AutoPrefs.isAutoHide(this)) {
                val prev = activeGamePkg
                activeGamePkg = null
                val hideIntent = Intent(this, GameBoosterOverlayService::class.java).apply {
                    action = GameBoosterOverlayService.ACTION_HIDE
                }
                startService(hideIntent)
                if (prev != null && AutoPrefs.isAutoDnd(this)) {
                    TelemetryCollector.setDndEnabled(this, false)
                }
            }
        }
    }

    private fun isGamePackage(pkg: String): Boolean {
        if (pkg in AutoPrefs.getIgnoredGames(this)) return false
        if (pkg in AutoPrefs.getCustomGames(this)) return true
        if (JavaEmulatorTurbo.isJavaEmulator(pkg)) return true
        if (pkg in knownGamePackages) return true

        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(pkg, 0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && info.category == ApplicationInfo.CATEGORY_GAME) {
                true
            } else {
                @Suppress("DEPRECATION")
                (info.flags and ApplicationInfo.FLAG_IS_GAME) != 0
            }
        } catch (_: Throwable) {
            false
        }
    }

    override fun onInterrupt() {
        // No-op: Android manages lifecycle cleanly.
    }
}
