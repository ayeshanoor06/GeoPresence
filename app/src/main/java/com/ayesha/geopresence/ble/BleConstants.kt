package com.ayesha.geopresence.ble

import java.util.UUID

object BleConstants {
    /** Identifies GeoPresence class-attendance beacons. Phones ignore every other Bluetooth device. */
    val SERVICE_UUID: UUID = UUID.fromString("7f3a5c10-8e2b-4d6a-9c41-6b0e2f5a1d90")

    /** 0xFFFF is the Bluetooth company id reserved for tests and private use. */
    const val COMPANY_ID = 0xFFFF

    /** Payload bytes inside one legacy BLE packet (what is left after the 128-bit service UUID). */
    const val PAYLOAD_BYTES = 6
}