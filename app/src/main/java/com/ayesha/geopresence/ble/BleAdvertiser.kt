package com.ayesha.geopresence.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.ParcelUuid
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Broadcasts a non-connectable beacon: our service UUID plus a small payload. */
class BleAdvertiser(context: Context) {

    private val adapter: BluetoothAdapter? =
        context.applicationContext.getSystemService(BluetoothManager::class.java)?.adapter

    private var callback: AdvertiseCallback? = null

    /** Starts (or replaces) the broadcast. Returns once Android confirms or rejects it. */
    @SuppressLint("MissingPermission")
    suspend fun start(payload: ByteArray, txPowerLevel: Int): Result<Unit> =
        suspendCancellableCoroutine { cont ->
            val advertiser = adapter?.bluetoothLeAdvertiser
            if (advertiser == null) {
                cont.resume(
                    Result.failure(
                        IllegalStateException("Bluetooth is off, or this phone cannot broadcast.")
                    )
                )
                return@suspendCancellableCoroutine
            }
            stop()

            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(txPowerLevel)
                .setConnectable(false)
                .setTimeout(0)
                .build()

            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .setIncludeTxPowerLevel(false)
                .addServiceUuid(ParcelUuid(BleConstants.SERVICE_UUID))
                .addManufacturerData(BleConstants.COMPANY_ID, payload)
                .build()

            val cb = object : AdvertiseCallback() {
                override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                    if (cont.isActive) cont.resume(Result.success(Unit))
                }

                override fun onStartFailure(errorCode: Int) {
                    if (cont.isActive) {
                        cont.resume(Result.failure(IllegalStateException(describe(errorCode))))
                    }
                }
            }
            callback = cb

            try {
                advertiser.startAdvertising(settings, data, cb)
            } catch (e: Exception) {
                if (cont.isActive) cont.resume(Result.failure(e))
            }
            cont.invokeOnCancellation { stop() }
        }

    @SuppressLint("MissingPermission")
    fun stop() {
        val cb = callback ?: return
        runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(cb) }
        callback = null
    }

    private fun describe(code: Int): String = when (code) {
        AdvertiseCallback.ADVERTISE_FAILED_DATA_TOO_LARGE ->
            "The packet is too large for this phone (data too large)."
        AdvertiseCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS ->
            "Too many Bluetooth broadcasts are running on this phone."
        AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED -> "Already broadcasting."
        AdvertiseCallback.ADVERTISE_FAILED_INTERNAL_ERROR ->
            "Bluetooth reported an internal error. Turn Bluetooth off and on, then try again."
        AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED ->
            "This phone does not support Bluetooth broadcasting (feature unsupported)."
        else -> "Broadcast failed (error $code)."
    }
}