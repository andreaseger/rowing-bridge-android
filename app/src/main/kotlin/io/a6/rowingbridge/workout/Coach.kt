package io.a6.rowingbridge.workout

import io.a6.rowingbridge.session.SavedSession
import kotlin.math.max

data class Coach(
    val profile: Profile = Profile(),
    val last: Map<WorkoutType, LastWorkout> = emptyMap(),
    val maxHeartRate: Int? = null,
)

data class LastWorkout(
    val record: WorkoutRecord,
    val effort: Int?,
)

data class Suggestion(
    val abilities: Abilities,
    /** Null without an earlier workout of that type. */
    val tuning: Tuning?,
)

fun Coach.suggest(
    type: WorkoutType,
    targetPaceSec: Int,
    maxHeartRate: Int? = this.maxHeartRate,
): Suggestion {
    val last = last[type] ?: return Suggestion(profile.abilities(targetPaceSec), null)
    val tuning = tuning(last.record, last.effort, maxHeartRate)
    val base = last.record.abilities
    val factor = 1.0 + tuning.percent / PERCENT
    val abilities =
        if (intervals(type)) {
            val intervalWatts = max(base.intervalWatts * factor, base.steadyWatts * MIN_INTERVAL_SHARE)
            Abilities(base.steadyWatts, intervalWatts)
        } else {
            val steadyWatts = base.steadyWatts * factor
            Abilities(steadyWatts, max(base.intervalWatts, steadyWatts * MIN_INTERVAL_SHARE))
        }
    return Suggestion(abilities, tuning)
}

fun learnCoach(sessions: Sequence<SavedSession>): Coach {
    val last = mutableMapOf<WorkoutType, LastWorkout>()
    val plain = mutableListOf<SavedSession>()
    val fallback = mutableListOf<SavedSession>()
    var sawPlain = false
    var read = 0
    var maxHeartRate: Int? = null
    val iterator = sessions.iterator()
    while (read < COACH_SESSIONS && iterator.hasNext()) {
        val session = iterator.next()
        read++
        sustainedMaxHeartRate(session.result.samples)?.let { maxHeartRate = maxOf(maxHeartRate ?: it, it) }
        val workout = session.workout
        if (workout == null) {
            if (!sawPlain) {
                sawPlain = true
                fallback.clear()
            }
            if (plain.size < PROFILE_SESSIONS) plain += session
        } else if (!workout.type.benchmark) {
            if (workout.type !in last) last[workout.type] = LastWorkout(workout, session.effort)
            if (!sawPlain && fallback.size < PROFILE_SESSIONS) fallback += session
        }
    }
    val learned = if (sawPlain) plain else fallback
    return Coach(learnProfile(learned), last, maxHeartRate)
}

private const val COACH_SESSIONS = 50
private const val PERCENT = 100.0
private const val MIN_INTERVAL_SHARE = 1.1
