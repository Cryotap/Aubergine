package com.aubergine.launcher

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View

/** Colours, fonts and small helpers for the Suru-style look (warm greys, aubergine, orange). */
object Suru {
    const val ORANGE = 0xFFE95420.toInt()
    const val AUBERGINE = 0xFF2C001E.toInt()
    const val PURPLE = 0xFF5E2750.toInt()
    const val PANEL = 0xF2161616.toInt()
    const val CARD = 0xFF2E2E2E.toInt()
    const val CARD_HI = 0xFF3D3D3D.toInt()
    const val TEXT = 0xFFFFFFFF.toInt()
    const val SUBTEXT = 0xFFB3ADA7.toInt()
    const val GREEN = 0xFF38B44A.toInt()
    const val RED = 0xFFDF382C.toInt()
    const val LINE = 0x22FFFFFF

    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val light: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)

    fun round(color: Int, radiusPx: Float, strokeColor: Int = 0, strokePx: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }
}

fun Context.dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density
fun View.dp(v: Float): Int = context.dp(v)
fun View.dpf(v: Float): Float = context.dpf(v)
