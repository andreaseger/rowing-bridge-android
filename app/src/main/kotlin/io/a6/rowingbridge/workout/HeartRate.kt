package io.a6.rowingbridge.workout

import io.a6.rowingbridge.session.Sample

data class MaxHeartRate(
    val bpm: Int,
    val tested: Boolean,
)

/** The highest heart rate held for at least five readings in a row. */
fun sustainedMaxHeartRate(samples: List<Sample>): Int? {
    val rates =
        buildList<Int?> {
            for (sample in samples) {
                val rate = sample.heartRate
                when {
                    rate == null -> add(null)
                    rate in MIN_HEART_RATE..MAX_HEART_RATE -> add(rate)
                }
            }
        }
    if (rates.size < SUSTAINED_SAMPLES) return null
    var best: Int? = null
    for (start in 0..rates.size - SUSTAINED_SAMPLES) {
        val window = rates.subList(start, start + SUSTAINED_SAMPLES)
        if (window.any { it == null }) continue
        val lowest = window.minOf { it ?: Int.MAX_VALUE }
        if (best == null || lowest > best) best = lowest
    }
    return best
}

fun maxHeartRate(
    coach: Coach,
    benchmarks: Benchmarks,
): MaxHeartRate? {
    val attempts = benchmarks.cooper + benchmarks.stepTest
    val bpm =
        (listOfNotNull(coach.maxHeartRate) + attempts.mapNotNull { it.maxHeartRate })
            .maxOrNull()
            ?: return null
    val tested = benchmarks.stepTest.any { it.maxHeartRate != null }
    return MaxHeartRate(bpm, tested)
}

private const val SUSTAINED_SAMPLES = 5
private const val MIN_HEART_RATE = 40
private const val MAX_HEART_RATE = 230
