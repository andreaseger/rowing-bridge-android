package io.a6.rowingbridge.session

import io.a6.rowingbridge.rower.ForceCurve
import io.a6.rowingbridge.rower.Telemetry
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Turns the rower's readings into one session with bounded memory.
 *
 * The clock starts with the first stroke (or a few metres of movement), and
 * everything is counted from there, so old totals on the rower and resets in
 * the middle of a session don't matter.
 */
class SessionTracker {
    /** Changes whenever there is something new to show. */
    var version = 0
        private set

    private val distanceCounter = ResettableCounter()
    private val strokeCounter = ResettableCounter()
    private val kcalCounter = ResettableCounter()

    private var start: Start? = null
    private var anchor: Totals? = null
    private var previous = Totals()
    private var firstMoveMs: Long? = null

    var elapsedSec = 0.0
        private set
    var distanceM = 0.0
        private set
    var strokes = 0
        private set
    private var kcal = 0.0
    private var paceSec = 0.0
    var spm = 0.0
        private set
    var watts = 0.0
        private set
    var heartRate: Int? = null
        set(value) {
            if (field != value) {
                field = value
                if (value != null) heartRateSeen = true
                version++
            }
        }
    private var heartRateSeen = false
    private var strokeLengthM = 0.0
    private var lastMoveSec = 0.0

    private val sessionPower = TimeAverage()
    private val splitPower = TimeAverage()
    private val splits = mutableListOf<Split>()
    private var splitStartSec = 0.0
    private var splitStartStrokes = 0

    private var samples = ArrayList<Sample>()
    private var sampleIntervalSec = 1.0
    private var nextSampleSec = 0.0
    private val recentStrokes = ArrayDeque<Stroke>()

    private var maxWatts: Peak? = null
    private var maxSpm: Peak? = null
    private var curve: ForceCurve? = null
    private var previousCurve: ForceCurve? = null

    val started get() = start != null

    fun add(reading: Telemetry) {
        val totals =
            Totals(
                distanceCounter.update(reading.distanceM),
                strokeCounter.update(reading.strokes?.toDouble()).toInt(),
                kcalCounter.update(reading.kcal),
            )
        val start = start ?: tryStart(reading.timeMs, totals)?.also { start = it }
        if (start == null) {
            previous = totals
            return
        }

        val previousSec = elapsedSec
        val previousDistance = distanceM
        val previousStrokes = strokes

        elapsedSec = max(previousSec, (reading.timeMs - start.timeMs) / 1000.0)
        distanceM = max(0.0, totals.distanceM - start.totals.distanceM)
        strokes = max(0, totals.strokes - start.totals.strokes)
        kcal = max(0.0, totals.kcal - start.totals.kcal)
        paceSec = reading.paceSec?.takeIf { it > 0 && it < MAX_PACE_SEC } ?: 0.0
        spm = max(0.0, reading.strokeRate)
        watts = max(0.0, reading.watts ?: 0.0)
        strokeLengthM = reading.strokeLengthM ?: 0.0

        val step = min(MAX_GAP_SEC, elapsedSec - previousSec)
        sessionPower.add(watts, step)
        splitPower.add(watts, step)

        if (distanceM > previousDistance) {
            closeSplits(previousSec, previousDistance)
            lastMoveSec = elapsedSec
            sessionPower.mark()
            splitPower.mark()
        }

        updateStrokes(isNew = strokes > previousStrokes)
        if (watts > (maxWatts?.value ?: 0.0)) maxWatts = Peak(watts, elapsedSec, distanceM)
        if (spm > (maxSpm?.value ?: 0.0)) maxSpm = Peak(spm, elapsedSec, distanceM)
        addSamples()
        version++
    }

    fun add(forceCurve: ForceCurve) {
        if (!started) return
        previousCurve = curve
        curve = forceCurve
        version++
    }

    fun live(): LiveView {
        val splitMeters = distanceM - splits.size * SPLIT_METERS
        return LiveView(
            elapsedSec = elapsedSec,
            distanceM = distanceM,
            strokes = strokes,
            paceSec = paceSec,
            spm = spm,
            watts = watts,
            strokeLengthM = strokeLengthM,
            kcal = kcal,
            avgWatts = sessionPower.value,
            avgPaceSec = if (distanceM >= 10) elapsedSec / distanceM * SPLIT_METERS else 0.0,
            avgSpm = if (elapsedSec >= 10) strokes / elapsedSec * 60 else 0.0,
            maxWatts = maxWatts?.value ?: 0.0,
            maxSpm = maxSpm?.value ?: 0.0,
            heartRate = heartRate,
            heartRateSeen = heartRateSeen,
            avgHeartRate = samples.mapNotNull { it.heartRate?.toDouble() }.averageOrNull(),
            splits = splits.toList(),
            currentSplitPaceSec =
                if (splitMeters >= 10) (elapsedSec - splitStartSec) / splitMeters * SPLIT_METERS else 0.0,
            recentStrokes = recentStrokes.toList(),
            recentSamples = samples.takeLast((RECENT_SECONDS / sampleIntervalSec).toInt()),
            forceCurve = curve,
            previousForceCurve = previousCurve,
        )
    }

