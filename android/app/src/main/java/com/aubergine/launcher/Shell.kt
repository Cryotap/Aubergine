package com.aubergine.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

interface ShellHost {
    fun startIntent(intent: Intent)
    fun isDefaultHome(): Boolean
    fun requestHomeRole()
    /** Dock home button while shown as an overlay over another app. */
    fun goHome()
    /** Called once every panel of an overlay-mode shell has closed again. */
    fun overlayClosed()
}

/**
 * The whole home screen. Three independent reveal groups, each driven by a pixel distance:
 *  - [s]  left group:  0 = hidden, dockW = launcher dock, width = app drawer
 *  - [r]  right group: 0 = hidden, width = recent-apps spread
 *  - [t]  top group:   0 = hidden, panelH = indicator panel
 * Edge swipes drag these values directly; releases settle them with a short animation.
 */
class ShellView(ctx: Context, private val host: ShellHost, private val overlay: Boolean = false) : FrameLayout(ctx), ShellCallbacks {
    val status = StatusMonitor(ctx) { onStatus() }

    private val wallpaper = Wallpaper(ctx)
    private val info = InfographicView(ctx, status)
    private val banner = tv(ctx, "Make Aubergine your home app", 14f, Suru.TEXT, Suru.medium)
    private val handleL = FrameLayout(ctx)
    private val handleR = FrameLayout(ctx)
    private val scrim = View(ctx)
    private val spread = SpreadView(ctx, this)
    private val drawer = DrawerView(ctx, this)
    private val dock = DockView(ctx, this)
    private val panel = IndicatorPanel(ctx, status, this)
    private val bar = IndicatorBar(ctx) { togglePanel() }

    private val dockW = ctx.dp(76f)
    private val edge = ctx.dp(26f)
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

    private var topInset = 0
    private var bottomInset = 0
    private var panelH = 0

    private var s = 0f
    private var r = 0f
    private var t = 0f
    private var animS: ValueAnimator? = null
    private var animR: ValueAnimator? = null
    private var animT: ValueAnimator? = null

    private var apps: List<AppEntry> = emptyList()
    private var byPkg: Map<String, AppEntry> = emptyMap()

    private enum class Cand { NONE, LEFT, RIGHT, TOP }
    private var cand = Cand.NONE
    private var drag = Cand.NONE
    private var downX = 0f
    private var downY = 0f
    private var startS = 0f
    private var startR = 0f
    private var startT = 0f
    private var vt: VelocityTracker? = null

