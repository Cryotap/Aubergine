package com.aubergine.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper

/** Live battery and connectivity state for the indicator bar, the panel and the home ring. */
class StatusMonitor(private val ctx: Context, private val onChange: () -> Unit) {
    companion object {
        const val NET_OFFLINE = 0
        const val NET_WIFI = 1
        const val NET_MOBILE = 2
        const val NET_OTHER = 3
    }

    var level = 100; private set
    var charging = false; private set
    var net = NET_OFFLINE; private set

    private val main = Handler(Looper.getMainLooper())
    private var started = false

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { if (i != null) readBattery(i); onChange() }
    }

    private val cm: ConnectivityManager? =
        ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refreshNet()
        override fun onLost(network: Network) = refreshNet()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refreshNet()
    }

    private fun readBattery(i: Intent) {
        val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (l >= 0 && s > 0) level = (l * 100) / s
        val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun refreshNet() {
        val n = try {
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            when {
                caps == null -> NET_OFFLINE
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NET_WIFI
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NET_MOBILE
                else -> NET_OTHER
            }
        } catch (_: Exception) { NET_OFFLINE }
        main.post { if (n != net) { net = n; onChange() } }
    }

    fun start() {
        if (started) return
        started = true
        val sticky = ctx.registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (sticky != null) readBattery(sticky)
        try { cm?.registerDefaultNetworkCallback(netCallback) } catch (_: Exception) {}
        refreshNet()
        onChange()
    }

    fun stop() {
        if (!started) return
        started = false
        try { ctx.unregisterReceiver(battery) } catch (_: Exception) {}
        try { cm?.unregisterNetworkCallback(netCallback) } catch (_: Exception) {}
    }

    fun netLabel(): String = when (net) {
        NET_WIFI -> "Connected to Wi-Fi"
        NET_MOBILE -> "Connected to mobile data"
        NET_OTHER -> "Connected"
        else -> "No connection"
    }
}
