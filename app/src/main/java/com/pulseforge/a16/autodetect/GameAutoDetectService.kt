package com.pulseforge.a16.autodetect

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.pulseforge.a16.booster.JavaEmulatorTurbo
import com.pulseforge.a16.overlay.GameBoosterOverlayService
import com.pulseforge.a16.slm.SlmEngine
import com.pulseforge.a16.telemetry.TelemetryCollector

/**
 * Zero-Touch Foreground Game Auto-Detector (One UI 9.0 / Android 17).
 * - Uses TYPE_WINDOW_STATE_CHANGED only (near-zero battery).
 * - Ignores SystemUI, Play Services (GPGS), Play Store, Gaming Hub, keyboards,
 *   and transient Dialog/PopupWindow events so the slide-bar NEVER vanishes after 0.5s.
 * - Uses a 1200ms debounced hide when exiting to Home/non-game apps, and cleanly
 *   stops the overlay service so its notification disappears immediately on exit.
 */
class GameAutoDetectService : AccessibilityService() {

    private var knownGamePackages: Set<String> = emptySet()
    private var activeGamePkg: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private var pendingHide: Runnable? = null

    private val transientSystemPkgs = setOf(
        "com.android.systemui",
        "android",
        "com.google.android.permissioncontroller",
        "com.samsung.android.permissioncontroller",
        "com.samsung.android.honeyboard",
        "com.google.android.inputmethod.latin",
        "com.samsung.android.game.gametools",
        "com.samsung.android.game.gamehome",
        "com.google.android.play.games",
        "com.google.android.gms",
        "com.android.vending",
        "com.samsung.android.app.aodservice"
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
        val cls = event.className?.toString() ?: ""

        // Ignore transient system/overlay/dialog windows that fire 0.5s after game launch
        if (pkg in transientSystemPkgs || pkg.contains("inputmethod")) return
        if (cls.contains("PopupWindow") || cls.contains("Toast")) return

        if (pkg == packageName) {
            scheduleHide()
            return
        }

        if (isGamePackage(pkg)) {
            // Cancel any pending hide if game window re-asserts focus
            pendingHide?.let { handler.removeCallbacks(it) }
            pendingHide = null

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
        } else if (activeGamePkg != null && AutoPrefs.isAutoHide(this)) {
            // Debounce hide by 1200ms so brief splash/transition windows don't kill the bar
            scheduleHide()
        }
    }

    private fun scheduleHide() {
        if (activeGamePkg == null) return
        pendingHide?.let { handler.removeCallbacks(it) }
        val r = Runnable {
            val prev = activeGamePkg
            if (prev != null) {
                activeGamePkg = null
                startService(Intent(this, GameBoosterOverlayService::class.java).apply {
                    action = GameBoosterOverlayService.ACTION_HIDE
                })
                if (AutoPrefs.isAutoDnd(this)) {
                    TelemetryCollector.setDndEnabled(this, false)
                }
            }
        }
        pendingHide = r
        handler.postDelayed(r, 1200L)
    }

    private val knownGameKeywords = listOf(
        "payback", "pubg", "bgmi", "freefire", "dts.freefire", "codm", "activision.callofduty",
        "roblox", "minecraft", "pojav", "mojo", "zalith", "genshin", "honkai", "wuthering",
        "asphalt", "efootball", "fifa", "brawlstars", "clashroyale", "clashofclans", "stumble"
    )

    private fun isGamePackage(pkg: String): Boolean {
        if (pkg in AutoPrefs.getIgnoredGames(this)) return false
        if (pkg in AutoPrefs.getCustomGames(this)) return true
        if (JavaEmulatorTurbo.isJavaEmulator(pkg)) return true
        if (pkg in knownGamePackages) return true

        val lowPkg = pkg.lowercase()
        if (knownGameKeywords.any { lowPkg.contains(it) }) return true

        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(pkg, 0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && info.category == ApplicationInfo.CATEGORY_GAME) {
                true
            } else if (@Suppress("DEPRECATION") (info.flags and ApplicationInfo.FLAG_IS_GAME) != 0) {
                true
            } else {
                val label = packageManager.getApplicationLabel(info).toString().lowercase()
                knownGameKeywords.any { label.contains(it) }
            }
        } catch (_: Throwable) {
            false
        }
    }

    override fun onInterrupt() {
        pendingHide?.let { handler.removeCallbacks(it) }
    }
}
