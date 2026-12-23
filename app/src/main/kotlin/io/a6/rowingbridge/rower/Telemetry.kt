package io.a6.rowingbridge.rower

/** One reading from the rower. Null means the value is not known yet or was not part of the frame. */
data class Telemetry(
    val timeMs: Long,
    val strokeRate: Double = 0.0,
    val strokes: Int? = null,
    val distanceM: Double? = null,
    /** Seconds per 500 m, 0 while halted. */
    val paceSec: Double? = null,
    val watts: Double? = null,
    val kcal: Double? = null,
    val strokeLengthM: Double? = null,
)

/** Force over the [FORCE_POSITIONS] handle positions of one stroke. */
class ForceCurve(
    val values: List<Int>,
) {
    val peak = values.max()
}

const val FORCE_POSITIONS = 24

sealed interface RowerEvent {
    data class Reading(
        val telemetry: Telemetry,
    ) : RowerEvent

    data class Force(
        val curve: ForceCurve,
    ) : RowerEvent

    /** The untouched frame, for recordings. */
    data class Raw(
        val timeMs: Long,
        val frame: String,
    ) : RowerEvent
}
