package io.a6.rowingbridge.rower

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
    private var closed = false
    private var characteristics = emptyMap<UUID, BluetoothGattCharacteristic>()

    private val incoming = Channel<RowerLink.Packet>(Channel.UNLIMITED)
    override val packets = incoming.receiveAsFlow()

    private val connected = CompletableDeferred<Unit>()
    private val operations = Mutex()

    @Volatile
    private var lostCause: IOException? = null

    private enum class Operation { MTU, DISCOVERY, SUBSCRIBE, WRITE }

    private class Pending(
        val operation: Operation,
    ) {
        val done = CompletableDeferred<Unit>()
    }

    @Volatile
    private var pending: Pending? = null

    /** When Bluetooth is turned off, the connection may end without a word. */
    private val bluetoothOff =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_ON)
                if (state != BluetoothAdapter.STATE_ON) lost(IOException("Bluetooth was turned off"))
            }
        }

    suspend fun connect() {
        context.registerReceiver(bluetoothOff, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        try {
            gatt = bluetooth { device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE) }
                ?: throw IOException("Bluetooth is off")
            withTimeoutOrNull(CONNECT_TIMEOUT_MS) { connected.await() }
                ?: throw IOException("The rower did not answer")
            // FTMS packets don't fit into the default of 20 bytes. Not every device can negotiate.
            runCatchingIo { operate(Operation.MTU) { it.requestMtu(MTU) } }
            operate(Operation.DISCOVERY, DISCOVERY_TIMEOUT_MS) { it.discoverServices() }
            characteristics = gatt!!.services.flatMap { it.characteristics }.associateBy { it.uuid }
            if (characteristics.isEmpty()) throw IOException("The rower did not say what it offers")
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
        operate(Operation.SUBSCRIBE) {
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
        operate(Operation.WRITE) { it.writeCharacteristic(target, bytes, type) == BluetoothStatusCodes.SUCCESS }
    }

    override fun close() {
        lost(IOException("Connection closed"))
        gatt?.let {
            gatt = null
            it.disconnect()
            it.close()
        }
        if (!closed) context.unregisterReceiver(bluetoothOff)
        closed = true
    }

    private fun find(uuid: UUID) = characteristics[uuid] ?: throw IOException("The rower lacks $uuid")

    private suspend fun operate(
        operation: Operation,
        timeoutMs: Long = OPERATION_TIMEOUT_MS,
        start: (BluetoothGatt) -> Boolean,
    ) = operations.withLock {
        val current = Pending(operation).also { pending = it }
        lostCause?.let { throw it }
        val gatt = gatt ?: throw IOException("Not connected")
        if (!bluetooth { start(gatt) }) throw IOException("Bluetooth is busy")
        withTimeoutOrNull(timeoutMs) { current.done.await() } ?: throw IOException("The rower stopped answering")
    }

    /** Android throws various unchecked exceptions when its Bluetooth process has died. */
    private inline fun <T> bluetooth(call: () -> T): T =
        try {
            call()
        } catch (e: RuntimeException) {
            throw IOException("Bluetooth failed", e)
        }

    private fun lost(cause: IOException) {
        if (lostCause == null) lostCause = cause
        incoming.close(cause)
        connected.completeExceptionally(cause)
        pending?.done?.completeExceptionally(cause)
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
            ) = finished(Operation.MTU, status)

            override fun onServicesDiscovered(
                gatt: BluetoothGatt,
                status: Int,
            ) = finished(Operation.DISCOVERY, status)

            override fun onDescriptorWrite(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int,
            ) = finished(Operation.SUBSCRIBE, status)

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) = finished(Operation.WRITE, status)

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                incoming.trySend(RowerLink.Packet(characteristic.uuid, value, nowMs()))
            }

            /** Ignores late answers to an operation that was already given up. */
            private fun finished(
                operation: Operation,
                status: Int,
            ) {
                val done = pending?.takeIf { it.operation == operation }?.done ?: return
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    done.complete(Unit)
                } else {
                    done.completeExceptionally(IOException("Bluetooth error $status"))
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
        const val DISCOVERY_TIMEOUT_MS = 15_000L
    }
}
