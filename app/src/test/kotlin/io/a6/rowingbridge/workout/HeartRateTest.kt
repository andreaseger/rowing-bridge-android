package io.a6.rowingbridge.workout

import io.a6.rowingbridge.session.Sample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeartRateTest {
    private fun samples(vararg rates: Int?) =
        rates.mapIndexed { index, rate -> Sample(index.toDouble(), 0.0, null, 0.0, 0.0, rate) }

    @Test
    fun `sustained maximum needs five readings in a row`() {
        assertEquals(150, sustainedMaxHeartRate(samples(150, 150, 150, 150, 150)))
        assertEquals(180, sustainedMaxHeartRate(samples(150, 150, 150, 150, 150, 180, 180, 180, 180, 180)))
        assertNull(sustainedMaxHeartRate(samples(180, 180, 180, 180)))
        assertNull(sustainedMaxHeartRate(samples(180, 180, null, 180, 180, 180)))
    }

    @Test
    fun `sustained maximum ignores a spike and impossible values`() {
        assertEquals(150, sustainedMaxHeartRate(samples(150, 150, 200, 150, 150, 150, 150)))
        assertEquals(150, sustainedMaxHeartRate(samples(150, 150, 250, 150, 150, 150, 150)))
        assertEquals(150, sustainedMaxHeartRate(samples(150, 150, 20, 150, 150, 150, 150)))
    }

    @Test
    fun `known maximum combines coach and attempts and marks a tested step test`() {
        val stepTest = Attempt(1L, WorkoutType.STEP_TEST, 150.0, AttemptDetail.StepTest(3, 8), 175)
        val cooper = Attempt(2L, WorkoutType.COOPER, 3_000.0, AttemptDetail.Cooper(120.0), 190)
        val benchmarks = Benchmarks(cooper = listOf(cooper), stepTest = listOf(stepTest))

        assertEquals(MaxHeartRate(190, tested = true), maxHeartRate(Coach(maxHeartRate = 180), benchmarks))
        assertEquals(MaxHeartRate(175, tested = true), maxHeartRate(Coach(), Benchmarks(stepTest = listOf(stepTest))))
        assertEquals(MaxHeartRate(190, tested = false), maxHeartRate(Coach(), Benchmarks(cooper = listOf(cooper))))
        assertEquals(MaxHeartRate(170, tested = false), maxHeartRate(Coach(maxHeartRate = 170), Benchmarks()))
        assertNull(maxHeartRate(Coach(), Benchmarks()))
    }
}
