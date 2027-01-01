package io.a6.rowingbridge.session

import io.a6.rowingbridge.FROM_ZERO
import io.a6.rowingbridge.MID_ROW
import io.a6.rowingbridge.recording
import io.a6.rowingbridge.rower.SmartRowParser
import io.a6.rowingbridge.rower.Telemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Expected values are those of the web app for the same recordings. */
class SessionTrackerTest {
    private fun replay(
        name: String,
        untilSec: Int = Int.MAX_VALUE,
    ) = SessionTracker().also { tracker ->
        val parser = SmartRowParser()
        for ((timeMs, frame) in recording(name).takeWhile { it.first <= untilSec * 1000L }) {
            val curve = parser.parse(frame)
            tracker.add(parser.telemetry(timeMs))
            if (curve != null) tracker.add(curve)
        }
    }

    private fun reading(
        timeSec: Double,
        distanceM: Double,
        strokes: Int,
        paceSec: Double = 0.0,
        spm: Double = 0.0,
        watts: Double = 0.0,
    ) = Telemetry((timeSec * 1000).toLong(), spm, strokes, distanceM, paceSec, watts)

    private fun assertIn(
        range: ClosedFloatingPointRange<Double>,
        value: Double,
    ) = assertTrue("$value is not in $range", value in range)

    @Test
    fun `totals from before the session don't start it`() {
        val parser = SmartRowParser()
        val tracker = SessionTracker()
        val idle = listOf("a0000300000", "b00003   00", "c00003  0", "d00003000   2", "e00003000000", "f000030 398!")
        repeat(3) { round ->
            idle.forEachIndexed { index, frame ->
                parser.parse(frame)
                tracker.add(parser.telemetry(round * 1000L + index * 100))
            }
        }
        assertFalse(tracker.started)
    }

    @Test
    fun `summarises a recorded session`() {
        val result = replay(FROM_ZERO).finish()
        assertEquals(2540.0, result.distanceM, 0.0)
        assertEquals(255, result.strokes)
        assertEquals(122.0, result.kcal, 0.0)
        assertIn(735.0..750.0, result.timeSec)
        assertIn(20.0..21.5, result.avgSpm)
        assertIn(100.0..120.0, result.avgWatts)
        assertEquals(279.0, result.maxWatts!!.value, 0.0)
        assertEquals(28.0, result.maxSpm!!.value, 0.0)

        assertEquals(listOf(0, 500, 1000, 1500, 2000, 2500), result.splits.map { it.fromM })
        assertEquals(listOf(false, false, false, false, false, true), result.splits.map { it.partial })
        assertEquals(result.timeSec, result.splits.sumOf { it.timeSec }, 0.5)
        assertEquals(1, result.fastestSplit!!.index)
        assertIn(125.0..135.0, result.fastestSplit.paceSec)
        assertEquals(5, result.slowestSplit!!.index)

        assertIn(60.0..200.0, result.steady!!.run { toSec - fromSec })
        assertEquals(4, result.highlights().size)
    }

    @Test
    fun `counts from the start when the rower already has totals`() {
        val result = replay(MID_ROW).finish()
        assertIn(2420.0..2432.0, result.distanceM)
        assertEquals(263 - 9, result.strokes)
        assertEquals(5, result.splits.size)
    }

    @Test
    fun `shows the running session`() {
        val live = replay(FROM_ZERO, untilSec = 400).live()
        assertTrue(live.distanceM > 1000)
        assertEquals((live.distanceM / 500).toInt(), live.splits.size)
        assertEquals(30, live.recentStrokes.size)
        assertEquals(live.strokes, live.recentStrokes.last().number)
        assertEquals(300, live.recentSamples.size)
        assertIn(120.0..180.0, live.avgPaceSec)
        assertNotNull(live.previousForceCurve)
    }