    /** The session up to the last movement; resting before the stop doesn't count. */
    fun finish(): SessionResult {
        val timeSec = if (lastMoveSec > 0) lastMoveSec else elapsedSec
        val allSplits = splits + listOfNotNull(partialSplit(timeSec))
        val fullSplits = splits.toList()
        val series = samples.takeWhile { it.timeSec <= timeSec }
        val heartRates = series.mapNotNull { it.heartRate }
        val startMs = start?.timeMs ?: 0
        return SessionResult(
            startedAtMs = startMs,
            endedAtMs = startMs + (timeSec * 1000).toLong(),
            timeSec = timeSec,
            distanceM = distanceM,
            strokes = strokes,
            kcal = kcal,
            avgPaceSec = if (distanceM > 0) timeSec / distanceM * SPLIT_METERS else 0.0,
            avgSpm = if (timeSec > 0) strokes / timeSec * 60 else 0.0,
            avgWatts = sessionPower.markedValue,
            spmDeviation = deviation(series.filter { it.spm > 0 && it.paceSec != null }.map { it.spm }),
            splits = allSplits,
            fastestSplit = fullSplits.ifEmpty { allSplits }.minByOrNull { it.paceSec },
            slowestSplit = fullSplits.takeIf { it.size > 1 }?.maxByOrNull { it.paceSec },
            maxWatts = maxWatts,
            maxSpm = maxSpm,
            steady = findSteadyStretch(series, sampleIntervalSec),
            samples = series,
            avgHeartRate = heartRates.takeIf { it.isNotEmpty() }?.average()?.roundToInt(),
            maxHeartRate = heartRates.maxOrNull(),
        )
    }

    private fun tryStart(
        nowMs: Long,
        totals: Totals,
    ): Start? {
        val anchor = anchor ?: totals.also { anchor = it }
        // The first readings may jump from zero to the rower's old totals: count from there instead.
        if (totals.distanceM - previous.distanceM > MAX_START_JUMP_M ||
            totals.strokes - previous.strokes > MAX_START_JUMP_STROKES
        ) {
            this.anchor = totals
            firstMoveMs = null
            return null
        }
        if (totals.distanceM > anchor.distanceM && firstMoveMs == null) firstMoveMs = nowMs
        if (totals.strokes <= anchor.strokes && totals.distanceM - anchor.distanceM < START_DISTANCE_M) return null

        val moveMs = firstMoveMs ?: nowMs
        val from = Totals(anchor.distanceM, anchor.strokes, min(previous.kcal, totals.kcal))
        return if (nowMs - moveMs > STALE_MOVE_MS) {
            // That movement was coasting or a pull to wake the rower up.
            Start(nowMs, from.copy(distanceM = previous.distanceM, strokes = previous.strokes))
        } else {
            Start(moveMs, from)
        }
    }

    private fun closeSplits(
        previousSec: Double,
        previousDistance: Double,
    ) {
        while (distanceM >= (splits.size + 1) * SPLIT_METERS) {
            val fromM = splits.size * SPLIT_METERS
            val toM = fromM + SPLIT_METERS
            val fraction = ((toM - previousDistance) / (distanceM - previousDistance)).coerceIn(0.0, 1.0)
            val endSec = previousSec + fraction * (elapsedSec - previousSec)
            val timeSec = max(0.001, endSec - splitStartSec)
            splits +=
                Split(
                    index = splits.size + 1,
                    fromM = fromM,
                    toM = toM.toDouble(),
                    timeSec = timeSec,
                    paceSec = timeSec,
                    spm = (strokes - splitStartStrokes) / timeSec * 60,
                    watts = splitPower.value,
                )
            splitStartSec = endSec
            splitStartStrokes = strokes
            splitPower.reset()
        }
    }

    private fun partialSplit(endSec: Double): Split? {
        val fromM = splits.size * SPLIT_METERS
        val meters = distanceM - fromM
        val timeSec = endSec - splitStartSec
        if (meters < 1 || timeSec <= 0) return null
        return Split(
            index = splits.size + 1,
            fromM = fromM,
            toM = distanceM,
            timeSec = timeSec,
            paceSec = timeSec / meters * SPLIT_METERS,
            spm = (strokes - splitStartStrokes) / timeSec * 60,
            watts = splitPower.markedValue,
            partial = true,
        )
    }

