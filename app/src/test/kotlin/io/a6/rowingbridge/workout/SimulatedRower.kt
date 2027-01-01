package io.a6.rowingbridge.workout

import kotlin.math.max
import kotlin.math.roundToInt

/** Emits readings several times a second at a steady power and stroke rate. */
class SimulatedRower(
    private val readingsPerSec: Int = 4,
) {
    var timeSec = 0.0
        private set
    var distanceM = 0.0
        private set
    var strokes = 0
        private set
    private var started = false
    private var strokeClock = 0.0

    fun row(
        durationSec: Double,
        watts: Double,
        spm: Double,
        deliver: (Reading) -> Unit,
    ) {
        if (!started) {
            started = true
            deliver(Reading(0.0, 0.0, 0, watts, spm))
        }
        val count = max(1, (durationSec * readingsPerSec).roundToInt())
        val dt = durationSec / count
        val speed = if (watts > 0) 500.0 / wattsToPace(watts) else 0.0
        repeat(count) {
            timeSec += dt
            distanceM += speed * dt
            if (spm > 0) {
                strokeClock += spm * dt / 60.0
                if (strokeClock >= 1.0) {
                    strokeClock -= 1.0
                    strokes++
                }
            }
            deliver(Reading(timeSec, distanceM, strokes, watts, spm))
        }
    }
}
