package com.ayesha.geopresence.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** One beacon packet heard by this phone. */
class BleSighting(
    val rssi: Int,                  // signal strength in dBm (closer to 0 = stronger)
    val payload: ByteArray?,
    val timeMillis: Long
)

object BleScanner {

    /** Emits every GeoPresence beacon packet while collected. Stops scanning when cancelled. */
    @SuppressLint("MissingPermission")
    fun sightings(context: Context): Flow<BleSighting> = callbackFlow {
        val adapter = context.applicationContext
            .getSystemService(BluetoothManager::class.java)?.adapter
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            close(IllegalStateException("Bluetooth is off, or this phone has no Bluetooth scanner."))
            return@callbackFlow
        }

        fun ScanResult.toSighting() = BleSighting(
            rssi = rssi,
            payload = scanRecord?.getManufacturerSpecificData(BleConstants.COMPANY_ID),
            timeMillis = System.currentTimeMillis()
        )

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                trySend(result.toSighting())
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { trySend(it.toSighting()) }
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException(describe(errorCode)))
            }
        }

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(BleConstants.SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {
            scanner.startScan(listOf(filter), settings, callback)
        } catch (e: Exception) {
            close(e)
        }

        awaitClose { runCatching { scanner.stopScan(callback) } }
    }

    private fun describe(code: Int): String = when (code) {
        ScanCallback.SCAN_FAILED_ALREADY_STARTED -> "A scan is already running."
        ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED ->
            "Bluetooth could not register this app. Turn Bluetooth off and on."
        ScanCallback.SCAN_FAILED_INTERNAL_ERROR -> "Bluetooth reported an internal error."
        ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED -> "This phone does not support this kind of scan."
        ScanCallback.SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES -> "The phone ran out of Bluetooth scan resources."
        6 -> "Scanning was restarted too often. Wait 30 seconds and try again."
        else -> "Scan failed (error $code)."
    }
}