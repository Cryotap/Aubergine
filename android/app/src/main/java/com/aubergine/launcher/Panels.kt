package com.aubergine.launcher

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextClock
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

interface ShellCallbacks {
    fun launch(e: AppEntry, from: View?)
    fun system(intent: Intent)
    fun showHome()
    fun showDrawer()
    fun appMenu(anchor: View, e: AppEntry, fromDock: Boolean)
    fun recentsChanged()
    /** Close an app for real (kills its background process) and drop it from the open list. */
    fun closeApp(e: AppEntry)
    fun closeAllApps()
}

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun tv(ctx: Context, s: String, sp: Float, color: Int = Suru.TEXT, face: android.graphics.Typeface = Suru.regular): TextView =
    TextView(ctx).apply {
        this.text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); setTextColor(color); typeface = face
        includeFontPadding = false
    }

/** Dark popup menu used for long-press on app icons. */
fun showMenu(anchor: View, items: List<Pair<String, () -> Unit>>, beside: Boolean) {
    val ctx = anchor.context
    val box = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = Suru.round(0xFF1E1E1E.toInt(), ctx.dpf(10f), Suru.LINE, 1)
        setPadding(0, ctx.dp(6f), 0, ctx.dp(6f))
    }
    val pw = PopupWindow(box, WRAP, WRAP, true)
    pw.setBackgroundDrawable(ColorDrawable(0))
    pw.elevation = ctx.dpf(10f)
    for ((label, action) in items) {
        val t = tv(ctx, label, 15f).apply {
            setPadding(ctx.dp(18f), ctx.dp(12f), ctx.dp(26f), ctx.dp(12f))
            setOnClickListener { pw.dismiss(); action() }
        }
        box.addView(t)
    }
    if (beside) pw.showAsDropDown(anchor, anchor.width, -anchor.height) else pw.showAsDropDown(anchor, 0, -anchor.height / 2)
}

/** Left launcher: orange home button, pinned apps, apps (drawer) button. */
class DockView(ctx: Context, private val cb: ShellCallbacks) : LinearLayout(ctx) {
    private val list = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }

    init {
        orientation = VERTICAL
        background = ColorDrawable(Suru.PANEL)
        isClickable = true // swallow touches so the scrim behind never sees them
        val home = FrameLayout(ctx).apply {
            val b = android.widget.ImageView(ctx).apply {
                setImageResource(R.drawable.aubergine_logo)
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            }
            addView(b, FrameLayout.LayoutParams(ctx.dp(44f), ctx.dp(44f), Gravity.CENTER))
            setOnClickListener { cb.showHome() }
        }
        addView(home, LayoutParams(MATCH, ctx.dp(68f)))
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER }
        scroll.addView(list, FrameLayout.LayoutParams(MATCH, WRAP))
        addView(scroll, LayoutParams(MATCH, 0, 1f))
        val apps = FrameLayout(ctx).apply {
            val b = FrameLayout(ctx).apply { background = Suru.round(Suru.CARD, ctx.dpf(12f)) }
            b.addView(GlyphView(ctx, Glyph.APPS), FrameLayout.LayoutParams(MATCH, MATCH))
            addView(b, FrameLayout.LayoutParams(ctx.dp(48f), ctx.dp(48f), Gravity.CENTER))
            setOnClickListener { cb.showDrawer() }
        }
        addView(apps, LayoutParams(MATCH, ctx.dp(68f)))
    }

    fun setInsets(top: Int, bottom: Int) = setPadding(0, top, 0, bottom)

    /** [recent] marks apps opened lately with the orange edge tab. */
    fun bind(favs: List<AppEntry>, recent: Set<String>) {
        list.removeAllViews()
        for (e in favs) {
            val item = FrameLayout(context)
            val icon = IconView(context, e.icon)
            item.addView(icon, FrameLayout.LayoutParams(dp(52f), dp(52f), Gravity.CENTER))
            if (e.pkg in recent) {
                val tab = View(context).apply { background = Suru.round(Suru.ORANGE, dpf(2f)) }
                item.addView(tab, FrameLayout.LayoutParams(dp(3f), dp(16f), Gravity.START or Gravity.CENTER_VERTICAL))
            }
            item.setOnClickListener { cb.launch(e, icon) }
            item.setOnLongClickListener { cb.appMenu(item, e, true); true }
            list.addView(item, LayoutParams(MATCH, dp(66f)))
        }
    }
}

