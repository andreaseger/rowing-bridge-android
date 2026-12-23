package io.a6.rowingbridge.rower

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.UUID

/** An open connection to a rower. Everything throws [IOException] once it is lost. */
interface RowerLink {
    class Packet(
        val characteristic: UUID,
        val bytes: ByteArray,
        val timeMs: Long,
    )

    val packets: Flow<Packet>

    fun has(characteristic: UUID): Boolean

    suspend fun subscribe(characteristic: UUID)

    suspend fun write(
        characteristic: UUID,
        bytes: ByteArray,
    )

    fun close()
}

fun bluetoothUuid(short: Int): UUID = UUID.fromString("%08x-0000-1000-8000-00805f9b34fb".format(short))

/**
 * How to talk to one kind of rower. An instance belongs to a session and outlives
 * its connections, so a new connection continues with the totals of the last one.
 */
sealed interface RowerProtocol {
    val source: String

    /** Streams events until the link breaks. */
    suspend fun run(
        link: RowerLink,
        emit: (RowerEvent) -> Unit,
    )

    suspend fun stop(link: RowerLink) = Unit

    companion object {
        /** Picks the protocol by what the rower offers. */
        fun of(link: RowerLink): RowerProtocol =
            when {
                link.has(SmartRow.DATA) -> SmartRow()
                link.has(Ftms.ROWER_DATA) -> Ftms()
                else -> throw UnsupportedRowerException()
            }
    }
}

class UnsupportedRowerException : IOException("This device is neither a SmartRow nor an FTMS rower")

class SmartRow : RowerProtocol {
    private val parser = SmartRowParser()
    private var v3 = false
    private var wasReset = false

    override val source = "smartrow"

    override suspend fun run(
        link: RowerLink,
        emit: (RowerEvent) -> Unit,
    ) = coroutineScope {
        link.subscribe(DATA)
        launch {
            while (true) {
                link.write(WRITE, byteArrayOf(HEARTBEAT))
                delay(1000)
            }
        }
        if (!wasReset) {
            launch {
                delay(RESET_DELAY_MS)
                for (byte in RESET) {
                    link.write(WRITE, byteArrayOf(byte))
                    delay(20)
                }
                wasReset = true
            }
        }

        link.packets.collect { packet ->
            val raw = packet.bytes.toString(Charsets.US_ASCII)
            emit(RowerEvent.Raw(packet.timeMs, raw.trim()))
            when {
                "V3.00" in raw -> {
                    v3 = true
                    link.write(WRITE, byteArrayOf(START_V3))
                }

                "KEYLOCK" in raw -> {
                    v3 = true
                    link.write(WRITE, SmartRowParser.keylockResponse(raw))
                }

                else -> {
                    val curve = parser.parse(if (v3) SmartRowParser.decryptV3(raw) else raw)
                    emit(RowerEvent.Reading(parser.telemetry(packet.timeMs)))
                    if (curve != null) emit(RowerEvent.Force(curve))
                }
            }
        }
    }

    companion object {
        val WRITE = bluetoothUuid(0x1235)
        val DATA = bluetoothUuid(0x1236)

        private const val HEARTBEAT: Byte = 0x24
        private const val START_V3: Byte = 0x23
        private const val RESET_DELAY_MS = 3000L
        private val RESET = byteArrayOf(13, 86, 64, 13)
    }
}

class Ftms : RowerProtocol {
    private val parser = FtmsParser()

    override val source = "ftms"

    override suspend fun run(
        link: RowerLink,
        emit: (RowerEvent) -> Unit,
    ) = coroutineScope {
        link.subscribe(ROWER_DATA)
        launch {
            optional {
                link.subscribe(CONTROL_POINT)
                link.write(CONTROL_POINT, REQUEST_CONTROL)
                delay(CONTROL_GAP_MS)
                link.write(CONTROL_POINT, START_OR_RESUME)
            }
        }
        link.packets.collect { packet ->
            if (packet.characteristic != ROWER_DATA) return@collect
            emit(RowerEvent.Raw(packet.timeMs, packet.bytes.toHexString(HexFormat.UpperCase)))
            emit(RowerEvent.Reading(parser.parse(packet.bytes, packet.timeMs)))
        }
    }

    override suspend fun stop(link: RowerLink) = optional { link.write(CONTROL_POINT, STOP) }

    /** Rowers may lack the control point or refuse it; the data stream works regardless. */
    private suspend fun optional(block: suspend () -> Unit) {
        try {
            withTimeout(3000) { block() }
        } catch (_: IOException) {
        } catch (_: TimeoutCancellationException) {
        }
    }

    companion object {
        val SERVICE = bluetoothUuid(0x1826)
        val ROWER_DATA = bluetoothUuid(0x2ad1)
        private val CONTROL_POINT = bluetoothUuid(0x2ad9)

        private val REQUEST_CONTROL = byteArrayOf(0x00)
        private val START_OR_RESUME = byteArrayOf(0x07)
        private val STOP = byteArrayOf(0x08, 0x01)
        private const val CONTROL_GAP_MS = 300L
    }
}
