package com.aubergine.launcher

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** First-run screen that walks through every permission Aubergine can use. Shown once, then reachable from the Shell tab. */
class SetupView(private val act: Activity, private val host: ShellHost, private val onDone: () -> Unit) : FrameLayout(act) {
    private val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }

    init {
        setBackgroundColor(Suru.AUBERGINE)
        isClickable = true
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20f), dp(48f), dp(20f), dp(24f)) }
        col.addView(tv(act, "Welcome to Aubergine", 26f, Suru.TEXT, Suru.light))
        col.addView(tv(act, "Allow these so everything works. You can skip any of them and change them later in the Shell tab.", 14f, Suru.SUBTEXT).apply {
            setPadding(0, dp(8f), 0, dp(16f))
        })
        val sv = ScrollView(act)
        sv.addView(list)
        col.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val done = tv(act, "Continue", 16f, Suru.TEXT, Suru.medium).apply {
            gravity = Gravity.CENTER
            background = Suru.round(Suru.ORANGE, dpf(10f))
            setOnClickListener { onDone() }
        }
        col.addView(done, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)).apply { topMargin = dp(12f) })
        addView(col, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        refresh()
    }

    private fun row(title: String, why: String, on: Boolean, action: () -> Unit) {
        val r = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Suru.round(0x22FFFFFF, dpf(12f))
            setPadding(dp(14f), dp(10f), dp(10f), dp(10f))
        }
        val t = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        t.addView(tv(act, title, 15f, Suru.TEXT, Suru.medium))
        t.addView(tv(act, why, 12f, Suru.SUBTEXT).apply { setPadding(0, dp(3f), 0, 0) })
        r.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val b = tv(act, if (on) "On" else "Allow", 13f, if (on) Suru.GREEN else Suru.TEXT, Suru.medium).apply {
            gravity = Gravity.CENTER
            background = Suru.round(if (on) 0x2238B44A else Suru.ORANGE, dpf(8f))
            setPadding(dp(14f), 0, dp(14f), 0)
            setOnClickListener { if (!on) action() }
        }
        r.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34f)).apply { leftMargin = dp(8f) })
        list.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f) })
    }

    /** Rebuild the rows; called again whenever the user comes back from a settings screen. */
    fun refresh() {
        list.removeAllViews()
        val pkg = act.packageName
        row("Home app", "Make Aubergine your home screen.", host.isDefaultHome()) { host.requestHomeRole() }
        row("Draw over apps", "Panels, edge swipes, the top bar and recents over any app.", Settings.canDrawOverlays(act)) {
            host.startIntent(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$pkg")))
        }
        row("Accessibility", "Covers the system status bar, replaces Recents and draws the lock screen. Find Aubergine in the list and switch it on.", Running.accessibilityOn(act)) {
            host.startIntent(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        row("Usage access", "Lets the spread show only the apps that are actually open.", Running.hasUsageAccess(act)) {
            host.startIntent(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        if (Build.VERSION.SDK_INT >= 33) {
            row("Notifications", "Lets the quiet \"Aubergine is running\" notice appear.",
                act.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                act.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            }
        }
    }
}
