package com.aubergine.launcher

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowInsets
import android.view.WindowManager
import android.window.OnBackInvokedDispatcher

/** The home screen. Registered as a HOME activity so Android lets the user pick it as their launcher. */
class HomeActivity : Activity(), ShellHost {
    private lateinit var shell: ShellView
    private var setup: SetupView? = null

    private val packages = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = loadApps()
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Native.init(filesDir.absolutePath)
        // A new id after every reboot: apps are no longer open, so the open list starts empty again.
        Native.syncBoot(Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0).toString())
        window.setBackgroundDrawable(ColorDrawable(Suru.AUBERGINE))
        window.statusBarColor = 0
        window.navigationBarColor = 0
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)

        shell = ShellView(this, this)
        setContentView(shell)
        shell.setOnApplyWindowInsetsListener { _, ins ->
            // Only a camera cutout counts at the top. The system status bar is hidden, and ignoring
            // it stops our own bar from jumping when it flashes in for a moment.
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                top = ins.getInsets(WindowInsets.Type.displayCutout()).top
                bottom = ins.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.ime()).bottom
            } else {
                top = if (Build.VERSION.SDK_INT >= 28) (ins.displayCutout?.safeInsetTop ?: 0) else 0
                bottom = ins.systemWindowInsetBottom
            }
            shell.setInsets(top, bottom)
            // Swiping from the very top edge makes Android flash its own status bar over ours. If one of
            // our panels is open by then, put it away again.
            if (Build.VERSION.SDK_INT >= 30 && ins.isVisible(WindowInsets.Type.statusBars())) {
                shell.postDelayed({ if (shell.isAnythingOpen()) window.goImmersive() }, 600)
            }
            ins
        }
        window.goImmersive()
        window.decorView.post { window.goImmersive() }

        val f = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(packages, f, Context.RECEIVER_EXPORTED)
        else registerReceiver(packages, f)

        if (Build.VERSION.SDK_INT >= 33) {
            // Android 16 no longer calls onBackPressed() for apps targeting it, so use the dispatcher.
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                if (setup == null) shell.handleBack()
            }
        }
        loadApps()
        OverlayService.sync(this)
        if (!Prefs.setupDone(this)) showSetup()
    }

    private fun showSetup() {
        if (setup != null) return
        val v = SetupView(this, this) { finishSetup() }
        setup = v
        addContentView(v, android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun finishSetup() {
        Prefs.setSetupDone(this, true)
        setup?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        setup = null
        OverlayService.sync(this)
        RecentsService.applyPrefs()
    }

    private fun loadApps() {
        Thread {
            val list = Apps.load(this)
            runOnUiThread { if (!isDestroyed) shell.setApps(list) }
        }.start()
    }

    override fun onStart() { super.onStart(); shell.status.start() }
    override fun onStop() { super.onStop(); shell.status.stop() }

    override fun onResume() {
        super.onResume()
        Pending.home = java.lang.ref.WeakReference(shell)
        OverlayService.setHomeVisible(true)
        OverlayService.sync(this) // picks up permissions granted while we were away
        setup?.refresh()
        shell.refreshBanner()
        shell.refreshLists()
        shell.refreshPanel()
        if (Pending.spread) {
            Pending.spread = false
            shell.openSpread()
        }
    }

    override fun onPause() {
        OverlayService.setHomeVisible(false)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.goImmersive()
    }

    /** Pressing Home while already on the home screen puts everything away. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN) shell.closeAll()
    }

    @Deprecated("Used below Android 13; newer versions go through the back dispatcher.")
    override fun onBackPressed() {
        if (setup != null) return
        shell.handleBack() // a launcher never exits
    }

    override fun onDestroy() {
        try { unregisterReceiver(packages) } catch (_: Exception) {}
        super.onDestroy()
    }

    @Deprecated("Result only triggers a banner refresh.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        shell.refreshBanner()
    }

    // ShellHost
    override fun startIntent(intent: Intent) = startActivity(intent)

    override fun isDefaultHome(): Boolean = Apps.isDefaultHome(this)

    override fun goHome() { shell.closeAll() }

    override fun overlayClosed() {}

    override fun requestHomeRole() {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 1)
                return
            }
        }
        try { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
        catch (_: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }
}
