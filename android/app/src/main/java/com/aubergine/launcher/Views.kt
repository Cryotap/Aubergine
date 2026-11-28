package com.aubergine.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.text.format.DateFormat
import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** App icon clipped to a rounded square, like the Suru icon shape. */
class IconView(ctx: Context, drawable: Drawable? = null, private val radiusFrac: Float = 0.22f) : View(ctx) {
    private var icon: Drawable? = null

    /** Each view gets its own Drawable copy, because bounds are per-instance. */
    fun setIcon(d: Drawable?) {
        icon = d?.constantState?.newDrawable()?.mutate() ?: d
        invalidate()
    }

    init {
        setIcon(drawable)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                o.setRoundRect(0, 0, v.width, v.height, min(v.width, v.height) * radiusFrac)
            }
        }
        clipToOutline = true
    }

    override fun onDraw(c: Canvas) {
        icon?.let {
            it.setBounds(0, 0, width, height)
            it.draw(c)
        }
    }
}

enum class Glyph { HOME, APPS, SEARCH, CLOSE, GEAR_DOT }

/** Small vector glyphs drawn by hand so the shell needs no image assets. */
class GlyphView(ctx: Context, private val glyph: Glyph, private val color: Int = Suru.TEXT) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val s = min(w, h)
        val cx = w / 2; val cy = h / 2
        p.color = color
        when (glyph) {
            Glyph.HOME -> {
                p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.1f
                c.drawCircle(cx, cy, s * 0.3f, p)
                p.style = Paint.Style.FILL
                c.drawCircle(cx, cy, s * 0.08f, p)
            }
            Glyph.APPS -> {
                p.style = Paint.Style.FILL
                val cell = s * 0.16f; val gap = s * 0.1f
                val start = -(cell * 3 + gap * 2) / 2
                for (r in 0..2) for (q in 0..2) {
                    val x = cx + start + q * (cell + gap)
                    val y = cy + start + r * (cell + gap)
                    c.drawRoundRect(x, y, x + cell, y + cell, cell * 0.25f, cell * 0.25f, p)
                }
            }
            Glyph.SEARCH -> {
                p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.09f; p.strokeCap = Paint.Cap.ROUND
                c.drawCircle(cx - s * 0.06f, cy - s * 0.06f, s * 0.22f, p)
                c.drawLine(cx + s * 0.1f, cy + s * 0.1f, cx + s * 0.28f, cy + s * 0.28f, p)
            }
            Glyph.CLOSE -> {
                p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.09f; p.strokeCap = Paint.Cap.ROUND
                val d = s * 0.2f
                c.drawLine(cx - d, cy - d, cx + d, cy + d, p)
                c.drawLine(cx - d, cy + d, cx + d, cy - d, p)
            }
            Glyph.GEAR_DOT -> {
                p.style = Paint.Style.FILL
                for (i in -1..1) c.drawCircle(cx, cy + i * s * 0.22f, s * 0.07f, p)
            }
        }
    }
}

/** Wi-Fi arcs / mobile bars / offline dash. */
class NetGlyph(ctx: Context) : View(ctx) {
    var kind = StatusMonitor.NET_OFFLINE
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.color = Suru.TEXT
        when (kind) {
            StatusMonitor.NET_WIFI -> {
                p.style = Paint.Style.STROKE; p.strokeWidth = h * 0.11f; p.strokeCap = Paint.Cap.ROUND
                val cx = w / 2; val by = h * 0.82f
                for (i in 1..3) {
                    val r = h * 0.24f * i
                    c.drawArc(RectF(cx - r, by - r, cx + r, by + r), 225f, 90f, false, p)
                }
                p.style = Paint.Style.FILL
                c.drawCircle(cx, by, h * 0.07f, p)
            }
            StatusMonitor.NET_MOBILE, StatusMonitor.NET_OTHER -> {
                p.style = Paint.Style.FILL
                val bw = w / 7f
                for (i in 0..3) {
                    val bh = h * (0.3f + 0.2f * i)
                    val x = bw * (1 + i * 1.6f)
                    c.drawRoundRect(x, h * 0.9f - bh, x + bw, h * 0.9f, bw / 3, bw / 3, p)
                }
            }
            else -> {
                p.style = Paint.Style.STROKE; p.strokeWidth = h * 0.11f; p.strokeCap = Paint.Cap.ROUND
                p.alpha = 140
                c.drawLine(w * 0.25f, h / 2, w * 0.75f, h / 2, p)
            }
        }
    }
}

