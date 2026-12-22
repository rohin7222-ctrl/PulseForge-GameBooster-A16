package com.pulseforge.a16.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.pulseforge.a16.R
import com.pulseforge.a16.autodetect.AutoPrefs
import com.pulseforge.a16.booster.AutoLagHealer
import com.pulseforge.a16.booster.BoostEngine
import com.pulseforge.a16.booster.JavaEmulatorTurbo
import com.pulseforge.a16.slm.SlmEngine
import com.pulseforge.a16.telemetry.TelemetryCollector
import com.pulseforge.a16.telemetry.ThermalHeadroomMonitor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * PulseForge Clean Minimalist Slide-Bar Overlay (One UI 9.0 + Progressive Disclosure).
 * - Actively runs AutoLagHealer in real time (auto RAM trim, DND, brightness relief, restore).
 * - Primary view shows ONLY 4 clean actions (Auto-Fix, DND, AFK Black, More ▾).
 * - Secondary tools (Crosshair, Perf Z Pill, Timer, Flip Side, JVM Flags) expand cleanly under "More ▾".
 * - Auto-launches via GameAutoDetectService when ANY game / Java emulator opens, auto-hides on exit.
 */
class GameBoosterOverlayService : Service() {

    companion object {
        const val ACTION_SHOW_FOR_GAME = "com.pulseforge.a16.ACTION_SHOW_FOR_GAME"
        const val ACTION_HIDE = "com.pulseforge.a16.ACTION_HIDE"
        const val EXTRA_GAME_PKG = "extra_game_pkg"
    }

    private lateinit var windowManager: WindowManager
    private lateinit var rootParams: WindowManager.LayoutParams
    private lateinit var slm: SlmEngine

    private var rootView: LinearLayout? = null
    private var panelView: LinearLayout? = null
    private var moreSection: LinearLayout? = null
    private var handleView: TextView? = null
    private var headerText: TextView? = null
    private var statsText: TextView? = null
    private var statusText: TextView? = null
    private var panelBg: GradientDrawable? = null
    private var moreBtn: Button? = null
    private var javaFlagsBtn: Button? = null

    private var crosshairView: View? = null
    private var miniPillView: TextView? = null
    private var afkOverlay: FrameLayout? = null
    private var afkClockView: TextView? = null

    private val handler = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private var expanded = false
    private var showMore = false
    private var onRightEdge = true
    private var crosshairMode = 0
    private var miniPillOn = false
    private var afkOn = false
    private var dndOn = false
    private var timerRunning = false
    private var timerSec = 0
    private var orbitStep = 0
    private var currentPkg = ""
    private var isJavaMode = false

