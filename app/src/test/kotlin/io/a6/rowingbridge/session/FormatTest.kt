package io.a6.rowingbridge.session

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun `formats readings`() {
        assertEquals("8:27", formatElapsed(507.9))
        assertEquals("1:02:03", formatElapsed(3723.0))
        assertEquals("8:28", formatDuration(507.9))
        assertEquals("2:14.3", formatPace(134.26))
        assertEquals("2:00.0", formatPace(119.96))
        assertEquals("–:––.–", formatPace(0.0))
        assertEquals("2:15", formatPaceShort(135.0))
        assertEquals("−16.4 s", formatDelta(-16.4))
        assertEquals("+5.2 s", formatDelta(5.21))
        assertEquals("±0.0 s", formatDelta(-0.01))
        assertEquals("3,247", formatMeters(3247.9))
        assertEquals("20.5", formatDecimal(20.46))
        assertEquals("1.10", formatDecimal(1.1, digits = 2))
    }
}
