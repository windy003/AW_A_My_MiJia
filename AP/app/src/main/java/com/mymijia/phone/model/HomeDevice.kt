package com.mymijia.phone.model

import kotlinx.serialization.Serializable
import miwu.miot.model.miot.MiotDevice

/** A device together with the home it belongs to. */
@Serializable
data class HomeDevice(
    val homeId: Long,
    val ownerUid: Long,
    val homeName: String,
    val device: MiotDevice,
)
