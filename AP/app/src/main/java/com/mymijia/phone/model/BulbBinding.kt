package com.mymijia.phone.model

import kotlinx.serialization.Serializable
import miwu.miot.model.miot.MiotDevice

/**
 * The bulb controlled by the quick settings tile, plus the MIoT property
 * used for its on/off switch (service id / property id).
 */
@Serializable
data class BulbBinding(
    val device: MiotDevice,
    val homeId: Long = 0,
    val ownerUid: Long = 0,
    val homeName: String = "",
    val siid: Int = 2,
    val piid: Int = 1,
    val specResolved: Boolean = false,
    val lastOn: Boolean? = null,
    val lastSyncAt: Long = 0,
    /** When [lastOn] was last written by us; used to ignore stale reads while the device applies it. */
    val lastSetAt: Long = 0,
) {
    val name: String get() = device.name
}
