package dev.magnusv.venuslocal.core.data

import android.content.Context
import androidx.core.content.edit
import dev.magnusv.venuslocal.core.device.driver.DeviceStorage

/** Driver cache backed by SharedPreferences: a handful of small values per device. */
class PreferencesDeviceStorage(context: Context) : DeviceStorage {
    private val prefs = context.getSharedPreferences("device-cache", Context.MODE_PRIVATE)

    override fun get(deviceId: String, key: String): String? = prefs.getString("$deviceId/$key", null)

    override fun put(deviceId: String, key: String, value: String?) = prefs.edit {
        if (value == null) remove("$deviceId/$key") else putString("$deviceId/$key", value)
    }

    override fun clear(deviceId: String) = prefs.edit {
        prefs.all.keys.filter { it.startsWith("$deviceId/") }.forEach(::remove)
    }
}
