package com.aubergine.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs

enum class EdgeKind { LEFT, RIGHT, TOP }

/** Thin invisible-ish strip at a screen edge that notices a swipe and asks the service to open a panel. */
class EdgeStrip(ctx: Context, private val kind: EdgeKind, private val onSwipe: (EdgeKind) -> Unit) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x44FFFFFF }
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop * 2
    private var x0 = 0f
    private var y0 = 0f
    private var fired = false

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val t = dpf(3f)
        val r = when (kind) {
            EdgeKind.LEFT -> RectF(0f, h * 0.25f, t, h * 0.75f)
            EdgeKind.RIGHT -> RectF(w - t, h * 0.25f, w, h * 0.75f)
            EdgeKind.TOP -> RectF(w * 0.3f, 0f, w * 0.7f, t)
        }
        c.drawRoundRect(r, t / 2, t / 2, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; fired = false }
            MotionEvent.ACTION_MOVE -> if (!fired) {
                val dx = e.rawX - x0
                val dy = e.rawY - y0
                val hit = when (kind) {
                    EdgeKind.LEFT -> dx > slop && abs(dx) > abs(dy)
                    EdgeKind.RIGHT -> -dx > slop && abs(dx) > abs(dy)
                    EdgeKind.TOP -> dy > slop && abs(dy) > abs(dx)
                }
                if (hit) { fired = true; onSwipe(kind) }
            }
        }
        return true
    }
}

/**
 * Global overlays. While running it keeps small edge strips on top of every app. Swiping one opens the
 * same dock, drawer, spread or indicator panel as the home screen, in a window over the current app.
 * It also shows the Aubergine lock screen when the screen turns off, if that is switched on.
 * Everything here needs "Display over other apps"; without it the service stops itself.
 */
class OverlayService : Service(), ShellHost {
    companion object {
        @Volatile var instance: OverlayService? = null
        @Volatile private var homeVisible = false
        private const val CHANNEL = "shell"
        const val ACTION_SPREAD = "com.aubergine.launcher.SPREAD"

        /** Start or stop the service to match the permission, and re-read the switches. */
        fun sync(ctx: Context) {
            val i = Intent(ctx, OverlayService::class.java)
            if (Settings.canDrawOverlays(ctx)) {
                val running = instance
                if (running == null) {
                    try { ctx.startForegroundService(i) } catch (_: Exception) {}
                } else running.applyPrefs()
            } else {
                ctx.stopService(i)
            }
        }

        /** Show the open-apps spread over whatever is on screen. */
        fun showSpread(ctx: Context) {
            val s = instance
            if (s != null) s.expand(EdgeKind.RIGHT)
            else try {
                ctx.startForegroundService(Intent(ctx, OverlayService::class.java).setAction(ACTION_SPREAD))
            } catch (_: Exception) {}
        }

        /** The home screen has its own edge gestures, so the strips step aside while it is showing. */
        fun setHomeVisible(v: Boolean) { homeVisible = v; instance?.applyPrefs() }
        fun isHomeVisible(): Boolean = homeVisible
    }

    private lateinit var wm: WindowManager
    private val main = Handler(Looper.getMainLooper())
    private var anchor: View? = null
    private val strips = ArrayList<View>()
    private var shell: ShellView? = null
    private var apps: List<AppEntry>? = null
    private var appsAt = 0L
    private var building = false
    private var lockRegistered = false
    private var shellWm: WindowManager? = null

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            // The accessibility service draws the lock screen itself when it is on; this is the fallback.
            if (RecentsService.instance != null) return
            try {
                startActivity(Intent(this@OverlayService, LockActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            } catch (_: Exception) {}
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        Native.init(filesDir.absolutePath)
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Aubergine shell", NotificationManager.IMPORTANCE_MIN))
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle("Aubergine is running")
            .setContentText("Edge swipes, recents and lock screen")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
        applyPrefs()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SPREAD) expand(EdgeKind.RIGHT)
        return START_STICKY
    }

