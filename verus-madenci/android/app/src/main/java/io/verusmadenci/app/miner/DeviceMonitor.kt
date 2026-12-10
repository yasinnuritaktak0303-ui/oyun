package io.verusmadenci.app.miner

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager

data class DeviceStatus(
    /** Batarya sıcaklığı °C, cihaz bildirmiyorsa NaN. */
    val batteryTempC: Double,
    val batteryLevel: Int,
    val charging: Boolean,
    /** PowerManager.THERMAL_STATUS_* (0..6), API < 29 ise -1. */
    val thermalStatus: Int,
) {
    val thermalName: String get() = thermalStatusName(thermalStatus)

    companion object {
        fun thermalStatusName(s: Int): String = when (s) {
            0 -> "NONE"
            1 -> "LIGHT"
            2 -> "MODERATE"
            3 -> "SEVERE"
            4 -> "CRITICAL"
            5 -> "EMERGENCY"
            6 -> "SHUTDOWN"
            else -> "UNSUPPORTED"
        }
        const val THERMAL_SEVERE = 3
    }
}

class DeviceMonitor(private val ctx: Context) {
    private val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager

    fun read(): DeviceStatus {
        // ACTION_BATTERY_CHANGED yapışkan (sticky) bir yayındır; alıcı olmadan son değeri döndürür.
        val i: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val rawTemp = i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val temp = if (rawTemp == Int.MIN_VALUE) Double.NaN else rawTemp / 10.0
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val plugged = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = plugged || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) pm.currentThermalStatus else -1
        return DeviceStatus(temp, pct, charging, thermal)
    }
}
