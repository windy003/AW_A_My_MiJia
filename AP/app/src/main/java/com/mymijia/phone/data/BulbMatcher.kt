package com.mymijia.phone.data

import com.mymijia.phone.model.HomeDevice

/** Picks the 融富府 bulb when the user has not chosen one yet. */
object BulbMatcher {

    private const val TARGET = "融富府"

    fun referencesTarget(device: HomeDevice): Boolean =
        device.device.name.contains(TARGET) || device.homeName.contains(TARGET)

    fun looksLikeLight(device: HomeDevice): Boolean {
        val text = "${device.device.name} ${device.device.model} ${device.device.specType.orEmpty()}"
            .lowercase()
        return text.contains("灯") || text.contains("light") ||
            text.contains("lamp") || text.contains("bulb")
    }

    fun score(device: HomeDevice): Int {
        var score = 0
        if (device.device.name.contains(TARGET)) score += 100
        if (device.homeName.contains(TARGET)) score += 40
        if (device.device.name.contains("灯")) score += 20
        if (looksLikeLight(device)) score += 15
        return score
    }

    /**
     * Keeps only the 融富府 bulb; every other device (e.g. 融富府客厅) is hidden
     * from the app. Prefers devices explicitly named 融富府灯泡, then other
     * lights whose name contains 融富府, then lights in a 融富府 home.
     */
    fun filterTarget(devices: List<HomeDevice>): List<HomeDevice> {
        val exactBulb = devices.filter {
            it.device.name.contains(TARGET) && it.device.name.contains("灯泡")
        }
        if (exactBulb.isNotEmpty()) return exactBulb
        val targetLights = devices.filter {
            it.device.name.contains(TARGET) && looksLikeLight(it)
        }
        if (targetLights.isNotEmpty()) return targetLights
        return devices.filter { it.homeName.contains(TARGET) && looksLikeLight(it) }
    }

    /** Returns the 融富府 bulb if the account has one; null when nothing matches. */
    fun pickDefault(devices: List<HomeDevice>): HomeDevice? =
        devices.filter(::referencesTarget)
            .maxByOrNull { score(it) + if (looksLikeLight(it)) 30 else 0 }

    fun sortForDisplay(devices: List<HomeDevice>): List<HomeDevice> =
        devices.sortedWith(
            compareByDescending<HomeDevice> { score(it) }
                .thenBy { it.homeName }
                .thenBy { it.device.name }
        )
}
