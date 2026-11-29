package com.aubergine.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/** Aubergine's own back, home and recents buttons, drawn over the system navigation bar. */
class NavBarView(ctx: Context, private val onKey: (Int) -> Unit) : LinearLayout(ctx) {
    companion object { const val BACK = 0; const val HOME = 1; const val RECENTS = 2 }

    private class Btn(ctx: Context, private val kind: Int) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.FILL }
        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val r = dpf(7f)
            p.alpha = if (isPressed) 120 else 220
            when (kind) {
                BACK -> c.drawPath(Path().apply {
                    moveTo(cx - r, cy); lineTo(cx + r * 0.8f, cy - r); lineTo(cx + r * 0.8f, cy + r); close()
                }, p)
                HOME -> c.drawCircle(cx, cy, r, p)
                else -> c.drawRoundRect(RectF(cx - r * 0.9f, cy - r * 0.9f, cx + r * 0.9f, cy + r * 0.9f), dpf(2f), dpf(2f), p)
            }
        }
    }

    init {
        orientation = HORIZONTAL
        setBackgroundColor(0xFF161616.toInt()) // opaque, so the system bar underneath cannot show through
        gravity = Gravity.CENTER
        for (k in 0..2) {
            val b = Btn(ctx, k)
            b.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> v.isPressed = true
                    MotionEvent.ACTION_UP -> { v.isPressed = false; onKey(k) }
                    MotionEvent.ACTION_CANCEL -> v.isPressed = false
                }
                true
            }
            addView(b, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
    }
}
