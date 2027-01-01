package io.a6.rowingbridge.session

import io.a6.rowingbridge.rower.ForceCurve

const val SPLIT_METERS = 500

/** One stroke; the latest one keeps updating until the next begins. */
data class Stroke(
    val number: Int,
    val spm: Double,
    val watts: Double,
)

/** 500 m of the session; the last split of a finished session may be shorter. */
data class Split(
    val index: Int,
    val fromM: Int,
    val toM: Double,
    val timeSec: Double,
    val paceSec: Double,
    val spm: Double,
    val watts: Double,
    val partial: Boolean = false,
)

/** One point of the time series. [paceSec] is null while the rower is halted. */
data class Sample(
    val timeSec: Double,
    val distanceM: Double,
    val paceSec: Double?,
    val spm: Double,
    val watts: Double,
    val heartRate: Int? = null,
)

/** A maximum and when it happened. */
data class Peak(
    val value: Double,
    val timeSec: Double,
    val distanceM: Double,
)

data class SteadyStretch(
    val fromSec: Double,
    val toSec: Double,
    val fromM: Double,
    val toM: Double,
    val paceSec: Double,
)

/** Snapshot of the running session for the UI. Paces are 0 when unknown. */
data class LiveView(
    val elapsedSec: Double = 0.0,
    val distanceM: Double = 0.0,
    val strokes: Int = 0,
    val paceSec: Double = 0.0,
    val spm: Double = 0.0,
    val watts: Double = 0.0,
    val strokeLengthM: Double = 0.0,
    val kcal: Double = 0.0,
    val avgWatts: Double = 0.0,
    val avgPaceSec: Double = 0.0,
    val avgSpm: Double = 0.0,
    val maxWatts: Double = 0.0,
    val maxSpm: Double = 0.0,
    val heartRate: Int? = null,
    val heartRateSeen: Boolean = false,
    val avgHeartRate: Double? = null,
    val splits: List<Split> = emptyList(),
    val currentSplitPaceSec: Double = 0.0,
    val recentStrokes: List<Stroke> = emptyList(),
    /** The last [SessionTracker.RECENT_SECONDS] of the series. */
    val recentSamples: List<Sample> = emptyList(),
    val forceCurve: ForceCurve? = null,
    val previousForceCurve: ForceCurve? = null,
)

/** Frozen result of a finished session. */
data class SessionResult(
    val startedAtMs: Long,
    val endedAtMs: Long,
    val timeSec: Double,
    val distanceM: Double,
    val strokes: Int,
    val kcal: Double,
    val avgPaceSec: Double,
    val avgSpm: Double,
    val avgWatts: Double,
    val spmDeviation: Double,
    val splits: List<Split>,
    val fastestSplit: Split?,
    val slowestSplit: Split?,
    val maxWatts: Peak?,
    val maxSpm: Peak?,
    val steady: SteadyStretch?,
    val samples: List<Sample>,
    val avgHeartRate: Int? = null,
    val maxHeartRate: Int? = null,
)
