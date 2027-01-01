package io.a6.rowingbridge.ui

import io.a6.rowingbridge.session.LiveView
import io.a6.rowingbridge.session.Metric
import io.a6.rowingbridge.session.Sample
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveScreenTest {
    private fun view(
        recentHeartRate: Int?,
        avgHeartRate: Double?,
    ) = LiveView(
        avgSpm = 22.0,
        avgHeartRate = avgHeartRate,
        recentSamples = listOf(Sample(1.0, 3.0, 130.0, 22.0, 150.0, recentHeartRate)),
    )

    @Test
    fun `heart rate takes the place of the stroke rate curve`() {
        assertEquals(Metric.HEART_RATE to 141.0, secondCurve(view(140, 141.0)))
    }

    @Test
    fun `stroke rate is shown without recent heart rate`() {
        assertEquals(Metric.SPM to 22.0, secondCurve(view(null, null)))
        assertEquals(Metric.SPM to 22.0, secondCurve(view(null, 141.0)))
    }
}
