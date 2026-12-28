package com.biketrackd.app.cycling

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists tire circumference, stale-zero timeout, last BLE sensor,
 * and per-bike drivetrain (front chainrings + rear cassette cogs).
 */
object CyclingPreferences {
    private const val PREFS_NAME = "oyolami_cycling_prefs"
    private const val KEY_WHEEL_CIRC_MM = "wheel_circumference_mm"
    private const val KEY_STALE_ZERO_SEC = "stale_zero_seconds"
    private const val KEY_LAST_DEVICE_ADDR = "last_ble_address"
    private const val KEY_LAST_DEVICE_NAME = "last_ble_name"
    private const val KEY_DRIVETRAIN_PREFIX = "drivetrain_bike_"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getWheelCircumferenceMm(context: Context): Int =
        prefs(context).getInt(KEY_WHEEL_CIRC_MM, 2136).coerceIn(300, 3500)

    fun setWheelCircumferenceMm(context: Context, mm: Int) {
        prefs(context).edit().putInt(KEY_WHEEL_CIRC_MM, mm.coerceIn(300, 3500)).apply()
    }

    fun getStaleZeroSeconds(context: Context): Int =
        prefs(context).getInt(KEY_STALE_ZERO_SEC, 3).coerceIn(1, 10)

    fun setStaleZeroSeconds(context: Context, seconds: Int) {
        prefs(context).edit().putInt(KEY_STALE_ZERO_SEC, seconds.coerceIn(1, 10)).apply()
    }

    fun getLastDeviceAddress(context: Context): String? =
        prefs(context).getString(KEY_LAST_DEVICE_ADDR, null)

    fun getLastDeviceName(context: Context): String? =
        prefs(context).getString(KEY_LAST_DEVICE_NAME, null)

    fun setLastDevice(context: Context, address: String?, name: String?) {
        prefs(context).edit()
            .putString(KEY_LAST_DEVICE_ADDR, address)
            .putString(KEY_LAST_DEVICE_NAME, name)
            .apply()
    }

    fun getDrivetrain(context: Context, bikeId: Long?): DrivetrainConfig {
        val key = "$KEY_DRIVETRAIN_PREFIX${bikeId ?: "default"}"
        val raw = prefs(context).getString(key, null)
            ?: return DRIVETRAIN_PRESETS.first()
        val parts = raw.split("|")
        if (parts.size < 3) return DRIVETRAIN_PRESETS.first()
        val name = parts[0]
        val front = parseTeethInput(parts[1])
        val rear = parseTeethInput(parts[2])
        return normalizeDrivetrain(DrivetrainConfig(name, front, rear))
    }

    fun setDrivetrain(context: Context, bikeId: Long?, config: DrivetrainConfig) {
        val norm = normalizeDrivetrain(config)
        val encoded = "${norm.name}|${norm.frontTeeth.joinToString(",")}|${norm.rearTeeth.joinToString(",")}"
        val key = "$KEY_DRIVETRAIN_PREFIX${bikeId ?: "default"}"
        prefs(context).edit().putString(key, encoded).apply()
    }
}