    override fun onDestroy() {
        removeStrips()
        anchor?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        anchor = null
        overlayClosed()
        unregisterLock()
        instance = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- windows

    private fun lp(w: Int, h: Int, flags: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT)

    fun applyPrefs() {
        main.post {
            if (!Settings.canDrawOverlays(this)) { stopSelf(); return@post }
            // A tiny always-present window. Android lets apps that show an overlay start activities
            // from the background, which the lock screen relies on.
            if (anchor == null) {
                val v = View(this)
                val p = lp(1, 1, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                p.gravity = Gravity.TOP or Gravity.START
                try { wm.addView(v, p); anchor = v } catch (_: Exception) {}
            }
            val wantEdges = Prefs.edges(this) && !homeVisible
            if (wantEdges && strips.isEmpty()) addStrips()
            else if (!wantEdges && strips.isNotEmpty()) removeStrips()
            if (Prefs.lock(this)) registerLock() else unregisterLock()
        }
    }

    private fun dimen(name: String): Int {
        val id = resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    private fun addStrip(kind: EdgeKind, w: Int, h: Int, gravity: Int, y: Int) {
        val v = EdgeStrip(this, kind) { expand(it) }
        val p = lp(w, h, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        p.gravity = gravity
        p.y = y
        try { wm.addView(v, p); strips.add(v) } catch (_: Exception) {}
    }

    private fun addStrips() {
        addStrip(EdgeKind.LEFT, dp(14f), dp(200f), Gravity.START or Gravity.CENTER_VERTICAL, 0)
        addStrip(EdgeKind.RIGHT, dp(14f), dp(200f), Gravity.END or Gravity.CENTER_VERTICAL, 0)
        addStrip(EdgeKind.TOP, dp(220f), dp(14f), Gravity.TOP or Gravity.CENTER_HORIZONTAL, dimen("status_bar_height"))
    }

    private fun removeStrips() {
        for (v in strips) try { wm.removeView(v) } catch (_: Exception) {}
        strips.clear()
    }

    // ---------------------------------------------------------------- panels over apps

    fun expand(kind: EdgeKind) {
        if (!Settings.canDrawOverlays(this)) return
        val existing = shell
        if (existing != null) { open(existing, kind); return }
        val cached = apps
        if (cached != null && System.currentTimeMillis() - appsAt < 60_000L) { build(kind, cached); return }
        if (building) return
        building = true
        Thread {
            val list = Apps.load(this)
            main.post { apps = list; appsAt = System.currentTimeMillis(); build(kind, list) }
        }.start()
    }

    private fun build(kind: EdgeKind, list: List<AppEntry>) {
        building = false
        if (shell != null) return
        val v = ShellView(this, this, true)
        v.setInsets(dimen("status_bar_height"), dimen("navigation_bar_height"))
        v.setApps(list)
        v.status.start()
        val p = lp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        // With the accessibility service on, draw above the system status bar so it cannot show through.
        val acc = RecentsService.instance
        var target = wm
        if (acc != null) {
            target = acc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            p.type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        }
        try { target.addView(v, p) } catch (_: Exception) {
            if (target !== wm) {
                p.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                target = wm
                try { wm.addView(v, p) } catch (_: Exception) { v.status.stop(); return }
            } else { v.status.stop(); return }
        }
        shellWm = target
        shell = v
        open(v, kind)
        // Failsafe: never leave an empty full-screen window blocking the app underneath.
        main.postDelayed({ if (shell === v && !v.isAnythingOpen()) overlayClosed() }, 2500)
    }

    private fun open(v: ShellView, kind: EdgeKind) {
        when (kind) {
            EdgeKind.LEFT -> v.openDock()
            EdgeKind.RIGHT -> v.openSpread()
            EdgeKind.TOP -> v.openPanel()
        }
    }

    // ---------------------------------------------------------------- lock screen

    private fun registerLock() {
        if (lockRegistered) return
        val f = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, f, Context.RECEIVER_EXPORTED)
        else registerReceiver(screenOff, f)
        lockRegistered = true
    }

    private fun unregisterLock() {
        if (!lockRegistered) return
        try { unregisterReceiver(screenOff) } catch (_: Exception) {}
        lockRegistered = false
    }

    // ---------------------------------------------------------------- ShellHost

    override fun startIntent(intent: Intent) { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    override fun isDefaultHome(): Boolean = true

    override fun requestHomeRole() {}

    override fun goHome() {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .setClass(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { startActivity(i) } catch (_: Exception) {}
        overlayClosed()
    }

    override fun overlayClosed() {
        val v = shell ?: return
        shell = null
        v.status.stop()
        try { (shellWm ?: wm).removeView(v) } catch (_: Exception) {}
        shellWm = null
    }
}