    @Test
    fun `records heart rate in samples and the result`() {
        val tracker = SessionTracker()
        tracker.add(reading(0.0, 0.0, 0))
        for (s in 1..10) {
            tracker.heartRate = if (s <= 5) 140 else 160
            tracker.add(reading(s.toDouble(), s * 10.0, s))
        }
        tracker.heartRate = 180
        tracker.add(reading(11.0, 100.0, 10))
        assertEquals(1680 / 11.0, tracker.live().avgHeartRate!!, 0.01)
        val result = tracker.finish()
        assertEquals(150, result.avgHeartRate)
        assertEquals(160, result.maxHeartRate)
        assertEquals(140, result.samples.first().heartRate)
        assertEquals(160, result.samples.last().heartRate)
        assertEquals(10, result.samples.size)
    }

    @Test
    fun `keeps rounded heart rate when samples are halved`() {
        val tracker = SessionTracker()
        tracker.add(reading(0.0, 0.0, 0))
        for (s in 1..15_000) {
            tracker.heartRate = if (s % 2 == 1) 140 else 141
            tracker.add(reading(s.toDouble(), s * 2.0, s))
        }
        val result = tracker.finish()
        assertTrue(result.samples.size <= 14_400)
        assertEquals(141, result.samples.first().heartRate)
        assertEquals(141, result.maxHeartRate)
    }

    @Test
    fun `waits for the first stroke`() {
        val tracker = SessionTracker()
        tracker.add(reading(1.0, 0.0, 0))
        tracker.add(reading(2.0, 0.0, 0))
        assertFalse(tracker.started)
        assertEquals(0.0, tracker.live().elapsedSec, 0.0)
    }

    @Test
    fun `keeps counting when the rower is reset`() {
        val tracker = SessionTracker()
        tracker.add(reading(0.0, 0.0, 0))
        tracker.add(reading(1.0, 4.0, 1))
        tracker.add(reading(10.0, 40.0, 4))
        tracker.add(reading(11.0, 2.0, 1))
        tracker.add(reading(12.0, 6.0, 2))
        assertEquals(46.0, tracker.distanceM, 0.0)
        assertEquals(6, tracker.strokes)
    }

    @Test
    fun `takes a small dip for jitter`() {
        val tracker = SessionTracker()
        tracker.add(reading(0.0, 0.0, 0))
        tracker.add(reading(1.0, 4.0, 1))
        tracker.add(reading(10.0, 40.0, 4))
        tracker.add(reading(11.0, 39.0, 4))
        tracker.add(reading(12.0, 44.0, 5))
        assertEquals(44.0, tracker.distanceM, 0.0)
    }

    @Test
    fun `does not count the pull that woke the rower up`() {
        val tracker = SessionTracker()
        tracker.add(reading(0.0, 300.0, 30))
        tracker.add(reading(0.5, 301.0, 30))
        tracker.add(reading(60.0, 301.0, 30))
        tracker.add(reading(61.0, 305.0, 31))
        assertEquals(4.0, tracker.distanceM, 0.0)
        assertEquals(1, tracker.strokes)
        assertEquals(0.0, tracker.elapsedSec, 0.0)
    }

    @Test
    fun `leaves out the rest before the stop`() {
        val tracker = SessionTracker()
        tracker.add(reading(0.0, 0.0, 0))
        for (s in 1..150) tracker.add(reading(s.toDouble(), s * 4.0, s / 3, 125.0, 20.0, 150.0))
        for (s in 151..210) tracker.add(reading(s.toDouble(), 600.0, 50))
        val result = tracker.finish()
        assertEquals(149.0, result.timeSec, 0.0)
        assertEquals(150.0, result.avgWatts, 1e-6)
        assertEquals(150.0, result.splits.last().watts, 1e-6)
    }

    @Test
    fun `stays small in long sessions`() {
        val tracker = SessionTracker()
        tracker.add(reading(0.0, 0.0, 0))
        val seconds = 6 * 3600
        for (s in 1..seconds) tracker.add(reading(s.toDouble(), s * 3.5, s / 3, 143.0, 20.0, 120.0))
        val result = tracker.finish()
        assertTrue(result.samples.size <= 14_400)
        assertEquals(seconds * 3.5, result.distanceM, 0.0)
        assertTrue(result.steady!!.run { toSec - fromSec } > seconds - 20)
    }

    @Test
    fun `finds no steady stretch without movement`() {
        assertNull(findSteadyStretch(List(20) { Sample(it.toDouble(), 0.0, null, 0.0, 0.0) }, 1.0))
    }
}
