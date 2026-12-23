package io.a6.rowingbridge.rower

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmartRowParserTest {
    private val parser = SmartRowParser()

    private fun after(vararg frames: String): Telemetry {
        frames.forEach(parser::parse)
        return parser.telemetry(0)
    }

    @Test
    fun `reads each kind of frame`() {
        val reading =
            after("f012340123", "a012340050", "b001230123045", "c012342001234", "d012341500001", "e01234115110")
        assertEquals(1234.0, reading.distanceM)
        assertEquals(50.0, reading.kcal)
        assertEquals(0.45, reading.strokeLengthM)
        assertEquals(200.0, reading.watts)
        assertEquals(15.0, reading.strokeRate, 0.0)
        assertEquals(1, reading.strokes)
        assertEquals(75.0, reading.paceSec)
    }

    @Test
    fun `halted rower has no pace, rate or power but keeps its totals`() {
        after("f012340123", "c012342001234", "d012341500001", "e01234115110")
        val halted = after("f01234 392!  A5", "c012342001234", "d012341500001", "e01234115110")
        assertEquals(0.0, halted.watts)
        assertEquals(0.0, halted.strokeRate, 0.0)
        assertEquals(0.0, halted.paceSec)
        assertEquals(1, halted.strokes)
        assertEquals(1234.0, halted.distanceM)
    }

    @Test
    fun `strips the checksum and fills blanks`() {
        assertEquals(38.0, after("f012340123", "c01234 38  466 CC").watts)
    }

    @Test
    fun `assembles a force curve from three frames`() {
        assertNull(parser.parse("x00253!*.02233E5"))
        assertNull(parser.parse("d012341500001"))
        assertNull(parser.parse("y002533320.*\$!D8"))
        val curve = parser.parse("z00253!!!!!!!!7C")!!
        assertEquals(listOf(0, 9, 13, 15, 17, 17, 18, 18, 18, 18, 17, 15, 13, 9, 3, 0) + List(8) { 0 }, curve.values)
        assertEquals(18, curve.peak)
    }

    @Test
    fun `ignores incomplete force curves`() {
        parser.parse("x00253!*.02233E5")
        assertNull(parser.parse("z00253!!!!!!!!7C"))
        parser.parse("x00261!),.0121D9")
        parser.parse("y002610.,*'\$!!B3")
        assertEquals(17, parser.parse("z00261!!!!!!!!7B")!!.peak)
    }

    @Test
    fun `survives garbage`() {
        for (frame in listOf("", " ", "x", "a", "d1", "z00", "KEYLOCK", "\u0000\u00ff")) parser.parse(frame)
    }

    @Test
    fun `decrypts V3 distances`() {
        assertEquals("d01234rest", SmartRowParser.decryptV3("d@QbsDrest"))
        assertEquals("short", SmartRowParser.decryptV3("short"))
    }

    @Test
    fun `answers the keylock challenge`() {
        val body = "0000000000ABCD"
        val checksum = "%02X".format(body.sumOf { it.code } and 0xff)
        // 0xABCD * 17923 / 256 = 0x2EF77F, of which the last four digits count
        val expected = "%06x".format(0xABCDL * 17923 / 256).takeLast(4)
        assertArrayEquals("\r$expected\r".toByteArray(), SmartRowParser.keylockResponse("K$body$checksum"))
        assertArrayEquals(byteArrayOf(0x23), SmartRowParser.keylockResponse("K${body}00"))
        assertArrayEquals(byteArrayOf(0x23), SmartRowParser.keylockResponse("KEYLOCK"))
    }
}