private class DrawerCell(ctx: Context) : LinearLayout(ctx) {
    val icon = IconView(ctx)
    val label = tv(ctx, "", 12f).apply {
        gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(2f), dp(10f), dp(2f), dp(6f))
        addView(icon, LayoutParams(dp(56f), dp(56f)))
        addView(label, LayoutParams(MATCH, WRAP).apply { topMargin = dp(7f) })
    }

    fun bind(e: AppEntry) { icon.setIcon(e.icon); label.text = e.label }
}

/** App drawer: search field on top, alphabetical grid below. Ranking comes from the Rust core. */
class DrawerView(ctx: Context, private val cb: ShellCallbacks) : LinearLayout(ctx) {
    private val search = EditText(ctx)
    private val grid = GridView(ctx)
    private val empty = tv(ctx, "No apps found", 15f, Suru.SUBTEXT)
    private val adapter = Adapter()
    private var all: List<AppEntry> = emptyList()
    private var byPkg: Map<String, AppEntry> = emptyMap()
    private var lines = ""

    private inner class Adapter : BaseAdapter() {
        var items: List<AppEntry> = emptyList()
        override fun getCount() = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val cell = (convertView as? DrawerCell) ?: DrawerCell(parent.context)
            cell.bind(items[position])
            return cell
        }
    }

    init {
        orientation = VERTICAL
        background = ColorDrawable(Suru.PANEL)
        isClickable = true

        val row = FrameLayout(ctx)
        search.apply {
            hint = "Search"
            setHintTextColor(Suru.SUBTEXT)
            setTextColor(Suru.TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = Suru.round(Suru.CARD, dpf(10f))
            setPadding(dp(44f), 0, dp(14f), 0)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = refilter()
            })
            setOnEditorActionListener { _, _, _ ->
                adapter.items.firstOrNull()?.let { cb.launch(it, null) }
                true
            }
        }
        row.addView(search, FrameLayout.LayoutParams(MATCH, dp(44f)))
        row.addView(GlyphView(ctx, Glyph.SEARCH, Suru.SUBTEXT), FrameLayout.LayoutParams(dp(44f), dp(44f)))
        addView(row, LayoutParams(MATCH, WRAP).apply { setMargins(dp(14f), 0, dp(14f), dp(6f)) })

        grid.apply {
            this.adapter = this@DrawerView.adapter
            selector = ColorDrawable(0)
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            clipToPadding = false
            verticalSpacing = dp(4f)
            numColumns = 4
            setOnItemClickListener { _, v, pos, _ -> cb.launch(this@DrawerView.adapter.items[pos], (v as DrawerCell).icon) }
            setOnItemLongClickListener { _, v, pos, _ -> cb.appMenu(v, this@DrawerView.adapter.items[pos], false); true }
            setOnScrollChangeListener { _, _, _, _, _ -> hideKeyboard() }
        }
        addView(grid, LayoutParams(MATCH, 0, 1f))
        empty.gravity = Gravity.CENTER
        addView(empty, LayoutParams(MATCH, WRAP).apply { topMargin = dp(40f) })
        empty.visibility = GONE
    }

    fun setInsets(top: Int, bottom: Int) {
        setPadding(0, top, 0, 0)
        grid.setPadding(dp(8f), dp(4f), dp(8f), bottom + dp(16f))
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        fitColumns(w)
    }

    /** Never wider than the screen, so a stale landscape size cannot leave a portrait grid with far too many columns. */
    private fun fitColumns(w: Int) {
        val usable = if (w > 0) min(w, resources.displayMetrics.widthPixels) else resources.displayMetrics.widthPixels
        val n = max(3, usable / dp(84f))
        if (grid.numColumns != n) grid.numColumns = n
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (r - l > 0) fitColumns(r - l)
    }

    override fun onConfigurationChanged(c: android.content.res.Configuration) {
        super.onConfigurationChanged(c)
        post { fitColumns(width) }
    }

    fun setApps(apps: List<AppEntry>) {
        all = apps
        byPkg = apps.associateBy { it.pkg }
        lines = apps.joinToString("\n") { it.pkg + "\t" + it.label.replace('\t', ' ').replace('\n', ' ') }
        refilter()
    }

    private fun refilter() {
        val order = Native.rank(search.text.toString(), lines).lines2()
        adapter.items = order.mapNotNull { byPkg[it] }
        adapter.notifyDataSetChanged()
        empty.visibility = if (adapter.items.isEmpty()) VISIBLE else GONE
        grid.setSelection(0)
    }

    fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(windowToken, 0)
    }

    fun reset() {
        hideKeyboard()
        search.clearFocus()
        if (search.text.isNotEmpty()) search.setText("")
    }
}

