package io.a6.rowingbridge.workout

import io.a6.rowingbridge.session.Sample
import io.a6.rowingbridge.session.SavedSession
import kotlin.math.max

/** What recent sessions say about the person rowing, all values optional. */
data class Profile(
    val steadyWatts: Double? = null,
    val best500PaceSec: Double? = null,
    val bestMinuteWatts: Double? = null,
    val usualSpm: Double? = null,
    val sessions: Int = 0,
)

const val PROFILE_SESSIONS = 10

private const val MIN_PLAUSIBLE_PACE_SEC = 60.0
private const val MAX_PLAUSIBLE_PACE_SEC = 300.0
private const val MAX_PLAUSIBLE_WATTS = 1000.0
private const val STEADY_SKIP_OVER_SEC = 360.0
private const val STEADY_SKIP_SEC = 120.0
private const val WINDOW_500_M = 500.0
private const val MINUTE_SEC = 60.0

private const val DEFAULT_STEADY_SHARE = 0.8
private const val INTERVAL_FROM_BEST_500 = 0.92
private const val INTERVAL_FROM_BEST_MINUTE = 0.9
private const val DEFAULT_INTERVAL_SHARE = 1.3
private const val MIN_INTERVAL_SHARE = 1.15
private const val MAX_INTERVAL_SHARE = 1.8

/** Learns from the newest [PROFILE_SESSIONS] [sessions], newest first. */
fun learnProfile(sessions: List<SavedSession>): Profile {
    val recent = sessions.take(PROFILE_SESSIONS)
    if (recent.isEmpty()) return Profile()
    val steady = recent.mapNotNull(::steadyWattsOf).medianOrNull()
    val best500 = recent.mapNotNull(::best500PaceOf).minOrNull()
    val bestMinute = recent.mapNotNull(::bestMinuteWattsOf).maxOrNull()
    val spm = recent.mapNotNull(::usualSpmOf).medianOrNull()
    return Profile(
        steadyWatts = steady,
        best500PaceSec = best500,
        bestMinuteWatts = bestMinute,
        usualSpm = spm,
        sessions = recent.size,
    )
}

fun Profile.abilities(targetPaceSec: Int): Abilities {
    val targetWatts = paceToWatts(targetPaceSec.toDouble())
    val steady = plausibleWatts(steadyWatts) ?: (DEFAULT_STEADY_SHARE * targetWatts)
    val intervalFromHistory =
        listOfNotNull(
            plausiblePace(best500PaceSec)?.let { INTERVAL_FROM_BEST_500 * paceToWatts(it) },
            plausibleWatts(bestMinuteWatts)?.let { INTERVAL_FROM_BEST_MINUTE * it },
        ).minOrNull()
    val interval =
        (intervalFromHistory ?: (DEFAULT_INTERVAL_SHARE * steady)).coerceIn(
            MIN_INTERVAL_SHARE * steady,
            MAX_INTERVAL_SHARE * steady,
        )
    return Abilities(steady, interval)
}

private fun steadyWattsOf(session: SavedSession): Double? {
    val result = session.result
    val skipStart = result.timeSec > STEADY_SKIP_OVER_SEC
    val watts =
        result.samples
            .filter { sample ->
                sample.paceSec != null &&
                    sample.watts > 0 &&
                    sample.watts <= MAX_PLAUSIBLE_WATTS &&
                    (!skipStart || sample.timeSec >= STEADY_SKIP_SEC)
            }.map { it.watts }
    return plausibleWatts(watts.medianOrNull())
}

private fun best500PaceOf(session: SavedSession): Double? = fastest500Pace(session.result.samples)

private fun bestMinuteWattsOf(session: SavedSession): Double? {
    val result = session.result
    val raw =
        result.samples
            .filter { it.timeSec.isFinite() && it.watts.isFinite() && it.watts >= 0 && it.watts <= MAX_PLAUSIBLE_WATTS }
            .sortedBy { it.timeSec }
    if (raw.isEmpty()) return null
    val samples = removeIsolatedOutliers(raw)
    val end = max(result.timeSec, samples.last().timeSec)
    if (end - samples.first().timeSec < MINUTE_SEC) return null
    val points = powerPoints(samples, end)
    if (points.size < 2) return null
    return plausibleWatts(maxMinuteAverage(points))
}

private fun usualSpmOf(session: SavedSession): Double? = session.result.avgSpm.takeIf { it.isFinite() && it > 0 }

/** A 3-point median removes spikes of a single sample without changing steady stretches. */
private fun removeIsolatedOutliers(samples: List<Sample>): List<Sample> {
    if (samples.size < 3) return samples
    return samples.mapIndexed { index, sample ->
        if (index == 0 || index == samples.lastIndex) {
            sample
        } else {
            sample.copy(
                watts = listOf(samples[index - 1].watts, sample.watts, samples[index + 1].watts).median(),
            )
        }
    }
}

private data class PowerPoint(
    val timeSec: Double,
    val watts: Double,
)

