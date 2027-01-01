package io.a6.rowingbridge.ant

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class AntBroadcasterTest {
    private class FakeStick : AntLink {
        val sent = mutableListOf<Pair<Int, List<Int>>>()
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        var unplugged = false

        val pages get() = sent.filter { it.first == AntMessage.BROADCAST_DATA }.map { it.second }

        override suspend fun send(frame: ByteArray) {
            if (unplugged) throw IOException("gone")
            AntMessage.Decoder().feed(frame) { id, payload -> sent += id to payload.toList() }
        }

        override suspend fun receive() = incoming.receive()

        override fun close() = Unit
    }

    private val stick = FakeStick()
    private val heartRates = mutableListOf<Int>()
    private val broadcaster =
        AntBroadcaster(stick, AntConfig(networkKey = "0102030405060708"), { heartRates += it }) { EquipmentData() }

    @Test
    fun `opens a master channel then a heart rate channel and transmits at 4 Hz`() =
        runTest {
            var onAir = false
            val job = launch { broadcaster.run { onAir = true } }
            advanceTimeBy(501)
            assertTrue(onAir)
            assertEquals(
                listOf(
                    AntMessage.SYSTEM_RESET to listOf(0),
                    AntMessage.NETWORK_KEY to listOf(0, 1, 2, 3, 4, 5, 6, 7, 8),
                    AntMessage.ASSIGN_CHANNEL to listOf(0, 0x10, 0),
                    AntMessage.CHANNEL_ID to listOf(0, 0xf3, 0x34, 0x11, 5),
                    AntMessage.CHANNEL_FREQUENCY to listOf(0, 57),
                    AntMessage.CHANNEL_PERIOD to listOf(0, 0, 0x20),
                    AntMessage.TX_POWER to listOf(0, 3),
                    AntMessage.OPEN_CHANNEL to listOf(0),
                    AntMessage.ASSIGN_CHANNEL to listOf(1, 0x00, 0),
                    AntMessage.CHANNEL_ID to listOf(1, 0, 0, 0x78, 0),
                    AntMessage.CHANNEL_FREQUENCY to listOf(1, 57),
                    AntMessage.CHANNEL_PERIOD to listOf(1, 0x86, 0x1f),
                    AntMessage.SEARCH_TIMEOUT to listOf(1, 0),
                    AntMessage.LOW_PRIORITY_SEARCH_TIMEOUT to listOf(1, 255),
                    AntMessage.OPEN_CHANNEL to listOf(1),
                ),
                stick.sent.take(15),
            )
            val before = stick.pages.size
            advanceTimeBy(2000)
            assertEquals(8, stick.pages.size - before)
            job.cancel()
        }

    @Test
    fun `answers page requests in between`() =
        runTest {
            val job = launch { broadcaster.run {} }
            advanceTimeBy(501)
            val request = intArrayOf(0, 70, 0xff, 0xff, 0xff, 0xff, 3, Pages.CAPABILITIES, 1)
            val unknown = intArrayOf(0, 70, 0xff, 0xff, 0xff, 0xff, 1, 99, 1)
            stick.incoming.send(AntMessage.encode(AntMessage.ACKNOWLEDGED_DATA, *unknown))
            stick.incoming.send(AntMessage.encode(AntMessage.ACKNOWLEDGED_DATA, *request))
            val before = stick.pages.size
            advanceTimeBy(1500)
            val c = Pages.CAPABILITIES
            assertEquals(listOf(c, 16, c, 16, c, 16), stick.pages.drop(before).map { it[1] })
            job.cancel()
        }

    @Test
    fun `reports heart rate and ignores zero and page-like heart rate messages`() =
        runTest {
            val job = launch { broadcaster.run {} }
            advanceTimeBy(501)

            suspend fun hr(vararg data: Int) =
                stick.incoming.send(AntMessage.encode(AntMessage.BROADCAST_DATA, 1, *data))
            hr(0, 0, 0, 0, 0, 0, 0, 142)
            runCurrent()
            assertEquals(listOf(142), heartRates)
            hr(0, 0, 0, 0, 0, 0, 0, 0)
            runCurrent()
            assertEquals(listOf(142), heartRates)
            hr(70, 0xff, 0xff, 0xff, 0xff, 3, Pages.CAPABILITIES, 1)
            runCurrent()
            assertEquals(listOf(142, 1), heartRates)
            val before = stick.pages.size
            advanceTimeBy(1000)
            assertEquals(4, stick.pages.size - before)
            job.cancel()
        }

    @Test
    fun `finishes the session and releases the channels`() =
        runTest {
            broadcaster.finish()
            assertTrue(stick.pages.all { it.last() shr 4 == EquipmentState.FINISHED.code })
            assertEquals(
                listOf(
                    AntMessage.CLOSE_CHANNEL to listOf(1),
                    AntMessage.UNASSIGN_CHANNEL to listOf(1),
                    AntMessage.CLOSE_CHANNEL to listOf(0),
                    AntMessage.UNASSIGN_CHANNEL to listOf(0),
                ),
                stick.sent.takeLast(4),
            )
        }

    @Test
    fun `reports an unplugged stick`() =
        runTest {
            var error: IOException? = null
            launch {
                try {
                    broadcaster.run {}
                } catch (e: IOException) {
                    error = e
                }
            }
            advanceTimeBy(1000)
            stick.unplugged = true
            advanceTimeBy(300)
            runCurrent()
            assertEquals("gone", error?.message)
            broadcaster.finish()
        }

    @Test
    fun `decoder copes with split, damaged and unaligned data`() {
        val message = AntMessage.encode(0x40, 0, 1, 3)
        assertArrayEquals(byteArrayOf(0xa4.toByte(), 3, 0x40, 0, 1, 3, 0xe5.toByte()), message)
        val damaged = message.copyOf().also { it[3] = 9 }
        val stream = byteArrayOf(1, 2) + message + damaged + message
        val received = mutableListOf<Pair<Int, List<Int>>>()
        val decoder = AntMessage.Decoder()
        for (byte in stream) decoder.feed(byteArrayOf(byte)) { id, payload -> received += id to payload.toList() }
        assertEquals(List(2) { 0x40 to listOf(0, 1, 3) }, received)
    }
}