/** Right-edge "spread": cards for recently opened apps. Android hides other apps' live windows from launchers. */
class SpreadView(ctx: Context, private val cb: ShellCallbacks) : FrameLayout(ctx) {
    private val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val scroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER }
    private val empty = tv(ctx, "No open apps.\nApps you open will show up here.", 15f, Suru.SUBTEXT)
    private val clear = tv(ctx, "Close all", 14f, Suru.TEXT, Suru.medium)

    init {
        background = ColorDrawable(0xEB140011.toInt())
        isClickable = true
        scroll.addView(row, FrameLayout.LayoutParams(WRAP, MATCH))
        addView(scroll, LayoutParams(MATCH, MATCH))
        empty.gravity = Gravity.CENTER
        addView(empty, LayoutParams(WRAP, WRAP, Gravity.CENTER))
        clear.apply {
            background = Suru.round(Suru.CARD, dpf(18f))
            setPadding(dp(22f), dp(10f), dp(22f), dp(10f))
            setOnClickListener { cb.closeAllApps() }
        }
        addView(clear, LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        // Tapping the empty background closes the spread.
        row.setOnClickListener { cb.showHome() }
        scroll.setOnClickListener { cb.showHome() }
    }

    fun setInsets(top: Int, bottom: Int) {
        (clear.layoutParams as LayoutParams).bottomMargin = bottom + dp(20f)
        clear.requestLayout()
        scroll.setPadding(0, top, 0, bottom + dp(80f))
        scroll.clipToPadding = true
    }

    fun bind(recents: List<AppEntry>) {
        row.removeAllViews()
        empty.visibility = if (recents.isEmpty()) VISIBLE else GONE
        clear.visibility = if (recents.isEmpty()) GONE else VISIBLE
        val cardH = (resources.displayMetrics.heightPixels * 0.5f).toInt()
        row.setPadding(dp(24f), 0, dp(24f), 0)
        for (e in recents) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = Suru.round(Suru.CARD, dpf(14f), Suru.LINE, 1)
                setPadding(dp(14f), dp(10f), dp(8f), dp(14f))
            }
            val head = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val title = tv(context, e.label, 14f, Suru.TEXT, Suru.medium).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            head.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
            val x = GlyphView(context, Glyph.CLOSE, Suru.SUBTEXT).apply {
                setOnClickListener { cb.closeApp(e) }
            }
            head.addView(x, LinearLayout.LayoutParams(dp(36f), dp(36f)))
            card.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))
            val big = IconView(context, e.icon, 0.22f)
            card.addView(big, LinearLayout.LayoutParams(dp(96f), dp(96f)).apply { topMargin = dp(36f) })
            card.setOnClickListener { cb.launch(e, big) }
            row.addView(card, LinearLayout.LayoutParams(dp(200f), cardH).apply { setMargins(dp(8f), 0, dp(8f), 0) })
        }
    }
}

/** Always-visible top strip: network, battery, clock. Tap or pull down to open the indicator panel. */
class IndicatorBar(ctx: Context, onOpen: () -> Unit) : FrameLayout(ctx) {
    private val net = NetGlyph(ctx)
    private val bat = BatteryGlyph(ctx)
    private val pct = tv(ctx, "", 12f, Suru.TEXT, Suru.medium)
    val barHeight = ctx.dp(28f)

    init {
        background = ColorDrawable(Suru.PANEL)
        setOnClickListener { onOpen() }
        val rowLayout = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        rowLayout.addView(net, LinearLayout.LayoutParams(dp(16f), dp(14f)))
        rowLayout.addView(pct, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(12f) })
        rowLayout.addView(bat, LinearLayout.LayoutParams(dp(22f), dp(12f)).apply { leftMargin = dp(4f) })
        val clock = TextClock(ctx).apply {
            format12Hour = "h:mm a"; format24Hour = "HH:mm"
            setTextColor(Suru.TEXT); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f); typeface = Suru.medium
            includeFontPadding = false
        }
        rowLayout.addView(clock, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(14f) })
        addView(rowLayout, LayoutParams(WRAP, MATCH, Gravity.END).apply { rightMargin = dp(14f) })
    }

    fun update(s: StatusMonitor) {
        net.kind = s.net
        bat.set(s.level, s.charging)
        pct.text = "${s.level}%"
    }
}