    init {
        setWillNotDraw(true)
        addView(wallpaper, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(info, LayoutParams(0, 0, Gravity.CENTER))

        banner.apply {
            background = Suru.round(Suru.ORANGE, dpf(20f))
            setPadding(dp(20f), dp(11f), dp(20f), dp(11f))
            setOnClickListener { host.requestHomeRole() }
        }
        addView(banner, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))

        fun pill(h: FrameLayout, gravity: Int, onClick: () -> Unit) {
            val p = View(ctx).apply { background = Suru.round(0x66FFFFFF, dpf(2f)) }
            h.addView(p, LayoutParams(dp(4f), dp(56f), Gravity.CENTER))
            h.setOnClickListener { onClick() }
            addView(h, LayoutParams(dp(22f), dp(140f), gravity))
        }
        pill(handleL, Gravity.START or Gravity.CENTER_VERTICAL) { goS(dockW.toFloat()) }

        scrim.setBackgroundColor(0xFF000000.toInt())
        scrim.setOnClickListener { closeAll() }
        addView(scrim, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(spread, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        // Drawer is added after the dock so it slides over it and fills the whole width.
        addView(dock, LayoutParams(dockW, MATCH_PARENT))
        addView(drawer, LayoutParams(0, MATCH_PARENT))
        addView(panel, LayoutParams(MATCH_PARENT, 0))
        addView(bar, LayoutParams(MATCH_PARENT, bar.barHeight))
        if (overlay) {
            // Shown over another app: only the panels, no wallpaper, ring, handles or top bar.
            wallpaper.visibility = GONE
            info.visibility = GONE
            banner.visibility = GONE
            handleL.visibility = GONE
            handleR.visibility = GONE
            bar.visibility = GONE
        }
        applyAll()
    }

    /** Height of the top bar area: at least the bar itself, and tall enough to cover a display cutout. */
    private fun chromeH(): Int = if (overlay) topInset else max(topInset, bar.barHeight)

    // ---------------------------------------------------------------- layout

    fun setInsets(top: Int, bottom: Int) {
        topInset = top; bottomInset = bottom
        val chrome = chromeH()
        (bar.layoutParams as LayoutParams).height = chrome
        dock.setInsets(chrome, bottom)
        drawer.setInsets(chrome + dp(8f), bottom)
        spread.setInsets(chrome, bottom)
        panel.setInsets(chrome)
        (banner.layoutParams as LayoutParams).bottomMargin = bottom + dp(28f)
        (info.layoutParams as LayoutParams).topMargin = chrome
        requestLayout()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val h = MeasureSpec.getSize(heightSpec)
        val chrome = chromeH()
        val side = (min(w, h - chrome - bottomInset) * 0.84f).toInt().coerceAtLeast(0)
        (info.layoutParams as LayoutParams).apply { width = side; height = side }
        (drawer.layoutParams as LayoutParams).width = w
        panelH = min((h * 0.72f).toInt(), dp(470f)) + chrome
        (panel.layoutParams as LayoutParams).height = panelH
        super.onMeasure(widthSpec, heightSpec)
    }

    override fun onLayout(changed: Boolean, l: Int, tp: Int, rt: Int, b: Int) {
        super.onLayout(changed, l, tp, rt, b)
        applyAll()
        if (Build.VERSION.SDK_INT >= 29) {
            // Ask the system not to treat a band of each side edge as the Back gesture.
            val w = rt - l; val h = b - tp
            val band = dp(100f)
            systemGestureExclusionRects = listOf(
                Rect(0, h / 2 - band, dp(32f), h / 2 + band)
            )
        }
    }

    // ---------------------------------------------------------------- reveal state

    private fun applyAll() { applyS(); applyR(); applyT() }

    private fun setS(v: Float) { s = v.coerceIn(0f, max(1f, width.toFloat())); applyS() }
    private fun setR(v: Float) { r = v.coerceIn(0f, max(1f, width.toFloat())); applyR() }
    private fun setT(v: Float) { t = v.coerceIn(0f, max(1f, panelH.toFloat())); applyT() }

    private var drawerWasOpen = false

    private fun applyS() {
        val w = max(1f, width.toFloat())
        val d = dockW.toFloat()
        val dockP = (s / d).coerceIn(0f, 1f)
        val s0 = d + dp(24f)
        val drawerP = ((s - s0) / max(1f, w - s0)).coerceIn(0f, 1f)
        dock.translationX = -d * (1f - dockP)
        dock.visibility = if (s > 0f) VISIBLE else INVISIBLE
        drawer.translationX = -w * (1f - drawerP)
        drawer.visibility = if (drawerP > 0f) VISIBLE else INVISIBLE
        if (drawerWasOpen && drawerP == 0f) drawer.reset()
        drawerWasOpen = drawerP > 0f
        updateChrome()
    }

    private fun applyR() {
        val w = max(1f, width.toFloat())
        spread.translationX = w - r
        spread.visibility = if (r > 0f) VISIBLE else INVISIBLE
        updateChrome()
    }

    private fun applyT() {
        val h = max(1f, panelH.toFloat())
        panel.translationY = -h + t
        panel.visibility = if (t > 0f) VISIBLE else INVISIBLE
        updateChrome()
    }

    /** Scrim dimming and edge handles follow whichever group is furthest open. */
    private fun updateChrome() {
        val w = max(1f, width.toFloat())
        val s0 = (dockW + dp(24f)).toFloat()
        val dockP = (s / dockW).coerceIn(0f, 1f)
        val drawerP = ((s - s0) / max(1f, w - s0)).coerceIn(0f, 1f)
        val topP = (t / max(1f, panelH.toFloat())).coerceIn(0f, 1f)
        scrim.alpha = max(max(dockP * 0.25f, drawerP * 0.55f), topP * 0.45f)
        scrim.visibility = if (s > 0f || r > 0f || t > 0f) VISIBLE else GONE
        val open = max(max(dockP, (r / w) * 4f), topP * 4f).coerceIn(0f, 1f)
        handleL.alpha = 1f - open
        handleR.alpha = 1f - open
        if (!overlay) {
            val vis = if (open >= 1f) INVISIBLE else VISIBLE
            handleL.visibility = vis
            handleR.visibility = vis
        } else {
            val any = s > 0f || r > 0f || t > 0f
            if (any) wasOpen = true
            else if (wasOpen) { wasOpen = false; post { host.overlayClosed() } }
        }
    }

    private var wasOpen = false

    private fun tween(from: Float, to: Float, setter: (Float) -> Unit): ValueAnimator {
        val a = ValueAnimator.ofFloat(from, to)
        a.duration = (150 + 170 * abs(to - from) / max(1f, width.toFloat())).toLong().coerceIn(150L, 320L)
        a.interpolator = DecelerateInterpolator(1.6f)
        a.addUpdateListener { setter(it.animatedValue as Float) }
        a.start()
        return a
    }

    private fun goS(to: Float) { animS?.cancel(); animS = tween(s, to) { setS(it) } }
    private fun goR(to: Float) { animR?.cancel(); animR = tween(r, to) { setR(it) } }
    private fun goT(to: Float) { animT?.cancel(); animT = tween(t, to) { setT(it) } }

    fun closeAll() {
        if (s > 0f) goS(0f)
        if (r > 0f) goR(0f)
        if (t > 0f) goT(0f)
    }

    /** Close everything without animating, e.g. just before another app takes the screen. */
    fun snapClosed() {
        animS?.cancel(); animR?.cancel(); animT?.cancel()
        setS(0f); setR(0f); setT(0f)
    }

    fun isAnythingOpen(): Boolean = s > 0f || r > 0f || t > 0f

    /** Back button / gesture: closes whatever is open. Returns false when already at home. */
    fun handleBack(): Boolean {
        if (!isAnythingOpen()) return false
        closeAll()
        return true
    }

    private fun togglePanel() {
        if (t > 0f) { goT(0f); return }
        if (s > 0f) goS(0f)
        if (r > 0f) goR(0f)
        panel.openFresh()
        goT(panelH.toFloat())
    }

    /** Runs [a] once the view has a size (needed when opening right after it is added to a window). */
    private fun later(a: () -> Unit) {
        if (width > 0 && panelH > 0) { a(); return }
        addOnLayoutChangeListener(object : OnLayoutChangeListener {
            override fun onLayoutChange(v: View?, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or2: Int, ob: Int) {
                if (width > 0 && panelH > 0) { removeOnLayoutChangeListener(this); a() }
            }
        })
    }

    fun openDock() = later { goS(dockW.toFloat()) }
    fun openDrawer() = later { goS(width.toFloat()) }
    fun openSpread() = later {
        if (s > 0f) goS(0f)
        if (t > 0f) goT(0f)
        refreshLists()
        goR(width.toFloat())
    }
    fun openPanel() = later { if (t == 0f) togglePanel() }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (overlay && e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP && !handleBack()) host.overlayClosed()
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    // ---------------------------------------------------------------- gestures

    private fun candidateAt(x: Float, y: Float): Cand {
        val w = width.toFloat()
        val barBottom = chromeH().toFloat()
        // Top group: start in the indicator bar, or on the bottom grabber of an open panel.
        // The pull zone reaches below the bar so a swipe can start away from the very top edge, where Android
        // would show its own status bar instead.
        val pullZone = if (t == 0f) barBottom + dp(56f) else barBottom
        if (s == 0f && r == 0f && (y < pullZone || (t > 0f && y > t - panel.grabberHeight * 2))) return Cand.TOP
        // Left group: from the left edge, or anywhere on the open dock/drawer.
        if (r == 0f && t == 0f && (x < edge || (s > 0f && x < max(s, dockW.toFloat())))) return Cand.LEFT
        return Cand.NONE
    }

    private fun tryStart(e: MotionEvent): Boolean {
        if (cand == Cand.NONE) return false
        val dx = e.x - downX
        val dy = e.y - downY
        if (abs(dx) <= slop && abs(dy) <= slop) return false
        val horizontal = abs(dx) > abs(dy)
        val ok = when (cand) {
            Cand.LEFT -> horizontal && ((dx > 0f && s < dockW) || (dx < 0f && s > 0f))
            Cand.RIGHT -> horizontal && ((dx < 0f && r < width) || (dx > 0f && r > 0f))
            Cand.TOP -> !horizontal && ((dy > 0f && t < panelH) || (dy < 0f && t > 0f))
            Cand.NONE -> false
        }
        if (!ok) { cand = Cand.NONE; return false }
        drag = cand
        startS = s; startR = r; startT = t
        animS?.cancel(); animR?.cancel(); animT?.cancel()
        parent?.requestDisallowInterceptTouchEvent(true)
        dragMove(e)
        return true
    }

    private fun dragMove(e: MotionEvent) {
        when (drag) {
            Cand.LEFT -> {
                // The full drawer opens only from the apps button. Dragging opens the dock and no further,
                // but an open drawer can still be dragged shut.
                val v = startS + (e.x - downX)
                setS(if (startS <= dockW) min(v, dockW.toFloat()) else v)
            }
            Cand.RIGHT -> setR(startR - (e.x - downX))
            Cand.TOP -> setT(startT + (e.y - downY))
            Cand.NONE -> {}
        }
    }

    private fun settle() {
        val tracker = vt ?: return
        tracker.computeCurrentVelocity(1000)
        val vx = tracker.xVelocity
        val vy = tracker.yVelocity
        val w = width.toFloat()
        val d = dockW.toFloat()
        when (drag) {
            Cand.LEFT -> {
                var target = when {
                    s < d * 0.5f -> 0
                    s < d + (w - d) * 0.35f -> 1
                    else -> 2
                }
                if (vx > 1200f) target = if (s < d * 0.9f) 1 else 2
                if (vx < -1200f) target = if (s > d * 1.1f) 1 else 0
                if (startS <= d && target == 2) target = 1
                goS(floatArrayOf(0f, d, w)[target])
            }
            Cand.RIGHT -> goR(if (vx < -1000f || (vx < 1000f && r > w * 0.3f)) w else 0f)
            Cand.TOP -> goT(if (vy > 1000f || (vy > -1000f && t > panelH * 0.35f)) panelH.toFloat() else 0f)
            Cand.NONE -> {}
        }
    }

    private fun endGesture() {
        vt?.recycle(); vt = null
        drag = Cand.NONE; cand = Cand.NONE
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; drag = Cand.NONE
                vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(e)
                cand = candidateAt(e.x, e.y)
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                if (drag == Cand.NONE) tryStart(e)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (drag == Cand.NONE) endGesture()
        }
        return drag != Cand.NONE
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                if (drag == Cand.NONE) tryStart(e) else dragMove(e)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt?.addMovement(e)
                if (drag != Cand.NONE) settle()
                endGesture()
            }
        }
        return true
    }

    // ---------------------------------------------------------------- data

    fun setApps(list: List<AppEntry>) {
        apps = list
        byPkg = list.associateBy { it.pkg }
        drawer.setApps(list)
        if (list.isNotEmpty() && !Native.isSeeded()) {
            Apps.defaultPackages(context).filter { byPkg.containsKey(it) }.forEach { Native.setFavourite(it, true) }
            Native.markSeeded()
        }
        refreshLists()
    }

    fun refreshLists() {
        val open = Running.open(context).mapNotNull { byPkg[it] }
        val favs = Native.favourites().lines2().mapNotNull { byPkg[it] }
        dock.bind(favs, open.map { it.pkg }.toSet())
        spread.bind(open)
    }

    /** Re-draws the panel page, e.g. so the Shell tab shows permissions just granted in Settings. */
    fun refreshPanel() = panel.openFresh()

    fun refreshBanner() {
        if (overlay) return
        banner.visibility = if (host.isDefaultHome()) GONE else VISIBLE
    }

    private fun onStatus() {
        bar.update(status)
        panel.onStatus()
        info.invalidate()
    }

    // ---------------------------------------------------------------- ShellCallbacks

    override fun launch(e: AppEntry, from: View?) {
        Apps.launch(context, e, from)
        snapClosed()
        refreshLists()
    }

    override fun system(intent: Intent) {
        try { host.startIntent(intent) } catch (_: Exception) {}
        snapClosed()
    }

    override fun showHome() { if (overlay) host.goHome() else closeAll() }

    override fun closeApp(e: AppEntry) { Apps.close(context, e.pkg); refreshLists() }

    override fun closeAllApps() {
        Running.open(context).forEach { Apps.close(context, it) }
        refreshLists()
    }

    override fun showDrawer() { goS(width.toFloat()) }

    override fun recentsChanged() = refreshLists()

    override fun appMenu(anchor: View, e: AppEntry, fromDock: Boolean) {
        val favs = Native.favourites().lines2()
        val idx = favs.indexOf(e.pkg)
        val items = ArrayList<Pair<String, () -> Unit>>()
        if (idx >= 0) {
            if (fromDock && idx > 0) items.add("Move up" to { Native.moveFavourite(e.pkg, idx - 1); refreshLists() })
            items.add("Remove from launcher" to { Native.setFavourite(e.pkg, false); refreshLists() })
        } else {
            items.add("Pin to launcher" to { Native.setFavourite(e.pkg, true); refreshLists() })
        }
        items.add("App info" to { system(Apps.appInfoIntent(e.pkg)) })
        items.add("Uninstall" to { system(Apps.uninstallIntent(e.pkg)) })
        showMenu(anchor, items, fromDock)
    }
}
