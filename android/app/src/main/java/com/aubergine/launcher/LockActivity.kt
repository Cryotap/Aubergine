package com.aubergine.launcher

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.window.OnBackInvokedDispatcher
import android.widget.FrameLayout
import kotlin.math.min

/**
 * Aubergine lock screen. It is drawn over the system lock screen when the screen wakes. It is not a
 * replacement for it: if you use a PIN, pattern or fingerprint, Android still asks for it after you
 * swipe up here, and anyone can still reach that Android screen, so treat this as looks only.
 */
class LockActivity : Activity() {
    private lateinit var status: StatusMonitor
    private lateinit var content: FrameLayout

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

        val dm = resources.displayMetrics
        val root = FrameLayout(this)
        root.addView(Wallpaper(this), FrameLayout.LayoutParams(-1, -1))

        var ringRef: View? = null
        status = StatusMonitor(this) { ringRef?.invalidate() }
        val ring = InfographicView(this, status)
        ring.isClickable = false // so a swipe that starts on the ring still reaches the root
        ringRef = ring
        val side = (min(dm.widthPixels, dm.heightPixels) * 0.84f).toInt()
        content = FrameLayout(this)
        content.addView(ring, FrameLayout.LayoutParams(side, side, Gravity.CENTER))
        val hint = tv(this, "Swipe up to unlock", 15f, Suru.SUBTEXT)
        content.addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(72f)
        })
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        window.goImmersive()

        var y0 = 0f
        root.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> y0 = e.rawY
                MotionEvent.ACTION_MOVE -> {
                    val d = min(0f, e.rawY - y0)
                    content.translationY = d
                    content.alpha = (1f + d / root.height.coerceAtLeast(1) * 1.4f).coerceIn(0.2f, 1f)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    if (y0 - e.rawY > root.height * 0.22f) unlock() else reset()
            }
            true
        }

        // A lock screen has nowhere to go back to.
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {}
        }
    }

    private fun reset() {
        content.animate().translationY(0f).alpha(1f).setDuration(160).start()
    }

    /** Asks Android to dismiss its own lock screen. If it is secure, the PIN or fingerprint prompt appears now. */
    private fun unlock() {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { finish() }
            override fun onDismissError() { finish() }
            override fun onDismissCancelled() { reset() }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        reset()
    }

    override fun onStart() { super.onStart(); status.start() }
    override fun onStop() { super.onStop(); status.stop() }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.goImmersive()
    }

    @Deprecated("Below Android 13 only; newer versions use the back dispatcher.")
    override fun onBackPressed() {}
}