    private val updater = object : Runnable {
        override fun run() {
            val m = TelemetryCollector.read(this@GameBoosterOverlayService)
            val adpf = ThermalHeadroomMonitor.sample(this@GameBoosterOverlayService, m.batteryTempC, m.isCharging)

            // REAL-TIME AUTOMATIC LAG & FREEZE HEALING!
            if (rootView?.visibility == View.VISIBLE) {
                val heal = AutoLagHealer.evaluateAndHeal(this@GameBoosterOverlayService, force = false, excludePkg = currentPkg)
                if (heal.triggered) statusText?.text = heal.summaryTa
                val borderCol = when (heal.severity) {
                    "CRITICAL" -> Color.rgb(244, 63, 94)
                    "SOFT" -> Color.rgb(245, 158, 11)
                    else -> if (isJavaMode) Color.rgb(167, 139, 250) else Color.rgb(56, 189, 248)
                }
                panelBg?.setStroke(2, borderCol)
            }

            statsText?.text = "${m.ramFreeMb} MB free  ·  ${m.batteryTempC}°C  ·  ADPF ${adpf.headroom}"
            miniPillView?.text = "${m.batteryTempC}°C · ${m.ramFreeMb}M"
            if (timerRunning) {
                timerSec += 1
                statusText?.text = String.format(Locale.US, "Match Timer  %02d:%02d", timerSec / 60, timerSec % 60)
            }
            if (afkOn && afkClockView != null) {
                orbitStep = (orbitStep + 1) % 24
                afkClockView?.translationX = ((orbitStep % 6) - 2.5f) * 28f
                afkClockView?.translationY = (((orbitStep / 6) % 4) - 1.5f) * 38f
                afkClockView?.text = "${timeFmt.format(Date())}\n${m.batteryTempC}°C · Double-tap to wake"
            }
            handler.postDelayed(this, 1500L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        slm = SlmEngine(this)
        onRightEdge = AutoPrefs.isRightEdge(this)
        startForeground(101, buildNotification("Ready · Auto-Heal active"))
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        buildOverlay()
        handler.post(updater)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshOverlayBounds()
    }

    private fun refreshOverlayBounds() {
        val dm = resources.displayMetrics
        val minY = (dm.heightPixels * 0.12f).toInt().coerceAtLeast(dp(24))
        val maxY = (dm.heightPixels * 0.72f).toInt().coerceAtLeast(minY + 10)
        rootParams.y = (dm.heightPixels * AutoPrefs.getEdgeYFrac(this)).toInt().coerceIn(minY, maxY)
        rootParams.x = dp(4)
        panelView?.layoutParams = (panelView?.layoutParams as? LinearLayout.LayoutParams)?.apply {
            width = dp(268).coerceAtMost((dm.widthPixels * 0.68f).toInt())
        }
        try {
            rootView?.let { windowManager.updateViewLayout(it, rootParams) }
        } catch (_: Throwable) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HIDE -> {
                expanded = false
                panelView?.visibility = View.GONE
                rootView?.visibility = View.GONE
                clearCrosshair()
                removeMiniPill()
                removeAfkOverlay()
                AutoLagHealer.restoreBrightnessIfSaved(this)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SHOW_FOR_GAME -> {
                val pkg = intent.getStringExtra(EXTRA_GAME_PKG) ?: ""
                currentPkg = pkg
                val boost = BoostEngine.runPreGameBoost(this, pkg)
                isJavaMode = boost.isJavaEmulator
                val title = if (isJavaMode) JavaEmulatorTurbo.getLauncherName(pkg) else slm.matchGame(pkg).name
                headerText?.text = title
                javaFlagsBtn?.visibility = if (isJavaMode) View.VISIBLE else View.GONE
                statusText?.text = boost.summaryTa
                rootView?.visibility = View.VISIBLE
                refreshOverlayBounds()
                getSystemService(NotificationManager::class.java)
                    .notify(101, buildNotification("$title · Auto-Boosted"))
            }
            else -> rootView?.visibility = View.VISIBLE
        }
        return START_STICKY
    }

    private fun buildNotification(sub: String): Notification {
        val chId = "pulseforge_overlay_clean"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(chId, getString(R.string.overlay_channel_name), NotificationManager.IMPORTANCE_LOW))
        }
        return NotificationCompat.Builder(this, chId)
            .setContentTitle("PulseForge")
            .setContentText(sub)
            .setSmallIcon(R.drawable.pulseforge_logo)
            .setOngoing(true)
            .build()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun pillBtn(label: String, primary: Boolean = false, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            setTextColor(if (primary) Color.rgb(6, 16, 26) else Color.rgb(230, 238, 248))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(if (primary) Color.rgb(56, 189, 248) else Color.rgb(23, 33, 49))
                cornerRadius = dp(14).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun buildOverlay() {
        val dm = resources.displayMetrics
        rootParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = (if (onRightEdge) Gravity.END else Gravity.START) or Gravity.TOP
            x = dp(4)
            y = (dm.heightPixels * AutoPrefs.getEdgeYFrac(this@GameBoosterOverlayService)).toInt()
                .coerceIn((dm.heightPixels * 0.12f).toInt(), (dm.heightPixels * 0.72f).toInt().coerceAtLeast(80))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val container = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val panelWidth = dp(268).coerceAtMost((dm.widthPixels * 0.68f).toInt())
        val bg = GradientDrawable().apply {
            setColor(Color.argb(242, 12, 18, 29)); cornerRadius = dp(22).toFloat(); setStroke(2, Color.rgb(56, 189, 248))
        }
        panelBg = bg

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE; background = bg
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(panelWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        // Top clean header row
        val headRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val header = TextView(this).apply {
            text = "PulseForge"; setTextColor(Color.WHITE); textSize = 13.5f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerText = header
        val closeX = TextView(this).apply {
            text = "✕"; setTextColor(Color.rgb(148, 163, 184)); textSize = 14f; setPadding(dp(8), dp(2), dp(4), dp(2))
            setOnClickListener { expanded = false; panelView?.visibility = View.GONE }
        }
        headRow.addView(header); headRow.addView(closeX)

        val stats = TextView(this).apply {
            text = "Checking…"; setTextColor(Color.rgb(148, 163, 184)); textSize = 10.5f; setPadding(0, dp(2), 0, dp(8))
        }
        statsText = stats

        // PRIMARY 2x2 CLEAN GRID (No clutter!)
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(pillBtn("Auto-Fix", primary = true) {
            val res = AutoLagHealer.evaluateAndHeal(this, force = true, excludePkg = currentPkg)
            statusText?.text = res.summaryTa
        })
        row1.addView(pillBtn("DND") {
            dndOn = !dndOn
            val ok = TelemetryCollector.setDndEnabled(this, dndOn)
            statusText?.text = if (ok) (if (dndOn) "DND ON" else "DND OFF") else "DND அனுமதி தேவை"
        })

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(pillBtn("AFK Black") {
            expanded = false; panelView?.visibility = View.GONE; showAfkOverlay()
        })
        val mBtn = pillBtn("More ▾") {
            showMore = !showMore
            moreSection?.visibility = if (showMore) View.VISIBLE else View.GONE
            moreBtn?.text = if (showMore) "Less ▴" else "More ▾"
        }
        moreBtn = mBtn
        row2.addView(mBtn)

        // PROGRESSIVE DISCLOSURE: Extra tools hidden cleanly until user taps "More ▾"
        val more = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(0, dp(4), 0, 0) }
        val mRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        mRow1.addView(pillBtn("Crosshair") {
            cycleCrosshair()
            statusText?.text = "Crosshair: ${arrayOf("OFF", "Cross", "Dot", "Ring")[crosshairMode]}"
        })
        mRow1.addView(pillBtn("Mini Pill") {
            toggleMiniPill()
            statusText?.text = if (miniPillOn) "Mini Pill ON" else "Mini Pill OFF"
        })
        val mRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        mRow2.addView(pillBtn("Timer") {
            timerRunning = !timerRunning
            statusText?.text = if (timerRunning) "Timer running" else "Timer paused"
        })
        mRow2.addView(pillBtn("Flip ⇄") { flipEdge() })

        val jBtn = pillBtn("Copy JVM Flags") {
            val m = TelemetryCollector.read(this)
            val plan = JavaEmulatorTurbo.buildPlan(currentPkg, m.ramFreeMb, m.batteryTempC)
            val ok = JavaEmulatorTurbo.copyJvmArgsToClipboard(this, plan.jvmArgs)
            statusText?.text = if (ok) "JVM Flags copied (-Xmx${plan.safeXmxMb}M)" else "Copy failed"
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(3), dp(4), dp(3), dp(2))
            }
        }
        javaFlagsBtn = jBtn

        more.addView(mRow1); more.addView(mRow2); more.addView(jBtn)
        moreSection = more

        val status = TextView(this).apply {
            text = "Auto-Heal watching…"; setTextColor(Color.rgb(52, 211, 153)); textSize = 10f; setPadding(dp(4), dp(8), dp(4), 0)
        }
        statusText = status

        panel.addView(headRow); panel.addView(stats); panel.addView(row1); panel.addView(row2); panel.addView(more); panel.addView(status)
        panelView = panel

        // Crisp, high-contrast vertical pull-tab handle (visible on dark loading screens too)
        val handle = TextView(this).apply {
            text = "PF"; setTextColor(Color.WHITE); textSize = 10.5f
            setPadding(dp(10), dp(22), dp(9), dp(22))
            background = GradientDrawable().apply {
                setColor(Color.argb(235, 14, 165, 233))
                setStroke(dp(1), Color.argb(220, 224, 242, 254))
                cornerRadii = if (onRightEdge) floatArrayOf(24f, 24f, 0f, 0f, 0f, 0f, 24f, 24f)
                else floatArrayOf(0f, 0f, 24f, 24f, 24f, 24f, 0f, 0f)
            }
            var startY = 0; var touchY = 0f; var moved = false
            setOnTouchListener { _, ev ->
                val curDm = resources.displayMetrics
                val minY = (curDm.heightPixels * 0.12f).toInt().coerceAtLeast(dp(24))
                val maxY = (curDm.heightPixels * 0.72f).toInt().coerceAtLeast(minY + 10)
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> { startY = rootParams.y; touchY = ev.rawY; moved = false; true }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = (ev.rawY - touchY).toInt()
                        if (abs(dy) > 10) {
                            moved = true; rootParams.y = (startY + dy).coerceIn(minY, maxY)
                            rootView?.let { windowManager.updateViewLayout(it, rootParams) }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (moved) {
                            AutoPrefs.setEdgeYFrac(this@GameBoosterOverlayService, rootParams.y.toFloat() / curDm.heightPixels)
                        } else {
                            performClick()
                            expanded = !expanded
                            panelView?.visibility = if (expanded) View.VISIBLE else View.GONE
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        handleView = handle

        if (onRightEdge) { container.addView(panel); container.addView(handle) }
        else { container.addView(handle); container.addView(panel) }
        rootView = container
        windowManager.addView(container, rootParams)
    }

    private fun safeRemove(v: View?) {
        if (v == null) return
        try { windowManager.removeView(v) } catch (_: Throwable) {}
    }

    private fun toggleMiniPill() {
        if (miniPillOn) { removeMiniPill(); return }
        val pill = TextView(this).apply {
            text = "…"; setTextColor(Color.rgb(226, 232, 240)); textSize = 10f
            setPadding(dp(12), dp(4), dp(12), dp(4))
            background = GradientDrawable().apply { setColor(Color.argb(180, 12, 18, 29)); cornerRadius = 999f }
        }
        windowManager.addView(pill, WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(10) })
        miniPillView = pill; miniPillOn = true
    }
    private fun removeMiniPill() { safeRemove(miniPillView); miniPillView = null; miniPillOn = false }

    private fun showAfkOverlay() {
        if (afkOn) return
        val frame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val clock = TextView(this).apply {
            text = "${timeFmt.format(Date())}\nDouble-tap to wake"
            setTextColor(Color.argb(165, 148, 163, 184)); textSize = 19f; gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        var lastTap = 0L
        frame.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - lastTap < 360L) removeAfkOverlay()
            lastTap = now
        }
        frame.addView(clock)
        windowManager.addView(frame, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE
        ))
        afkOverlay = frame; afkClockView = clock; afkOn = true
    }
    private fun removeAfkOverlay() { safeRemove(afkOverlay); afkOverlay = null; afkClockView = null; afkOn = false }

    private fun flipEdge() {
        onRightEdge = !onRightEdge
        AutoPrefs.setRightEdge(this, onRightEdge)
        rootParams.gravity = (if (onRightEdge) Gravity.END else Gravity.START) or Gravity.TOP
        rootView?.let { c ->
            c.removeAllViews()
            if (onRightEdge) { panelView?.let { c.addView(it) }; handleView?.let { c.addView(it) } }
            else { handleView?.let { c.addView(it) }; panelView?.let { c.addView(it) } }
            handleView?.background = GradientDrawable().apply {
                setColor(Color.argb(200, 56, 189, 248))
                cornerRadii = if (onRightEdge) floatArrayOf(22f, 22f, 0f, 0f, 0f, 0f, 22f, 22f)
                else floatArrayOf(0f, 0f, 22f, 22f, 22f, 22f, 0f, 0f)
            }
            windowManager.updateViewLayout(c, rootParams)
        }
        statusText?.text = if (onRightEdge) "Right edge" else "Left edge"
    }

    private fun clearCrosshair() { safeRemove(crosshairView); crosshairView = null; crosshairMode = 0 }
    private fun cycleCrosshair() {
        crosshairMode = (crosshairMode + 1) % 4
        safeRemove(crosshairView); crosshairView = null
        if (crosshairMode == 0) return
        val sz = dp(34)
        val xh = object : View(this) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(56, 189, 248); strokeWidth = 4f; style = Paint.Style.STROKE }
            override fun onDraw(canvas: Canvas) {
                val cx = width / 2f; val cy = height / 2f
                when (crosshairMode) {
                    1 -> { canvas.drawLine(cx - 20f, cy, cx + 20f, cy, p); canvas.drawLine(cx, cy - 20f, cx, cy + 20f, p) }
                    2 -> { p.style = Paint.Style.FILL; canvas.drawCircle(cx, cy, 7f, p) }
                    3 -> { canvas.drawCircle(cx, cy, 20f, p); p.style = Paint.Style.FILL; canvas.drawCircle(cx, cy, 4f, p) }
                }
            }
        }
        windowManager.addView(xh, WindowManager.LayoutParams(
            sz, sz, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.CENTER })
        crosshairView = xh
    }

    override fun onDestroy() {
        handler.removeCallbacks(updater)
        clearCrosshair(); removeMiniPill(); removeAfkOverlay()
        AutoLagHealer.restoreBrightnessIfSaved(this)
        safeRemove(rootView); rootView = null
        super.onDestroy()
    }
}
