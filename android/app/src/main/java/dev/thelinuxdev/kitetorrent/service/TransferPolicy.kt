package dev.thelinuxdev.kitetorrent.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import dev.thelinuxdev.kitetorrent.data.KiteSettings

enum class Block(val label: String, val message: String) {
    OFFLINE("Waiting for network", "You're offline. Downloads start when a connection is back."),
    VPN("Waiting for VPN", "VPN required. Downloads start when your VPN connects."),
    WIFI("Waiting for Wi-Fi", "Wi-Fi only is on. Downloads start on an unmetered connection, or turn it off in Settings."),
    BATTERY("Waiting for charge", "Battery is at 15% or lower. Downloads start when you plug in.")
}

object TransferPolicy {
    fun check(context: Context, settings: KiteSettings): Block? {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return Block.OFFLINE
        if (settings.requireVpn && vpnNetwork(context) == null) return Block.VPN
        if (settings.wifiOnly && !isUnmetered(caps)) return Block.WIFI
        if (settings.pauseOnLowBattery && isBatteryLow(context)) return Block.BATTERY
        return null
    }

    /** The VPN carrying this app's traffic, if any. */
    fun vpnNetwork(context: Context): Network? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val network = cm.activeNetwork ?: return null
        return network.takeIf { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
    }

    private fun isUnmetered(caps: NetworkCapabilities): Boolean =
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED))

    private fun isBatteryLow(context: Context): Boolean {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        if (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL) return false
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return level >= 0 && scale > 0 && level * 100 / scale <= 15
    }
}
