package com.aubergine.launcher

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.provider.Settings

/** Small on/off switches stored in SharedPreferences. */
object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("shell", Context.MODE_PRIVATE)

    /** Edge swipes that work over other apps (needs "draw over other apps"). */
    fun edges(c: Context): Boolean = sp(c).getBoolean("edges", true)
    fun setEdges(c: Context, v: Boolean) = sp(c).edit().putBoolean("edges", v).apply()

    /** Aubergine top bar drawn above the system status bar (needs the accessibility service). */
    fun cover(c: Context): Boolean = sp(c).getBoolean("cover", true)
    fun setCover(c: Context, v: Boolean) = sp(c).edit().putBoolean("cover", v).apply()

    /** "package|class" of the system Recents screen, learned from the Shell tab. Empty until learned. */
    fun recentsSig(c: Context): String = sp(c).getString("recents_sig", "") ?: ""
    fun setRecentsSig(c: Context, v: String) = sp(c).edit().putString("recents_sig", v).apply()

    /** Close apps for real by opening their Settings page and tapping "Force stop" (needs the accessibility service). */
    fun forceStop(c: Context): Boolean = sp(c).getBoolean("force_stop", true)
    fun setForceStop(c: Context, v: Boolean) = sp(c).edit().putBoolean("force_stop", v).apply()

    /** The first-run permission screen has been shown. */
    fun setupDone(c: Context): Boolean = sp(c).getBoolean("setup_done", false)
    fun setSetupDone(c: Context, v: Boolean) = sp(c).edit().putBoolean("setup_done", v).apply()

    /** Aubergine lock screen shown over the system one each time the screen turns off. */
    fun lock(c: Context): Boolean = sp(c).getBoolean("lock", false)
    fun setLock(c: Context, v: Boolean) = sp(c).edit().putBoolean("lock", v).apply()
}

/**
 * Which apps count as "open". Android gives launchers no list of running apps, so this is the
 * closest honest answer:
 *  - With Usage access: apps that came to the front since the phone last booted and have not
 *    been closed from the spread since.
 *  - Without it: apps opened from this launcher since the phone last booted.
 * An app the system quietly freed for memory can still be listed until it is closed here.
 */
object Running {
    fun hasUsageAccess(c: Context): Boolean = try {
        val ops = c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        ops.checkOpNoThrow("android:get_usage_stats", Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) { false }

    /** Package ids, most recently used first. */
    fun open(c: Context): List<String> {
        if (!hasUsageAccess(c)) return Native.recents().lines2()
        return try {
            val usm = c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val boot = now - SystemClock.elapsedRealtime()
            val events = usm.queryEvents(boot, now)
            val ev = UsageEvents.Event()
            val last = HashMap<String, Long>()
            while (events.hasNextEvent()) {
                events.getNextEvent(ev)
                // 1 = ACTIVITY_RESUMED (MOVE_TO_FOREGROUND before Android 10): the app came to the front.
                if (ev.eventType == 1) last[ev.packageName] = ev.timeStamp
            }
            last.entries
                .filter { it.key != c.packageName && it.value > Native.dismissedAt(it.key) }
                .sortedByDescending { it.value }
                .map { it.key }
        } catch (_: Exception) { Native.recents().lines2() }
    }

    fun accessibilityOn(c: Context): Boolean {
        val s = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.contains(c.packageName + "/")
    }
}
