package com.neitl.launcher.provider

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import com.neitl.launcher.data.SystemSnapshot

class SystemStatusProvider(private val context: Context) {

    fun readSnapshot(): SystemSnapshot {
        // Battery (sticky broadcast, zero wakeups)
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = tempTenths / 10f

        // RAM
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val gb = 1024f * 1024f * 1024f
        val ramTotal = memInfo.totalMem / gb
        val ramUsed = (memInfo.totalMem - memInfo.availMem) / gb

        // Internal storage
        val stat = StatFs(Environment.getDataDirectory().path)
        val storageTotal = stat.totalBytes / gb
        val storageFree = stat.availableBytes / gb

        // Network
        val networkLabel = readNetworkLabel()

        return SystemSnapshot(
            batteryPercent = pct,
            isCharging = charging,
            batteryTempC = tempC,
            ramUsedGb = ramUsed,
            ramTotalGb = ramTotal,
            storageFreeGb = storageFree,
            storageTotalGb = storageTotal,
            networkLabel = networkLabel
        )
    }

    private fun readNetworkLabel(): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "OFFLINE"
        val active = cm.activeNetwork ?: return "OFFLINE"
        val caps = cm.getNetworkCapabilities(active) ?: return "OFFLINE"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WI-FI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "LTE/4G"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETH"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "NET"
        }
    }
}
