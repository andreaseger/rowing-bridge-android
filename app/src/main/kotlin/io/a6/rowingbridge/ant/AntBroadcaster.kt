package io.a6.rowingbridge.ant

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.random.Random

/** Raw access to an ANT stick. [send] and [receive] throw [IOException] once it is gone. */
interface AntLink {
    suspend fun send(frame: ByteArray)

    /** Waits a moment for data; empty if none arrived. */
    suspend fun receive(): ByteArray

    fun close()
}

/** Makes an ANT stick appear as an ANT+ rowing machine. */
class AntBroadcaster(
    private val link: AntLink,
    private val config: AntConfig,
    private val onHeartRate: (Int) -> Unit,
    private val data: () -> EquipmentData,
) {
    private val serial = Random.nextInt()
    private val requestedPages = ArrayDeque<Int>()

    /** Opens the channel and transmits at 4 Hz until cancelled or the stick is gone. */
    suspend fun run(onAir: () -> Unit): Nothing =
        coroutineScope {
            // The stick answers every command, so read from the start to keep its buffer empty.
            launch { answerRequests() }
            openChannel()
            onAir()
            transmit()
        }

    /**
     * Tells watches the workout is over, so they stop their clocks, then releases the channel.
     * To be called after [run] was cancelled.
     */
    suspend fun finish() =
        withContext(NonCancellable) {
            try {
                val finished = data().copy(state = EquipmentState.FINISHED)
                for (page in listOf(Pages.GENERAL, Pages.ROWER, Pages.GENERAL, Pages.SETTINGS)) {
                    broadcast(page, finished)
                    delay(PERIOD_MS)
                }
                send(AntMessage.CLOSE_CHANNEL, HEART_RATE_CHANNEL)
                send(AntMessage.UNASSIGN_CHANNEL, HEART_RATE_CHANNEL)
                send(AntMessage.CLOSE_CHANNEL, ROWER_CHANNEL)
                send(AntMessage.UNASSIGN_CHANNEL, ROWER_CHANNEL)
            } catch (_: IOException) {
                // Unplugged: nothing left to release.
            }
        }

    private suspend fun openChannel() {
        val key =
            config.networkKey
                .chunked(2)
                .map { it.toInt(16) }
                .toIntArray()
        send(AntMessage.SYSTEM_RESET, 0)
        delay(500)
        send(AntMessage.NETWORK_KEY, NETWORK, *key)
        send(AntMessage.ASSIGN_CHANNEL, ROWER_CHANNEL, ROWER_MASTER, NETWORK)
        val number = config.deviceNumber
        send(
            AntMessage.CHANNEL_ID,
            ROWER_CHANNEL,
            number and 0xff,
            number shr 8,
            DEVICE_TYPE_FE,
            ROWER_TRANSMISSION_TYPE,
        )
        send(AntMessage.CHANNEL_FREQUENCY, ROWER_CHANNEL, FREQUENCY)
        send(AntMessage.CHANNEL_PERIOD, ROWER_CHANNEL, ROWER_PERIOD and 0xff, ROWER_PERIOD shr 8)
        send(AntMessage.TX_POWER, 0, TX_POWER_0_DBM)
        send(AntMessage.OPEN_CHANNEL, ROWER_CHANNEL)
        send(AntMessage.ASSIGN_CHANNEL, HEART_RATE_CHANNEL, SLAVE, NETWORK)
        send(AntMessage.CHANNEL_ID, HEART_RATE_CHANNEL, 0, 0, DEVICE_TYPE_HR, HEART_RATE_TRANSMISSION_TYPE)
        send(AntMessage.CHANNEL_FREQUENCY, HEART_RATE_CHANNEL, FREQUENCY)
        send(AntMessage.CHANNEL_PERIOD, HEART_RATE_CHANNEL, HEART_RATE_PERIOD and 0xff, HEART_RATE_PERIOD shr 8)
        send(AntMessage.SEARCH_TIMEOUT, HEART_RATE_CHANNEL, 0)
        send(AntMessage.LOW_PRIORITY_SEARCH_TIMEOUT, HEART_RATE_CHANNEL, 255)
        send(AntMessage.OPEN_CHANNEL, HEART_RATE_CHANNEL)
    }

    private suspend fun transmit(): Nothing {
        var tick = 0
        var answered = false
        while (true) {
            // Requested pages take at most every other slot.
            val requested = if (answered) null else synchronized(requestedPages) { requestedPages.removeFirstOrNull() }
            answered = requested != null
            broadcast(requested ?: Pages.scheduled(tick), data())
            tick++
            delay(PERIOD_MS)
        }
    }

    private suspend fun answerRequests(): Nothing {
        val decoder = AntMessage.Decoder()
        while (true) decoder.feed(link.receive(), ::onMessage)
    }

    /** Watches ask for pages with common page 70 (Common Data Pages, 6.2). */
    private fun onMessage(
        id: Int,
        payload: IntArray,
    ) {
        if (id != AntMessage.BROADCAST_DATA && id != AntMessage.ACKNOWLEDGED_DATA) return
        if (payload.isEmpty()) return
        when (payload[0]) {
            ROWER_CHANNEL -> {
                onRowerMessage(payload)
            }

            HEART_RATE_CHANNEL -> {
                if (payload.size < 9) return
                val heartRate = payload[8]
                if (heartRate > 0) onHeartRate(heartRate)
            }
        }
    }

    private fun onRowerMessage(payload: IntArray) {
        if (payload.size < 9 || payload[1] != PAGE_REQUEST || payload[8] != REQUEST_DATA_PAGE) return
        val page = payload[7]
        if (Pages.build(page, EquipmentData(), config, serial) == null) return
        // 0x80 asks to repeat until acknowledged, which a broadcast can't know.
        val times = if (payload[6] == 0x80) 4 else (payload[6] and 0x7f).coerceAtLeast(1)
        synchronized(requestedPages) {
            repeat(times.coerceAtMost(MAX_REQUESTS - requestedPages.size)) { requestedPages += page }
        }
    }

    private suspend fun broadcast(
        page: Int,
        data: EquipmentData,
    ) {
        val content = Pages.build(page, data, config, serial) ?: return
        send(AntMessage.BROADCAST_DATA, ROWER_CHANNEL, *content)
    }

    private suspend fun send(
        id: Int,
        vararg payload: Int,
    ) = link.send(AntMessage.encode(id, *payload))

    private companion object {
        const val NETWORK = 0
        const val ROWER_CHANNEL = 0
        const val HEART_RATE_CHANNEL = 1
        const val ROWER_MASTER = 0x10
        const val SLAVE = 0x00
        const val DEVICE_TYPE_FE = 0x11
        const val DEVICE_TYPE_HR = 0x78
        const val ROWER_TRANSMISSION_TYPE = 0x05
        const val HEART_RATE_TRANSMISSION_TYPE = 0x00
        const val TX_POWER_0_DBM = 0x03
        const val FREQUENCY = 57 // 2457 MHz
        const val ROWER_PERIOD = 8192 // of 32768 Hz: 4 Hz
        const val HEART_RATE_PERIOD = 8070 // of 32768 Hz: about 4 Hz
        const val PERIOD_MS = 250L
        const val PAGE_REQUEST = 70
        const val REQUEST_DATA_PAGE = 1
        const val MAX_REQUESTS = 32
    }
}
