package io.a6.rowingbridge.rower

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import io.a6.rowingbridge.nowMs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

/** Coroutine wrapper around Android's callback API, which can only do one operation at a time. */
@SuppressLint("MissingPermission")
class GattLink(
    private val context: Context,
    private val device: BluetoothDevice,
) : RowerLink {
    private var gatt: BluetoothGatt? = null
    private var characteristics = emptyMap<UUID, BluetoothGattCharacteristic>()

    private val incoming = Channel<RowerLink.Packet>(Channel.UNLIMITED)
    override val packets = incoming.receiveAsFlow()

    private val connected = CompletableDeferred<Unit>()
    private val operations = Mutex()

    @Volatile
    private var lostCause: IOException? = null

    @Volatile
    private var operation: CompletableDeferred<Unit>? = null

    suspend fun connect(patient: Boolean) {
        try {
            gatt = device.connectGatt(context, patient, callback, BluetoothDevice.TRANSPORT_LE)
            if (patient) {
                connected.await()
            } else {
                withTimeoutOrNull(CONNECT_TIMEOUT_MS) { connected.await() }
                    ?: throw IOException("The rower did not answer")
            }
            // FTMS packets don't fit into the default of 20 bytes. Not every device can negotiate.
            runCatchingIo { operate { it.requestMtu(MTU) } }
            operate { it.discoverServices() }
            characteristics = gatt!!.services.flatMap { it.characteristics }.associateBy { it.uuid }
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    override fun has(characteristic: UUID) = characteristic in characteristics

    override suspend fun subscribe(characteristic: UUID) {
        val target = find(characteristic)
        val descriptor = target.getDescriptor(CLIENT_CONFIG) ?: throw IOException("No notifications on $characteristic")
        val value =
            if (target.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            }
        operate {
            it.setCharacteristicNotification(target, true) &&
                it.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        }
    }

    override suspend fun write(
        characteristic: UUID,
        bytes: ByteArray,
    ) {
        val target = find(characteristic)
        val type =
            if (target.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            }
        operate { it.writeCharacteristic(target, bytes, type) == BluetoothStatusCodes.SUCCESS }
    }

    override fun close() {
        lost(IOException("Connection closed"))
        gatt?.disconnect()
        gatt?.close()
        gatt = null
    }

    private fun find(uuid: UUID) = characteristics[uuid] ?: throw IOException("The rower lacks $uuid")

    private suspend fun operate(start: (BluetoothGatt) -> Boolean) =
        operations.withLock {
            val done = CompletableDeferred<Unit>()
            operation = done
            lostCause?.let { throw it }
            val gatt = gatt ?: throw IOException("Not connected")
            if (!start(gatt)) throw IOException("Bluetooth is busy")
            withTimeoutOrNull(OPERATION_TIMEOUT_MS) { done.await() } ?: throw IOException("The rower stopped answering")
        }

    private fun lost(cause: IOException) {
        if (lostCause == null) lostCause = cause
        incoming.close(cause)
        connected.completeExceptionally(cause)
        operation?.completeExceptionally(cause)
    }

    private val callback =
        object : BluetoothGattCallback() {
            override fun onConnectionStateChange(
                gatt: BluetoothGatt,
                status: Int,
                newState: Int,
            ) {
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    connected.complete(Unit)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    lost(IOException("Lost the connection to the rower (code $status)"))
                }
            }

            override fun onMtuChanged(
                gatt: BluetoothGatt,
                mtu: Int,
                status: Int,
            ) = finished(status)

            override fun onServicesDiscovered(
                gatt: BluetoothGatt,
                status: Int,
            ) = finished(status)

            override fun onDescriptorWrite(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int,
            ) = finished(status)

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) = finished(status)

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                incoming.trySend(RowerLink.Packet(characteristic.uuid, value, nowMs()))
            }

            private fun finished(status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    operation?.complete(Unit)
                } else {
                    operation?.completeExceptionally(IOException("Bluetooth error $status"))
                }
            }
        }

    private inline fun runCatchingIo(block: () -> Unit) {
        try {
            block()
        } catch (_: IOException) {
        }
    }

    private companion object {
        val CLIENT_CONFIG = bluetoothUuid(0x2902)
        const val MTU = 517
        const val CONNECT_TIMEOUT_MS = 15_000L
        const val OPERATION_TIMEOUT_MS = 5_000L
    }
}