private fun powerPoints(
    samples: List<Sample>,
    endSec: Double,
): List<PowerPoint> {
    val points = mutableListOf<PowerPoint>()
    for (sample in samples) {
        if (points.isNotEmpty() && sample.timeSec <= points.last().timeSec) continue
        points += PowerPoint(sample.timeSec, sample.watts)
    }
    if (points.isEmpty()) return emptyList()
    if (points.last().timeSec < endSec) points += PowerPoint(endSec, points.last().watts)
    return points
}

private fun maxMinuteAverage(points: List<PowerPoint>): Double {
    val prefix = DoubleArray(points.size)
    for (index in 1 until points.size) {
        val dt = points[index].timeSec - points[index - 1].timeSec
        prefix[index] =
            prefix[index - 1] + (points[index - 1].watts + points[index].watts) / 2 * dt
    }

    fun integralAt(x: Double): Double {
        if (x <= points.first().timeSec) return 0.0
        if (x >= points.last().timeSec) return prefix.last()
        var low = 0
        var high = points.lastIndex
        while (low + 1 < high) {
            val middle = (low + high) / 2
            if (points[middle].timeSec <= x) low = middle else high = middle
        }
        val from = points[low]
        val to = points[high]
        val dt = x - from.timeSec
        val slope =
            if (to.timeSec > from.timeSec) {
                (to.watts - from.watts) / (to.timeSec - from.timeSec)
            } else {
                0.0
            }
        val wattsAt = from.watts + slope * dt
        return prefix[low] + (from.watts + wattsAt) / 2 * dt
    }

    val firstStart = points.first().timeSec
    val lastStart = points.last().timeSec - MINUTE_SEC
    val starts = mutableListOf(firstStart, lastStart)
    for (point in points) {
        if (point.timeSec >= firstStart && point.timeSec <= lastStart) starts += point.timeSec
        val shifted = point.timeSec - MINUTE_SEC
        if (shifted >= firstStart && shifted <= lastStart) starts += shifted
    }
    var best = 0.0
    for (start in starts) {
        val average = (integralAt(start + MINUTE_SEC) - integralAt(start)) / MINUTE_SEC
        if (average > best) best = average
    }
    return best
}

private data class DistancePoint(
    val timeSec: Double,
    val distanceM: Double,
)

/** Fastest 500 m window between samples, with linear interpolation at both ends. */
private fun fastest500Pace(samples: List<Sample>): Double? {
    val points = mutableListOf<DistancePoint>()
    for (sample in samples) {
        if (!sample.timeSec.isFinite() || !sample.distanceM.isFinite()) continue
        if (points.isNotEmpty() && sample.timeSec <= points.last().timeSec) continue
        val distance = max(sample.distanceM, points.lastOrNull()?.distanceM ?: sample.distanceM)
        points += DistancePoint(sample.timeSec, distance)
    }
    if (points.size < 2) return null
    var best: Double? = null

    fun consider(duration: Double) {
        val pace = plausiblePace(duration) ?: return
        if (best == null || pace < best!!) best = pace
    }

    var end = 0
    for (start in points.indices) {
        val target = points[start].distanceM + WINDOW_500_M
        while (end < points.size && points[end].distanceM < target) end++
        if (end >= points.size) break
        if (end == 0) continue
        val before = points[end - 1]
        val after = points[end]
        val endTime =
            if (after.distanceM == target) {
                after.timeSec
            } else if (after.distanceM > before.distanceM) {
                val fraction = (target - before.distanceM) / (after.distanceM - before.distanceM)
                before.timeSec + fraction * (after.timeSec - before.timeSec)
            } else {
                null
            }
        if (endTime != null) consider(endTime - points[start].timeSec)
    }

    var first = 0
    for (last in points.indices) {
        val target = points[last].distanceM - WINDOW_500_M
        if (target < points.first().distanceM) continue
        while (first < points.size && points[first].distanceM < target) first++
        if (first >= points.size) break
        val startTime =
            if (points[first].distanceM == target) {
                points[first].timeSec
            } else if (first > 0 && points[first].distanceM > points[first - 1].distanceM) {
                val before = points[first - 1]
                val after = points[first]
                val fraction = (target - before.distanceM) / (after.distanceM - before.distanceM)
                before.timeSec + fraction * (after.timeSec - before.timeSec)
            } else {
                null
            }
        if (startTime != null) consider(points[last].timeSec - startTime)
    }
    return best
}

private fun plausiblePace(value: Double?): Double? =
    value?.takeIf { it.isFinite() && it in MIN_PLAUSIBLE_PACE_SEC..MAX_PLAUSIBLE_PACE_SEC }

private fun plausibleWatts(value: Double?): Double? =
    value?.takeIf { it.isFinite() && it > 0 && it <= MAX_PLAUSIBLE_WATTS }

private fun List<Double>.median(): Double {
    val sorted = sorted()
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 1) {
        sorted[middle]
    } else {
        (sorted[middle - 1] + sorted[middle]) / 2
    }
}

private fun List<Double>.medianOrNull(): Double? = takeIf { it.isNotEmpty() }?.median()
