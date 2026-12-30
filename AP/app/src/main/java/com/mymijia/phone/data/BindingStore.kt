package com.mymijia.phone.data

import android.content.Context
import com.mymijia.phone.model.BulbBinding
import com.mymijia.phone.model.HomeDevice
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class DeviceCache(
    val userId: String,
    val devices: List<HomeDevice>,
)

/**
 * Stores the bulb bound to the tile (with its last known state) and the last
 * device list so the phone UI can render immediately on launch.
 */
class BindingStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("bulb", Context.MODE_PRIVATE)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun read(): BulbBinding? {
        val raw = prefs.getString(KEY_BINDING, null) ?: return null
        return runCatching { json.decodeFromString(BulbBinding.serializer(), raw) }
            .getOrElse {
                prefs.edit().remove(KEY_BINDING).apply()
                null
            }
    }

    fun write(binding: BulbBinding) {
        prefs.edit()
            .putString(KEY_BINDING, json.encodeToString(BulbBinding.serializer(), binding))
            .apply()
    }

    fun readDevices(userId: String): List<HomeDevice>? {
        val raw = prefs.getString(KEY_DEVICES, null) ?: return null
        return runCatching { json.decodeFromString(DeviceCache.serializer(), raw) }
            .getOrNull()
            ?.takeIf { it.userId == userId }
            ?.devices
    }

    fun writeDevices(userId: String, devices: List<HomeDevice>) {
        prefs.edit()
            .putString(
                KEY_DEVICES,
                json.encodeToString(DeviceCache.serializer(), DeviceCache(userId, devices)),
            )
            .apply()
    }

    fun clear() {
        prefs.edit().remove(KEY_BINDING).remove(KEY_DEVICES).apply()
    }

    private companion object {
        const val KEY_BINDING = "binding"
        const val KEY_DEVICES = "devices"
    }
}
