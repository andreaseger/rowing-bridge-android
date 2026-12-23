package io.a6.rowingbridge.rower

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FtmsParserTest {
    private val packet = "7C092A0E004400001D0124010F000F0001003400002E00".hexToByteArray()

    @Test
    fun `reads a recorded packet`() {
        val reading = FtmsParser().parse(packet, 7)
        assertEquals(
            Telemetry(
                timeMs = 7,
                strokeRate = 21.0,
                strokes = 14,
                distanceM = 68.0,
                paceSec = 285.0,
                watts = 15.0,
                kcal = 1.0,
            ),
            reading,
        )
    }

    @Test
    fun `keeps strokes from the previous packet when a record is split`() {
        val parser = FtmsParser()
        parser.parse(packet, 0)
        val reading = parser.parse("21009600".hexToByteArray(), 0)
        assertEquals(14, reading.strokes)
        assertEquals(21.0, reading.strokeRate, 0.0)
        assertEquals(150.0, reading.watts)
        assertNull(reading.distanceM)
        assertEquals("pace was in the other packet", 285.0, reading.paceSec)
    }

    @Test
    fun `tolerates truncated packets`() {
        for (size in 0..packet.size) FtmsParser().parse(packet.copyOf(size), 0)
        val reading = FtmsParser().parse(packet.copyOf(8), 0)
        assertEquals(68.0, reading.distanceM)
        assertNull(reading.paceSec)
    }
}
