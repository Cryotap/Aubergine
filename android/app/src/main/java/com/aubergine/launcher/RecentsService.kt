package com.aubergine.launcher

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.net.Uri
import android.widget.Toast
import java.lang.ref.WeakReference
import kotlin.math.max

/** Small hand-offs between the home screen and the services. */
object Pending {
    /** Set when the recents button was caught but no overlay was possible; the home screen then opens the spread. */
    @Volatile var spread = false
    /** The running home screen, so the status bar overlay can open its panel directly. */
    @Volatile var home: WeakReference<ShellView>? = null
}

/**
 * The accessibility service does four things the normal app cannot, and only if you turn it on:
 *  1. Takes over the Recents button: it spots the system recents screen, steps out of it and shows the
 *     Aubergine spread. Because it reacts after the fact the system screen may flash, and it has to
 *     recognise that screen, which differs between phones; "Learn Recents screen" teaches it yours.
 *  2. Draws the Aubergine top bar above the system status bar, so the system one is covered everywhere.
 *  3. Draws the lock screen above the system lock screen.
 *  4. Keeps all of that running without needing a background start, which newer Android blocks.
 * It does not read or store anything on screen.
 */
class RecentsService : AccessibilityService() {
    companion object {
        @Volatile var instance: RecentsService? = null
        @Volatile private var learnUntil = 0L

        /** The next system screen that opens within 20 seconds is remembered as "the Recents screen". */
        fun learn(c: Context) {
            learnUntil = SystemClock.elapsedRealtime() + 20_000L
            Toast.makeText(c, "Now press the Recents button", Toast.LENGTH_LONG).show()
        }

        fun applyPrefs() { instance?.applyPrefs() }
        fun refreshBar() { instance?.let { s -> s.main.post { s.updateBarVisibility() } } }
    }

    val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var last = 0L
    private var bar: IndicatorBar? = null
    private var barStatus: StatusMonitor? = null
    private var lockView: LockView? = null
    /** The last ordinary app seen on screen, so closing it can send the phone Home first. */
    @Volatile var foreground: String = ""

    fun goHome() { performGlobalAction(GLOBAL_ACTION_HOME) }

    // ---------------------------------------------------------------- force stop through Settings
    private val stopQueue = ArrayDeque<String>()
    private var stopTarget: String? = null
    private var stopClicked = false
    private val stopTimeout = Runnable { nextStop() }

    /** Queue an app to be force-stopped: its Settings page opens and "Force stop" and "OK" are tapped. */
    fun forceStop(pkg: String) {
        if (pkg == packageName || pkg in stopQueue || pkg == stopTarget) return
        stopQueue.addLast(pkg)
        if (stopTarget == null) nextStop()
    }

    private fun nextStop() {
        main.removeCallbacks(stopTimeout)
        val pkg = stopQueue.removeFirstOrNull()
        stopTarget = pkg
        stopClicked = false
        if (pkg == null) { performGlobalAction(GLOBAL_ACTION_HOME); return }
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (_: Exception) { nextStop(); return }
        main.postDelayed(stopTimeout, 6000)
    }

    private fun clickUp(n: AccessibilityNodeInfo?): Boolean {
        var x = n
        while (x != null) {
            if (x.isClickable && x.isEnabled) return x.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            x = x.parent
        }
        return false
    }

    /** Runs only while a force stop is in progress, and only looks at the Settings app's own window. */
    private fun driveStop(pkg: String?) {
        if (stopTarget == null || pkg == null || !pkg.contains("settings", true)) return
        val root = rootInActiveWindow ?: return
        // The confirmation dialog first: its positive button has a fixed id on every phone.
        val ok = root.findAccessibilityNodeInfosByViewId("android:id/button1")
        if (stopClicked && ok.isNotEmpty()) {
            ok[0].performAction(AccessibilityNodeInfo.ACTION_CLICK)
            main.postDelayed({ performGlobalAction(GLOBAL_ACTION_BACK); main.postDelayed({ nextStop() }, 350) }, 350)
            stopTarget = "" // ignore further events until the next app starts
            return
        }
        if (stopClicked) return
        for (label in listOf("Force stop", "Force Stop", "FORCE STOP")) {
            val hits = root.findAccessibilityNodeInfosByText(label)
            val btn = hits.firstOrNull { it.isClickable || (it.parent?.isClickable == true) } ?: continue
            if (!btn.isEnabled && btn.parent?.isEnabled != true) {
                // Already stopped.
                performGlobalAction(GLOBAL_ACTION_BACK)
                stopTarget = ""
                main.postDelayed({ nextStop() }, 350)
                return
            }
            if (clickUp(btn)) { stopClicked = true; return }
        }
    }
    private var barParams: WindowManager.LayoutParams? = null