/** Horizontal battery with fill level. */
class BatteryGlyph(ctx: Context) : View(ctx) {
    var level = 100
    var charging = false
    fun set(l: Int, ch: Boolean) { level = l; charging = ch; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val body = RectF(0f, h * 0.18f, w * 0.9f, h * 0.82f)
        p.style = Paint.Style.STROKE; p.strokeWidth = h * 0.09f; p.color = Suru.TEXT
        c.drawRoundRect(body, h * 0.12f, h * 0.12f, p)
        p.style = Paint.Style.FILL
        c.drawRect(w * 0.92f, h * 0.38f, w, h * 0.62f, p)
        p.color = when {
            charging -> Suru.GREEN
            level <= 15 -> Suru.RED
            else -> Suru.TEXT
        }
        val pad = h * 0.11f
        val right = body.left + pad + (body.width() - 2 * pad) * level.coerceIn(0, 100) / 100f
        c.drawRoundRect(body.left + pad, body.top + pad, right, body.bottom - pad, h * 0.05f, h * 0.05f, p)
    }
}

/** Purple-to-aubergine wallpaper with a warm glow and a few faint facets, in the Suru spirit. */
class Wallpaper(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.shader = LinearGradient(0f, 0f, w, h, intArrayOf(0xFF5E2750.toInt(), 0xFF3B0A2E.toInt(), 0xFF230018.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = RadialGradient(w * 0.15f, h * 1.02f, h * 0.7f, 0x66E95420, 0x00E95420, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        facet(c, w * 0.0f, h * 0.18f, w * 0.7f, h * 0.0f, w * 1.0f, h * 0.35f, 0x0DFFFFFF)
        facet(c, w * 1.0f, h * 0.35f, w * 0.3f, h * 0.62f, w * 1.0f, h * 0.9f, 0x0AFFFFFF)
        facet(c, 0f, h * 0.7f, w * 0.55f, h * 1.0f, 0f, h * 1.0f, 0x10000000)
        facet(c, w * 0.6f, 0f, w * 1.0f, 0f, w * 1.0f, h * 0.2f, 0x0AFFFFFF)
    }

    private fun facet(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, color: Int) {
        path.reset(); path.moveTo(x1, y1); path.lineTo(x2, y2); path.lineTo(x3, y3); path.close()
        p.color = color
        c.drawPath(path, p)
    }
}

/**
 * Home-screen "infographic": a ring of 60 dots for the minutes of the hour, an inner ring of dots
 * for the battery, and the time and date in the middle. Tap to flip the bottom line.
 */
class InfographicView(ctx: Context, private val status: StatusMonitor) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handler = Handler(Looper.getMainLooper())
    private var showStorage = false
    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            val now = System.currentTimeMillis()
            handler.postDelayed(this, 60_000 - now % 60_000 + 50)
        }
    }

    init { setOnClickListener { showStorage = !showStorage; invalidate() } }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); handler.removeCallbacks(tick); tick.run() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); handler.removeCallbacks(tick) }

    private fun freeStorage(): String = try {
        val st = StatFs(Environment.getDataDirectory().path)
        val gb = st.availableBytes / 1_073_741_824.0
        String.format(Locale.getDefault(), "%.1f GB free", gb)
    } catch (_: Exception) { "" }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2; val cy = h / 2
        val r = min(w, h) / 2 - dpf(6f)
        val cal = Calendar.getInstance()
        val minute = cal.get(Calendar.MINUTE)

        p.style = Paint.Style.FILL
        // Outer ring: minutes elapsed this hour.
        val dotR = r * 0.022f
        for (i in 0 until 60) {
            val a = -PI / 2 + i * 2 * PI / 60
            p.color = if (i <= minute) Suru.ORANGE else 0x33FFFFFF
            c.drawCircle(cx + (r * cos(a)).toFloat(), cy + (r * sin(a)).toFloat(), if (i % 5 == 0) dotR * 1.5f else dotR, p)
        }
        // Inner ring: battery.
        val r2 = r * 0.8f
        val lit = (status.level.coerceIn(0, 100) * 40 / 100)
        val batt = when { status.charging -> Suru.GREEN; status.level <= 15 -> Suru.RED; else -> 0xFFFFFFFF.toInt() }
        for (i in 0 until 40) {
            val a = -PI / 2 + i * 2 * PI / 40
            p.color = if (i < lit) batt else 0x22FFFFFF
            c.drawCircle(cx + (r2 * cos(a)).toFloat(), cy + (r2 * sin(a)).toFloat(), dotR, p)
        }

        // Time, date, info line.
        val is24 = DateFormat.is24HourFormat(context)
        val time = DateFormat.format(if (is24) "HH:mm" else "h:mm", cal).toString()
        p.color = Suru.TEXT
        p.typeface = Suru.light
        p.textAlign = Paint.Align.CENTER
        p.textSize = r * 0.42f
        c.drawText(time, cx, cy + r * 0.1f, p)
        p.typeface = Suru.regular
        p.textSize = r * 0.115f
        p.color = Suru.SUBTEXT
        c.drawText(DateFormat.format("EEEE, d MMMM", Date()).toString(), cx, cy + r * 0.3f, p)
        p.color = Suru.TEXT
        p.textSize = r * 0.1f
        val info = if (showStorage) freeStorage()
        else "${status.level}%" + if (status.charging) " · charging" else ""
        c.drawText(info, cx, cy + r * 0.48f, p)
    }
}
