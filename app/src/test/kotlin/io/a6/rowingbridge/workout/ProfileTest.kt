package io.a6.rowingbridge.workout

import io.a6.rowingbridge.FROM_ZERO
import io.a6.rowingbridge.MID_ROW
import io.a6.rowingbridge.recording
import io.a6.rowingbridge.rower.SmartRowParser
import io.a6.rowingbridge.session.Sample
import io.a6.rowingbridge.session.SavedSession
import io.a6.rowingbridge.session.SessionResult
import io.a6.rowingbridge.session.SessionTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileTest {
    private fun session(
        samples: List<Sample>,
        timeSec: Double = samples.lastOrNull()?.timeSec ?: 0.0,
        avgSpm: Double = 22.0,
        startedAtMs: Long = 0L,
    ) = SavedSession(
        SessionResult(
            startedAtMs = startedAtMs,
            endedAtMs = startedAtMs + (timeSec * 1000).toLong(),
            timeSec = timeSec,
            distanceM = samples.lastOrNull()?.distanceM ?: 0.0,
            strokes = 0,
            kcal = 0.0,
            avgPaceSec = 125.0,
            avgSpm = avgSpm,
            avgWatts = 100.0,
            spmDeviation = 0.0,
            splits = emptyList(),
            fastestSplit = null,
            slowestSplit = null,
            maxWatts = null,
            maxSpm = null,
            steady = null,
            samples = samples,
        ),
    )

    private fun steadySamples(
        startSec: Double,
        endSec: Double,
        watts: Double,
        paceSec: Double? = 125.0,
    ): List<Sample> =
        generateSequence(startSec) { it + 1 }
            .takeWhile { it <= endSec }
            .map { time ->
                Sample(
                    timeSec = time,
                    distanceM = time * 4.0,
                    paceSec = paceSec,
                    spm = 22.0,
                    watts = watts,
                )
            }.toList()

    private fun realSession(name: String): SessionResult {
        val tracker = SessionTracker()
        val parser = SmartRowParser()
        for ((timeMs, frame) in recording(name)) {
            val curve = parser.parse(frame)
            tracker.add(parser.telemetry(timeMs))
            if (curve != null) tracker.add(curve)
        }
        return tracker.finish()
    }

    @Test
    fun `empty history falls back to the target pace`() {
        val profile = learnProfile(emptyList())
        assertEquals(Profile(), profile)

        val targetWatts = paceToWatts(150.0)
        val abilities = profile.abilities(150)
        assertEquals(0.8 * targetWatts, abilities.steadyWatts, 1e-9)
        assertEquals(1.3 * abilities.steadyWatts, abilities.intervalWatts, 1e-9)
    }

    @Test
    fun `steady watts skip the first two minutes of long sessions`() {
        val long =
            session(
                listOf(
                    Sample(0.0, 0.0, 125.0, 22.0, 300.0),
                    Sample(60.0, 240.0, 125.0, 22.0, 300.0),
                    Sample(100.0, 400.0, 125.0, 22.0, 300.0),
                    Sample(120.0, 480.0, 125.0, 22.0, 100.0),
                    Sample(180.0, 720.0, 125.0, 22.0, 140.0),
                    Sample(200.0, 800.0, null, 0.0, 999.0),
                    Sample(240.0, 960.0, 125.0, 22.0, 120.0),
                    Sample(300.0, 1200.0, 125.0, 22.0, 160.0),
                    Sample(360.0, 1440.0, 125.0, 22.0, 180.0),
                    Sample(380.0, 1520.0, 125.0, 22.0, 0.0),
                ),
                timeSec = 400.0,
            )
        val short =
            session(
                listOf(
                    Sample(0.0, 0.0, 125.0, 22.0, 80.0),
                    Sample(60.0, 240.0, 125.0, 22.0, 200.0),
                    Sample(120.0, 480.0, 125.0, 22.0, 220.0),
                    Sample(180.0, 720.0, 125.0, 22.0, 240.0),
                    Sample(240.0, 960.0, 125.0, 22.0, 260.0),
                ),
                timeSec = 300.0,
            )

        assertEquals(180.0, learnProfile(listOf(long, short)).steadyWatts!!, 1e-9)
        assertEquals(220.0, learnProfile(listOf(short)).steadyWatts!!, 1e-9)
        assertEquals(140.0, learnProfile(listOf(long)).steadyWatts!!, 1e-9)
    }

    @Test
    fun `only the newest ten sessions count`() {
        val newest = (0 until 10).map { session(steadySamples(0.0, 120.0, 100.0), startedAtMs = 1000L + it) }
        val older = session(steadySamples(0.0, 120.0, 500.0), startedAtMs = 0L)

        val profile = learnProfile(newest + older)

        assertEquals(10, profile.sessions)
        assertEquals(100.0, profile.steadyWatts!!, 1e-9)
    }

    @Test
    fun `fastest 500 interpolates sparse samples`() {
        val samples =
            (0..35).map { index ->
                val time = index * 4.0
                Sample(time, time * 4.0, 125.0, 22.0, 150.0)
            }
        val profile = learnProfile(listOf(session(samples, timeSec = 140.0)))

        assertEquals(125.0, profile.best500PaceSec!!, 1e-6)
    }

    @Test
    fun `fastest 500 ignores impossible and slow windows`() {
        val tooFast =
            session(
                listOf(
                    Sample(0.0, 0.0, 125.0, 22.0, 150.0),
                    Sample(10.0, 500.0, 125.0, 22.0, 150.0),
                ),
                timeSec = 10.0,
            )
        val tooSlow =
            session(
                listOf(
                    Sample(0.0, 0.0, 125.0, 22.0, 150.0),
                    Sample(700.0, 500.0, 125.0, 22.0, 150.0),
                ),
                timeSec = 700.0,
            )

        assertNull(learnProfile(listOf(tooFast)).best500PaceSec)
        assertNull(learnProfile(listOf(tooSlow)).best500PaceSec)
    }

    @Test
    fun `best minute ignores isolated outliers`() {
        val samples =
            (0 until 120).map { second ->
                val watts =
                    when (second) {
                        60 -> 900.0
                        90 -> 5.0
                        else -> 150.0
                    }
                Sample(second.toDouble(), second * 4.0, 125.0, 22.0, watts)
            }

        val profile = learnProfile(listOf(session(samples, timeSec = 120.0)))

        assertEquals(150.0, profile.bestMinuteWatts!!, 1e-6)
    }

    @Test
    fun `best minute weights sparse samples by time`() {
        val firstHalf = (0..14).map { index -> Sample(index * 4.0, index * 16.0, 125.0, 22.0, 100.0) }
        val secondHalf =
            (0..15).map { index ->
                val time = 60.0 + index * 4.0
                Sample(time, time * 4.0, 125.0, 22.0, 200.0)
            }
        val samples = firstHalf + secondHalf

        val profile = learnProfile(listOf(session(samples, timeSec = 120.0)))

        assertEquals(200.0, profile.bestMinuteWatts!!, 1e-6)
    }

    @Test
    fun `short sessions have no minute power`() {
        val halfMinute = session(steadySamples(0.0, 30.0, 150.0), timeSec = 30.0)
        val justUnder = session(steadySamples(0.0, 58.0, 150.0), timeSec = 59.0)
        val exactly = session(steadySamples(0.0, 58.0, 150.0), timeSec = 60.0)

        assertNull(learnProfile(listOf(halfMinute)).bestMinuteWatts)
        assertNull(learnProfile(listOf(justUnder)).bestMinuteWatts)
        assertEquals(150.0, learnProfile(listOf(exactly)).bestMinuteWatts!!, 1e-6)
    }

    @Test
    fun `implausible watts are ignored`() {
        val allTooHigh = session(steadySamples(0.0, 120.0, 1500.0), timeSec = 120.0)
        assertNull(learnProfile(listOf(allTooHigh)).steadyWatts)
        assertNull(learnProfile(listOf(allTooHigh)).bestMinuteWatts)

        val samples =
            (0 until 120).map { second ->
                Sample(second.toDouble(), second * 4.0, 125.0, 22.0, if (second == 30) 1500.0 else 150.0)
            }
        val profile = learnProfile(listOf(session(samples, timeSec = 120.0)))
        assertEquals(150.0, profile.steadyWatts!!, 1e-6)
        assertEquals(150.0, profile.bestMinuteWatts!!, 1e-6)
    }

    @Test
    fun `usual stroke rate is the median across sessions`() {
        val sessions =
            listOf(20.0, 24.0, 0.0, 22.0).mapIndexed { index, spm ->
                session(steadySamples(0.0, 120.0, 150.0), avgSpm = spm, startedAtMs = index.toLong())
            }

        assertEquals(22.0, learnProfile(sessions).usualSpm!!, 1e-9)
    }

    @Test
    fun `abilities pick the lower interval value and clamp it`() {
        val abilities = Profile(steadyWatts = 50.0, best500PaceSec = 150.0, bestMinuteWatts = 70.0).abilities(150)
        assertEquals(50.0, abilities.steadyWatts, 1e-9)
        assertEquals(0.9 * 70.0, abilities.intervalWatts, 1e-9)

        val low = Profile(steadyWatts = 100.0, best500PaceSec = 200.0, bestMinuteWatts = 20.0).abilities(150)
        assertEquals(1.15 * 100.0, low.intervalWatts, 1e-9)

        val high = Profile(steadyWatts = 100.0, best500PaceSec = 60.0, bestMinuteWatts = 900.0).abilities(150)
        assertEquals(1.8 * 100.0, high.intervalWatts, 1e-9)
    }

    @Test
    fun `learns plausible values from a real recording`() {
        val profile = learnProfile(listOf(SavedSession(realSession(FROM_ZERO))))

        assertEquals(1, profile.sessions)
        assertNotNull(profile.steadyWatts)
        assertNotNull(profile.best500PaceSec)
        assertNotNull(profile.bestMinuteWatts)
        assertNotNull(profile.usualSpm)
        assertTrue(profile.steadyWatts!! in 80.0..140.0)
        assertTrue(profile.best500PaceSec!! in 110.0..160.0)
        assertTrue(profile.bestMinuteWatts!! in 90.0..250.0)
        assertTrue(profile.usualSpm!! in 19.0..22.0)
        assertTrue(profile.abilities(135).intervalWatts >= profile.abilities(135).steadyWatts)
    }

    @Test
    fun `learns from a recording that starts mid row`() {
        val profile = learnProfile(listOf(SavedSession(realSession(MID_ROW))))

        assertEquals(1, profile.sessions)
        assertTrue(profile.steadyWatts!! in 80.0..140.0)
        assertTrue(profile.best500PaceSec!! in 110.0..160.0)
        assertTrue(profile.bestMinuteWatts!! > 0.0)
    }
}