    /** The bar steps aside (invisible, untouchable) in landscape, where it would block games and video. */
    fun updateBarVisibility() {
        val b = bar ?: return
        val p = barParams ?: return
        val land = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val show = !land
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or (if (show) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        val a = if (show) 1f else 0f
        if (p.alpha == a && p.flags == flags) return
        p.alpha = a
        p.flags = flags
        try { wm?.updateViewLayout(b, p) } catch (_: Exception) {}
    }

    override fun onConfigurationChanged(c: android.content.res.Configuration) {
        super.onConfigurationChanged(c)
        main.post { updateBarVisibility() }
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                Intent.ACTION_SCREEN_OFF -> if (Prefs.lock(this@RecentsService)) {
                    // The lock activity can ask Android to dismiss its own lock screen, which goes
                    // straight to the fingerprint or PIN prompt. A plain overlay cannot do that.
                    try {
                        startActivity(Intent(this@RecentsService, LockActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                    } catch (_: Exception) { showLock() }
                }
                Intent.ACTION_USER_PRESENT -> hideLock()
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, f, Context.RECEIVER_EXPORTED)
        else registerReceiver(screen, f)
        applyPrefs()
    }

    override fun onDestroy() {
        hideBar()
        hideLock()
        try { unregisterReceiver(screen) } catch (_: Exception) {}
        instance = null
        super.onDestroy()
    }

    fun applyPrefs() {
        main.post { if (Prefs.cover(this)) showBar() else hideBar() }
    }

    // ---------------------------------------------------------------- recents button

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        if (stopTarget != null) driveStop(e.packageName?.toString())
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        val cls = e.className?.toString() ?: return
        if (pkg == packageName) return
        if (!pkg.contains("systemui", true) && !pkg.contains("launcher", true) && !pkg.contains("inputmethod", true) &&
            !pkg.contains("keyboard", true) && pkg != "android") foreground = pkg
        val sig = "$pkg|$cls"
        if (SystemClock.elapsedRealtime() < learnUntil) {
            learnUntil = 0L
            Prefs.setRecentsSig(this, sig)
            Toast.makeText(this, "Learned: $sig", Toast.LENGTH_LONG).show()
            return
        }
        val learned = Prefs.recentsSig(this)
        val systemish = pkg.contains("systemui", true) || pkg.contains("launcher", true) ||
            pkg.contains("quickstep", true) || pkg.contains("home", true)
        val guess = systemish && (cls.contains("Recents", true) || cls.contains("Overview", true))
        if ((learned.isNotEmpty() && sig == learned) || guess) showOurs()
    }

    private fun showOurs() {
        val now = SystemClock.elapsedRealtime()
        if (now - last < 800) return
        last = now
        if (Apps.isDefaultHome(this)) {
            // Home always dismisses the system recents completely, so nothing of it is left underneath.
            Pending.spread = true
            performGlobalAction(GLOBAL_ACTION_HOME)
            main.postDelayed({
                // Already on our home screen (it will not resume again): open the spread directly.
                val h = Pending.home?.get()
                if (Pending.spread && OverlayService.isHomeVisible() && h != null) { Pending.spread = false; h.openSpread() }
            }, 500)
        } else if (Settings.canDrawOverlays(this)) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            main.postDelayed({ OverlayService.showSpread(this) }, 250)
        } else {
            Pending.spread = true
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    /** Phones with a physical or older-style app-switch key deliver it here. */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_APP_SWITCH) return false
        if (event.action == KeyEvent.ACTION_UP) showOurs()
        return true
    }

    override fun onInterrupt() {}

    // ---------------------------------------------------------------- top bar above the system status bar

    private fun overlayParams(h: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return max(if (id > 0) resources.getDimensionPixelSize(id) else 0, dp(28f))
    }

    /** Tap or pull down on the bar to open the indicator panel, on the home screen or over another app. */
    private fun openPanel() {
        val h = Pending.home?.get()
        if (OverlayService.isHomeVisible() && h != null) h.openPanel()
        else OverlayService.instance?.expand(EdgeKind.TOP)
    }

    private fun showBar() {
        if (bar != null) return
        val w = wm ?: return
        val b = IndicatorBar(this) { openPanel() }
        b.setBackgroundColor(0xFF161616.toInt()) // fully opaque, so the system bar underneath cannot show through
        var stRef: StatusMonitor? = null
        val st = StatusMonitor(this) { stRef?.let { b.update(it) } }
        stRef = st
        var y0 = 0f
        var done = false
        b.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { y0 = e.rawY; done = false }
                MotionEvent.ACTION_MOVE -> if (!done && e.rawY - y0 > dp(10f)) { done = true; openPanel() }
            }
            false // taps still reach the click listener
        }
        val p = overlayParams(statusBarHeight())
        p.gravity = Gravity.TOP
        try { w.addView(b, p) } catch (_: Exception) { return }
        barParams = p
        bar = b
        main.post { updateBarVisibility() }
        barStatus = st
        st.start()
    }

    private fun hideBar() {
        barStatus?.stop()
        barStatus = null
        bar?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        bar = null
        barParams = null
    }

    // ---------------------------------------------------------------- lock screen above the system one

    private fun showLock() {
        if (lockView != null) return
        val w = wm ?: return
        val v = LockView(this) { hideLock() }
        val p = overlayParams(WindowManager.LayoutParams.MATCH_PARENT)
        try { w.addView(v, p) } catch (_: Exception) { return }
        lockView = v
    }

    private fun hideLock() {
        lockView?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        lockView = null
    }
}