/** Pull-down panel with Time, Network, Sound and Battery pages. Android only lets apps open system screens for toggles. */
class IndicatorPanel(ctx: Context, private val status: StatusMonitor, private val cb: ShellCallbacks) : LinearLayout(ctx) {
    private val tabs = LinearLayout(ctx).apply { orientation = HORIZONTAL }
    private val body = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val names = listOf("Time", "Network", "Sound", "Battery", "Shell")
    private var page = 0
    val grabberHeight = ctx.dp(26f)

    init {
        orientation = VERTICAL
        isClickable = true
        background = GradientDrawable().apply {
            setColor(Suru.PANEL)
            val r = ctx.dpf(18f)
            cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
        }
        addView(tabs, LayoutParams(MATCH, dp(40f)))
        addView(body, LayoutParams(MATCH, 0, 1f))
        val grab = FrameLayout(ctx)
        val pill = View(ctx).apply { background = Suru.round(0x66FFFFFF, dpf(2f)) }
        grab.addView(pill, FrameLayout.LayoutParams(dp(44f), dp(4f), Gravity.CENTER))
        addView(grab, LayoutParams(MATCH, grabberHeight))
        select(0)
    }

    fun setInsets(top: Int) = setPadding(dp(16f), top + dp(6f), dp(16f), 0)

    fun onStatus() { if (page == 1 || page == 3) select(page) }
    fun openFresh() = select(page)

    private fun select(i: Int) {
        page = i
        tabs.removeAllViews()
        names.forEachIndexed { idx, n ->
            val t = tv(context, n, 14f, if (idx == i) Suru.TEXT else Suru.SUBTEXT, if (idx == i) Suru.medium else Suru.regular).apply {
                gravity = Gravity.CENTER
                setOnClickListener { select(idx) }
            }
            val cell = FrameLayout(context)
            cell.addView(t, FrameLayout.LayoutParams(MATCH, MATCH))
            if (idx == i) cell.addView(View(context).apply { setBackgroundColor(Suru.ORANGE) }, FrameLayout.LayoutParams(MATCH, dp(2f), Gravity.BOTTOM))
            tabs.addView(cell, LayoutParams(0, MATCH, 1f))
        }
        body.removeAllViews()
        body.setPadding(0, dp(14f), 0, dp(6f))
        when (i) {
            0 -> timePage()
            1 -> networkPage()
            2 -> soundPage()
            3 -> batteryPage()
            else -> shellPage()
        }
        body.addView(View(context), LayoutParams(MATCH, 0, 1f))
        body.addView(pillButton("System settings") { cb.system(Intent(Settings.ACTION_SETTINGS)) }, LayoutParams(MATCH, dp(44f)))
    }

    private fun pillButton(label: String, onClick: () -> Unit): TextView =
        tv(context, label, 14f, Suru.TEXT, Suru.medium).apply {
            gravity = Gravity.CENTER
            background = Suru.round(Suru.CARD, dpf(10f))
            setOnClickListener { onClick() }
        }

    private fun buttons(items: List<Pair<String, Intent>>) {
        items.chunked(2).forEach { pair ->
            val r = LinearLayout(context).apply { orientation = HORIZONTAL }
            pair.forEachIndexed { k, (label, intent) ->
                r.addView(pillButton(label) { cb.system(intent) }, LayoutParams(0, dp(44f), 1f).apply {
                    if (k == 1) leftMargin = dp(8f)
                })
            }
            body.addView(r, LayoutParams(MATCH, WRAP).apply { topMargin = dp(8f) })
        }
    }

