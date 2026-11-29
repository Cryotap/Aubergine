package com.aubergine.launcher

import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import kotlin.math.min

/**
 * The lock screen picture: wallpaper, the dotted ring with time, and "Swipe up to unlock".
 * It is shown either in [LockActivity] or as an accessibility overlay window above the system lock screen.
 */
class LockView(ctx: Context, private val onUnlock: () -> Unit) : FrameLayout(ctx) {
    private var ring: View? = null
    val status: StatusMonitor = StatusMonitor(ctx) { ring?.invalidate() }
    private val content = FrameLayout(ctx)
    private var y0 = 0f

    init {
        addView(Wallpaper(ctx), LayoutParams(-1, -1))
        val r = InfographicView(ctx, status)
        r.isClickable = false // so a swipe that starts on the ring still reaches this view
        ring = r
        val dm = ctx.resources.displayMetrics
        val side = (min(dm.widthPixels, dm.heightPixels) * 0.84f).toInt()
        content.addView(r, LayoutParams(side, side, Gravity.CENTER))
        val hint = tv(ctx, "Swipe up to unlock", 15f, Suru.SUBTEXT)
        content.addView(hint, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(72f)
        })
        addView(content, LayoutParams(-1, -1))
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); status.start() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); status.stop() }

    fun reset() {
        content.animate().translationY(0f).alpha(1f).setDuration(160).start()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> y0 = e.rawY
            MotionEvent.ACTION_MOVE -> {
                val d = min(0f, e.rawY - y0)
                content.translationY = d
                content.alpha = (1f + d / height.coerceAtLeast(1) * 1.4f).coerceIn(0.2f, 1f)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                if (y0 - e.rawY > height * 0.22f) onUnlock() else reset()
        }
        return true
    }
}
