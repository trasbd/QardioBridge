package com.trasbd.qardiobridge.ble

import java.util.UUID

// The Bluetooth IDs the cuff uses. They were at the top of QardioViewModel before; the values are
// the same.
object CuffUuids {
    // Standard "Device Information" service: who made the cuff and which model it is.
    val DEVICE_INFO_SERVICE: UUID = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
    val MANUFACTURER: UUID = UUID.fromString("00002a29-0000-1000-8000-00805f9b34fb")
    val MODEL: UUID = UUID.fromString("00002a24-0000-1000-8000-00805f9b34fb")

    // Standard battery service. BATTERY_LEVEL is a single byte.
    val BATTERY_SERVICE: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    val BATTERY_LEVEL: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")

    // Standard blood pressure service. The cuff sends its readings through MEASUREMENT.
    val BLOOD_PRESSURE_SERVICE: UUID = UUID.fromString("00001810-0000-1000-8000-00805f9b34fb")
    val MEASUREMENT: UUID = UUID.fromString("00002a35-0000-1000-8000-00805f9b34fb")

    // The switch on MEASUREMENT that asks the cuff to send readings ("CCCD" in the Bluetooth docs).
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // Made by Qardio, not a Bluetooth standard. Commands to the cuff are written here.
    val CONTROL: UUID = UUID.fromString("583cb5b3-875d-40ed-9098-c39eb0c1983d")
}
