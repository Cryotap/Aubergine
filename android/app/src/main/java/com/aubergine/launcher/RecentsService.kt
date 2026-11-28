package com.aubergine.launcher

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/** Set when the recents button was caught but no overlay was possible; the home screen then opens the spread. */
object Pending {
    @Volatile var spread = false
}

/**
 * Takes over the Recents button. Android gives a third-party launcher no direct hook for it, so this
 * accessibility service watches for the system's recents screen appearing, steps back out of it, and
 * shows the Aubergine spread instead. It works by reacting after the fact, so the system recents
 * may flash for a moment, and the detection depends on how the phone's maker names that screen.
 */
class RecentsService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var last = 0L

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null || e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        val cls = e.className?.toString() ?: return
        if (pkg == packageName) return
        val systemish = pkg.contains("systemui", true) || pkg.contains("launcher", true) ||
            pkg.contains("quickstep", true) || pkg.contains("home", true)
        if (systemish && cls.contains("Recents", true)) showOurs()
    }

    private fun showOurs() {
        val now = SystemClock.elapsedRealtime()
        if (now - last < 800) return
        last = now
        if (Settings.canDrawOverlays(this)) {
            // Close the system recents, then draw ours over the app underneath.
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
}
