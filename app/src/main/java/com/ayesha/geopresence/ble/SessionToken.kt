package com.ayesha.geopresence.ble

import java.security.SecureRandom

/**
 * The rotating secret of one attendance session.
 *
 * The token is 6 random bytes (the size of the BLE payload). It travels over Bluetooth as raw
 * bytes and over the network as 12 lowercase hex characters. It is never shown on any screen.
 */
object SessionToken {
    /** How long the attendance window stays open after the teacher taps Start. */
    const val WINDOW_MINUTES = 10

    /** The token changes this often. The previous token stays valid for one more round. */
    const val ROTATE_SECONDS = 30

    private val random = SecureRandom()

    fun newPayload(): ByteArray =
        ByteArray(BleConstants.PAYLOAD_BYTES).also { random.nextBytes(it) }

    fun toHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}