    private fun timePage() {
        val big = TextClock(context).apply {
            format12Hour = "h:mm a"; format24Hour = "HH:mm"
            setTextColor(Suru.TEXT); setTextSize(TypedValue.COMPLEX_UNIT_SP, 54f); typeface = Suru.light
            includeFontPadding = false
        }
        val date = TextClock(context).apply {
            format12Hour = "EEEE, d MMMM"; format24Hour = "EEEE, d MMMM"
            setTextColor(Suru.SUBTEXT); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); typeface = Suru.regular
            includeFontPadding = false
        }
        body.addView(big, LayoutParams(WRAP, WRAP))
        body.addView(date, LayoutParams(WRAP, WRAP).apply { topMargin = dp(6f) })
        body.addView(View(context), LayoutParams(MATCH, dp(10f)))
        buttons(listOf(
            "Clock" to Intent(AlarmClock.ACTION_SHOW_ALARMS),
            "Calendar" to Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
        ))
    }

    private fun networkPage() {
        body.addView(tv(context, status.netLabel(), 18f), LayoutParams(WRAP, WRAP))
        body.addView(View(context), LayoutParams(MATCH, dp(10f)))
        buttons(listOf(
            "Wi-Fi" to Intent(Settings.ACTION_WIFI_SETTINGS),
            "Mobile network" to Intent(Settings.ACTION_WIRELESS_SETTINGS),
            "Bluetooth" to Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
            "Airplane mode" to Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
        ))
    }

    private fun volumeRow(title: String, stream: Int) {
        body.addView(tv(context, title, 14f, Suru.SUBTEXT), LayoutParams(WRAP, WRAP).apply { topMargin = dp(8f) })
        val bar = SeekBar(context).apply {
            this.max = audio.getStreamMaxVolume(stream)
            this.progress = audio.getStreamVolume(stream)
            progressTintList = ColorStateList.valueOf(Suru.ORANGE)
            thumbTintList = ColorStateList.valueOf(Suru.ORANGE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) try { audio.setStreamVolume(stream, p, 0) } catch (_: SecurityException) {}
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        body.addView(bar, LayoutParams(MATCH, dp(40f)))
    }

    private fun soundPage() {
        volumeRow("Media volume", AudioManager.STREAM_MUSIC)
        volumeRow("Ringer volume", AudioManager.STREAM_RING)
        body.addView(View(context), LayoutParams(MATCH, dp(8f)))
        buttons(listOf("Sound settings" to Intent(Settings.ACTION_SOUND_SETTINGS)))
    }

    private fun batteryPage() {
        body.addView(tv(context, "${status.level}%", 54f, Suru.TEXT, Suru.light), LayoutParams(WRAP, WRAP))
        body.addView(tv(context, if (status.charging) "Charging" else "On battery", 16f, Suru.SUBTEXT), LayoutParams(WRAP, WRAP).apply { topMargin = dp(6f) })
        body.addView(View(context), LayoutParams(MATCH, dp(10f)))
        buttons(listOf("Battery usage" to Intent(Intent.ACTION_POWER_USAGE_SUMMARY), "Battery saver" to Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)))
    }

    private fun statusRow(label: String, on: Boolean, onText: String, offText: String, action: () -> Unit) {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(tv(context, label, 14f), LayoutParams(0, WRAP, 1f))
        val b = tv(context, if (on) onText else offText, 13f, if (on) Suru.GREEN else Suru.TEXT, Suru.medium).apply {
            gravity = Gravity.CENTER
            background = Suru.round(if (on) 0x2238B44A else Suru.CARD, dpf(8f))
            setPadding(dp(14f), 0, dp(14f), 0)
            setOnClickListener { action() }
        }
        row.addView(b, LayoutParams(WRAP, dp(32f)))
        body.addView(row, LayoutParams(MATCH, dp(36f)))
    }

    /** Permissions and switches for the features that go beyond a normal home screen. */
    private fun shellPage() {
        val c = context
        val pkg = c.packageName
        statusRow("Home app", Apps.isDefaultHome(c), "On", "Set") { cb.system(Intent(Settings.ACTION_HOME_SETTINGS)) }
        statusRow("Draw over apps", Settings.canDrawOverlays(c), "On", "Allow") {
            cb.system(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$pkg")))
        }
        statusRow("Usage access (open apps)", Running.hasUsageAccess(c), "On", "Allow") {
            cb.system(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        statusRow("Accessibility (top bar, lock)", Running.accessibilityOn(c), "On", "Enable") {
            cb.system(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        statusRow("Aubergine navigation bar", Prefs.navbar(c), "On", "Off") {
            Prefs.setNavbar(c, !Prefs.navbar(c)); RecentsService.applyPrefs(); select(page)
        }
        statusRow("Cover system status bar", Prefs.cover(c), "On", "Off") {
            Prefs.setCover(c, !Prefs.cover(c)); RecentsService.applyPrefs(); select(page)
        }
        statusRow("Edge swipes over apps", Prefs.edges(c), "On", "Off") {
            Prefs.setEdges(c, !Prefs.edges(c)); OverlayService.sync(c); select(page)
        }
        statusRow("Lock screen", Prefs.lock(c), "On", "Off") {
            Prefs.setLock(c, !Prefs.lock(c)); OverlayService.sync(c); select(page)
        }
    }
}
