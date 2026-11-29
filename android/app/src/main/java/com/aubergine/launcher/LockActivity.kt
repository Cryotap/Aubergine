package com.aubergine.launcher

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.window.OnBackInvokedDispatcher

/**
 * Fallback lock screen, used only when the Aubergine accessibility service is off. It is drawn over the
 * system lock screen when the screen wakes. Newer Android versions often refuse to start it from the
 * background, which is why the accessibility overlay is the main way. It does not replace the system
 * lock: if you use a PIN, pattern or fingerprint, Android still asks after you swipe up.
 */
class LockActivity : Activity() {
    private lateinit var lock: LockView

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.statusBarColor = 0
        window.navigationBarColor = 0
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        lock = LockView(this) { unlock() }
        setContentView(lock)
        window.goImmersive()
        // A lock screen has nowhere to go back to.
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {}
        }
    }

    /** Asks Android to dismiss its own lock screen. If it is secure, the PIN or fingerprint prompt appears now. */
    private fun unlock() {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { finish() }
            override fun onDismissError() { finish() }
            override fun onDismissCancelled() { lock.reset() }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        lock.reset()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.goImmersive()
    }

    @Deprecated("Below Android 13 only; newer versions use the back dispatcher.")
    override fun onBackPressed() {}
}
