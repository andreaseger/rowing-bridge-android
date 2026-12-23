package io.a6.rowingbridge.rower

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import java.io.IOException

/** Finds rowers over Bluetooth LE. The UI makes sure of the permissions first. */
@SuppressLint("MissingPermission")
class BluetoothFinder(
    private val context: Context,
) : RowerFinder {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter

    val isEnabled get() = adapter?.isEnabled == true

    override fun scan() =
        callbackFlow {
            val scanner = adapter?.bluetoothLeScanner ?: throw IOException("Bluetooth is off")
            val callback =
                object : ScanCallback() {
                    override fun onScanResult(
                        callbackType: Int,
                        result: ScanResult,
                    ) {
                        toRower(result)?.let(::trySend)
                    }

                    override fun onScanFailed(errorCode: Int) {
                        close(IOException("Bluetooth search failed (code $errorCode)"))
                    }
                }
            // No filters: they can't match a name prefix, and SmartRow is only recognisable by name.
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            scanner.startScan(null, settings, callback)
            awaitClose { if (isEnabled) scanner.stopScan(callback) }
        }

    private fun toRower(result: ScanResult): FoundRower? {
        val record = result.scanRecord ?: return null
        val name = record.deviceName ?: result.device.name
        val isFtms = record.serviceUuids.orEmpty().contains(ParcelUuid(Ftms.SERVICE))
        val isSmartRow = name?.startsWith("SmartRow") == true
        if (!isSmartRow && !isFtms) return null
        return FoundRower(
            address = result.device.address,
            name = name ?: "Rower",
            kind = if (isSmartRow) "SmartRow" else "Bluetooth fitness machine",
            connect = { patient -> GattLink(context, result.device).apply { connect(patient) } },
        )
    }
}