    private fun updateStrokes(isNew: Boolean) {
        if (isNew) {
            recentStrokes += Stroke(strokes, spm, watts)
            if (recentStrokes.size > RECENT_STROKES) recentStrokes.removeFirst()
        } else {
            // SmartRow sends power and rate a few frames after the stroke count.
            val stroke = recentStrokes.removeLastOrNull() ?: return
            recentStrokes +=
                stroke.copy(
                    spm = if (spm > 0) spm else stroke.spm,
                    watts = if (watts > 0) watts else stroke.watts,
                )
        }
    }

    private fun addSamples() {
        while (nextSampleSec <= elapsedSec) {
            samples += Sample(nextSampleSec, distanceM, paceSec.takeIf { it > 0 }, spm, watts, heartRate)
            nextSampleSec += sampleIntervalSec
            if (samples.size > MAX_SAMPLES) halveSamples()
        }
    }

    private fun halveSamples() {
        samples =
            samples.chunked(2).mapTo(ArrayList(MAX_SAMPLES)) { pair ->
                Sample(
                    timeSec = pair.first().timeSec,
                    distanceM = pair.last().distanceM,
                    paceSec = pair.mapNotNull { it.paceSec }.averageOrNull(),
                    spm = pair.map { it.spm }.average(),
                    watts = pair.map { it.watts }.average(),
                    heartRate =
                        pair
                            .mapNotNull { it.heartRate }
                            .takeIf { it.isNotEmpty() }
                            ?.average()
                            ?.roundToInt(),
                )
            }
        sampleIntervalSec *= 2
        nextSampleSec = samples.last().timeSec + sampleIntervalSec
    }

    private data class Totals(
        val distanceM: Double = 0.0,
        val strokes: Int = 0,
        val kcal: Double = 0.0,
    )

    private class Start(
        val timeMs: Long,
        val totals: Totals,
    )

    companion object {
        const val RECENT_STROKES = 30
        const val RECENT_SECONDS = 300

        private const val MAX_SAMPLES = 14_400 // 4 h at 1 Hz
        private const val MAX_GAP_SEC = 2.0
        private const val START_DISTANCE_M = 5
        private const val MAX_START_JUMP_M = 30
        private const val MAX_START_JUMP_STROKES = 3
        private const val STALE_MOVE_MS = 5_000
        private const val MAX_PACE_SEC = 20 * 60
    }
}

/** Makes a rower's total monotonic: when the rower is reset, counting continues from what was there. */
private class ResettableCounter {
    private var base: Double? = null
    private var last = 0.0
    private var accumulated = 0.0

    fun update(raw: Double?): Double {
        val base = base
        if (raw != null) {
            if (base == null) {
                this.base = raw
                last = raw
            } else if (raw >= last) {
                last = raw
            } else if (raw <= last / 2) {
                // A real reset drops to about zero; smaller dips are jitter.
                accumulated += last - base
                this.base = 0.0
                last = raw
            }
        }
        return accumulated + last - (this.base ?: 0.0)
    }
}

/** Time-weighted average that remembers its value at the last [mark]. */
private class TimeAverage {
    private var sum = 0.0
    private var time = 0.0
    private var markedSum = 0.0
    private var markedTime = 0.0

    val value get() = if (time > 0) sum / time else 0.0
    val markedValue get() = if (markedTime > 0) markedSum / markedTime else value

    fun add(
        value: Double,
        seconds: Double,
    ) {
        sum += value * seconds
        time += seconds
    }

    fun mark() {
        markedSum = sum
        markedTime = time
    }

    fun reset() {
        sum = 0.0
        time = 0.0
        mark()
    }
}

private const val STEADY_BUCKET_SEC = 5
const val STEADY_TOLERANCE_SEC = 4

/** The longest run of 5 s buckets whose pace stays within ±4 s of the run's first bucket. */
internal fun findSteadyStretch(
    samples: List<Sample>,
    intervalSec: Double,
): SteadyStretch? {
    val perBucket = max(1, (STEADY_BUCKET_SEC / intervalSec).toInt())
    val paces = samples.chunked(perBucket) { bucket -> bucket.mapNotNull { it.paceSec }.averageOrNull() }
    var best = IntRange.EMPTY
    for (first in paces.indices) {
        val base = paces[first] ?: continue
        var last = first
        while (paces.getOrNull(last + 1)?.let { abs(it - base) <= STEADY_TOLERANCE_SEC } == true) last++
        if (last - first > best.last - best.first) best = first..last
    }
    if (best.last <= best.first) return null
    val from = best.first * perBucket
    val to = min(samples.lastIndex, (best.last + 1) * perBucket - 1)
    return SteadyStretch(
        fromSec = samples[from].timeSec,
        toSec = samples[to].timeSec + intervalSec,
        fromM = samples[max(0, from - 1)].distanceM,
        toM = samples[to].distanceM,
        paceSec = paces.slice(best).filterNotNull().average(),
    )
}

private fun List<Double>.averageOrNull(): Double? = if (isEmpty()) null else average()

private fun deviation(values: List<Double>): Double {
    val mean = values.averageOrNull() ?: return 0.0
    return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
}
