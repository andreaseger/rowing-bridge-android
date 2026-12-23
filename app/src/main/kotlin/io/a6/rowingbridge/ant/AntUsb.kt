package io.a6.rowingbridge.ant

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException

enum class StickState { MISSING, NEEDS_PERMISSION, READY }

/** Keeps track of the ANT USB stick. */
class AntUsb(
    private val context: Context,
) {
    private val usb = context.getSystemService(UsbManager::class.java)
    private val state = MutableStateFlow(StickState.MISSING)
    val stick: StateFlow<StickState> = state.asStateFlow()

    init {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) = refresh()
            }
        val events =
            IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
                addAction(ACTION_PERMISSION)
            }
        context.registerReceiver(receiver, events, Context.RECEIVER_NOT_EXPORTED)
        refresh()
    }

    /** Also to be called when the app is opened: plugging in the stick can grant access without any event. */
    fun refresh() {
        val device = findStick()
        state.value =
            when {
                device == null -> StickState.MISSING
                usb.hasPermission(device) -> StickState.READY
                else -> StickState.NEEDS_PERMISSION
            }
    }

    fun requestPermission() {
        val device = findStick() ?: return
        val intent = Intent(ACTION_PERMISSION).setPackage(context.packageName)
        usb.requestPermission(device, PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE))
    }

    fun open(): AntLink {
        val device = findStick() ?: throw IOException("The ANT+ stick is gone")
        for (index in 0 until device.interfaceCount) {
            val candidate = device.getInterface(index)
            val endpoints =
                List(candidate.endpointCount, candidate::getEndpoint)
                    .filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
            val input = endpoints.find { it.direction == UsbConstants.USB_DIR_IN } ?: continue
            val output = endpoints.find { it.direction == UsbConstants.USB_DIR_OUT } ?: continue
            val connection = usb.openDevice(device) ?: throw IOException("Could not open the ANT+ stick")
            if (!connection.claimInterface(candidate, true)) {
                connection.close()
                throw IOException("Another app is using the ANT+ stick")
            }
            return UsbLink(connection, input, output)
        }
        throw IOException("This ANT+ stick is not supported")
    }

    private fun findStick(): UsbDevice? =
        usb.deviceList.values.find { it.vendorId == VENDOR_DYNASTREAM && it.productId in PRODUCTS }

    private class UsbLink(
        private val connection: UsbDeviceConnection,
        private val input: UsbEndpoint,
        private val output: UsbEndpoint,
    ) : AntLink {
        private val buffer = ByteArray(64)

        override suspend fun send(frame: ByteArray) =
            withContext(Dispatchers.IO) {
                if (connection.bulkTransfer(output, frame, frame.size, SEND_TIMEOUT_MS) < frame.size) {
                    throw IOException("The ANT+ stick does not respond")
                }
            }

        override suspend fun receive(): ByteArray {
            val size =
                withContext(Dispatchers.IO) {
                    connection.bulkTransfer(input, buffer, buffer.size, RECEIVE_TIMEOUT_MS)
                }
            if (size > 0) return buffer.copyOf(size)
            // Timeouts and errors look the same here, so don't spin if it returned at once.
            delay(20)
            return ByteArray(0)
        }

        override fun close() = connection.close()
    }

    private companion object {
        const val ACTION_PERMISSION = "io.a6.rowingbridge.USB_PERMISSION"

        // Keep in sync with res/xml/ant_sticks.xml.
        const val VENDOR_DYNASTREAM = 0x0fcf
        val PRODUCTS = setOf(0x1006, 0x1008, 0x1009, 0x1011)

        const val SEND_TIMEOUT_MS = 1000
        const val RECEIVE_TIMEOUT_MS = 200
    }
}
