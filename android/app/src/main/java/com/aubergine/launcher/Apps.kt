package com.aubergine.launcher

import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import android.view.View

class AppEntry(val pkg: String, val cls: String, val label: String, val icon: Drawable) {
    val component: ComponentName get() = ComponentName(pkg, cls)
}

object Apps {
    /** Every launchable app except this one, sorted by label. Call off the main thread. */
    fun load(ctx: Context): List<AppEntry> {
        val pm = ctx.packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(query, 0)
            .filter { it.activityInfo.packageName != ctx.packageName }
            .map {
                AppEntry(
                    it.activityInfo.packageName,
                    it.activityInfo.name,
                    it.loadLabel(pm).toString(),
                    it.loadIcon(pm)
                )
            }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }

    fun launch(ctx: Context, e: AppEntry, from: View?) {
        val i = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(e.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            val opts = if (from != null && from.width > 0)
                ActivityOptions.makeScaleUpAnimation(from, 0, 0, from.width, from.height).toBundle()
            else null
            ctx.startActivity(i, opts)
            Native.recordLaunch(e.pkg)
        } catch (_: Exception) {
            // App was uninstalled or is disabled; the package receiver will refresh the lists.
        }
    }

    /** Packages of sensible default apps (phone, messages, browser, camera, ...) to pin on first run. */
    fun defaultPackages(ctx: Context): List<String> {
        val pm = ctx.packageManager
        fun pkgOf(i: Intent): String? =
            try { pm.resolveActivity(i, 0)?.activityInfo?.packageName } catch (_: Exception) { null }
        fun cat(c: String) = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, c)
        val picks = listOf(
            pkgOf(Intent(Intent.ACTION_DIAL)),
            pkgOf(cat(Intent.CATEGORY_APP_MESSAGING)),
            pkgOf(cat(Intent.CATEGORY_APP_BROWSER)),
            pkgOf(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)),
            pkgOf(cat(Intent.CATEGORY_APP_GALLERY)),
            pkgOf(cat(Intent.CATEGORY_APP_EMAIL)),
            pkgOf(Intent(Settings.ACTION_SETTINGS))
        )
        return picks.filterNotNull().distinct()
    }

    /**
     * Close an app: kills its background processes (Android will not let a launcher kill the app
     * that is currently on screen) and remembers when, so it leaves the open list until reopened.
     */
    fun close(ctx: Context, pkg: String) {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        fun kill() { try { am.killBackgroundProcesses(pkg) } catch (_: Exception) {} }
        kill()
        Native.dismiss(pkg, System.currentTimeMillis())
        // Android only lets us kill apps that are in the background. If the app is the one on screen
        // (the spread is drawn over it), go Home first, then kill it once it has moved to the background.
        val acc = RecentsService.instance
        if (acc != null && Prefs.forceStop(ctx)) {
            // The Settings page's own "Force stop" works even on the app in front and on apps with services.
            acc.forceStop(pkg)
            OverlayService.instance?.overlayClosed()
            return
        }
        val onScreen = !OverlayService.isHomeVisible() && (acc == null || acc.foreground == pkg)
        if (onScreen) {
            if (acc != null) acc.goHome()
            else try {
                ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setClass(ctx, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
            OverlayService.instance?.overlayClosed()
        }
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        for (d in longArrayOf(500, 1500, 4000)) h.postDelayed({ kill() }, d)
    }

    fun isDefaultHome(ctx: Context): Boolean {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val ri = ctx.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)
        return ri?.activityInfo?.packageName == ctx.packageName
    }

    fun appInfoIntent(pkg: String): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))

    fun uninstallIntent(pkg: String): Intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))
}
