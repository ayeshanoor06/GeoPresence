package com.ayesha.geopresence.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

data class PhoneBleInfo(
    val model: String,
    val androidVersion: String,
    val hasBle: Boolean,
    val bluetoothOn: Boolean,
    val canAdvertise: Boolean?        // null = unknown (Bluetooth is off)
)

object BlePhoneInfo {

    @SuppressLint("MissingPermission")
    fun read(context: Context): PhoneBleInfo {
        val hasBle = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter

        val on = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
        val canAdvertise: Boolean? = if (!on) null else runCatching {
            adapter?.isMultipleAdvertisementSupported == true && adapter.bluetoothLeAdvertiser != null
        }.getOrDefault(false)

        return PhoneBleInfo(
            model = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            hasBle = hasBle,
            bluetoothOn = on,
            canAdvertise = canAdvertise
        )
    }
}