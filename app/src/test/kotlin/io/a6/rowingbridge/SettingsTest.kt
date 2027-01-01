package io.a6.rowingbridge

import io.a6.rowingbridge.session.SessionStore
import io.a6.rowingbridge.workout.Abilities
import io.a6.rowingbridge.workout.Goal
import io.a6.rowingbridge.workout.Measure
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.StepRecord
import io.a6.rowingbridge.workout.Target
import io.a6.rowingbridge.workout.WorkoutRecord
import io.a6.rowingbridge.workout.WorkoutType
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsTest {
    private fun record(type: WorkoutType) =
        WorkoutRecord(
            type = type,
            goal = Goal.Distance(5_000),
            abilities = Abilities(150.0, 220.0),
            steps =
                listOf(
                    StepRecord(
                        kind = StepKind.WORK,
                        target = Target(150.0, 24),
                        judgedBy = Measure.POWER,
                        startSec = 0.0,
                        endSec = 100.0,
                        startM = 0.0,
                        endM = 500.0,
                        complete = true,
                        inChannel = 1.0,
                        above = 0.0,
                        avgWatts = 150.0,
                        avgSpm = 24.0,
                    ),
                ),
            plannedWorkSteps = 1,
        )

    @Test
    fun `saving a long guided workout resets only its own adjustment`() {
        val planning =
            Planning(
                adjustments =
                    mapOf(
                        WorkoutType.STEADY to 6,
                        WorkoutType.REPEATS_500 to -3,
                    ),
            )

        val saved = planning.afterWorkoutSaved(record(WorkoutType.STEADY), SessionStore.MIN_SESSION_SEC)

        assertEquals(0, saved.adjustment(WorkoutType.STEADY))
        assertEquals(-3, saved.adjustment(WorkoutType.REPEATS_500))
    }

    @Test
    fun `short, plain or missing workouts leave adjustments alone`() {
        val planning = Planning(adjustments = mapOf(WorkoutType.STEADY to 6))

        assertEquals(
            planning,
            planning.afterWorkoutSaved(record(WorkoutType.STEADY), SessionStore.MIN_SESSION_SEC - 0.001),
        )
        assertEquals(planning, planning.afterWorkoutSaved(null, 600.0))
        assertEquals(
            6,
            planning.afterWorkoutSaved(record(WorkoutType.RATE_LADDER), 600.0).adjustment(WorkoutType.STEADY),
        )
    }
}
