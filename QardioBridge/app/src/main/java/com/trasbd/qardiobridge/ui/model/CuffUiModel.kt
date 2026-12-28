package com.trasbd.qardiobridge.ui.model

import com.trasbd.qardiobridge.ble.BloodPressureReading
import com.trasbd.qardiobridge.ble.CuffClient

/** Everything the cuff card shows, and what its buttons do. */
data class CuffUiModel(
    val state: CuffClient.State,
    val status: String,
    val reading: BloodPressureReading?,
    val saveStatus: String,
    val battery: Int?, // null until the cuff has reported it
    val onStart: () -> Unit,
    val onOpenLog: () -> Unit
)
