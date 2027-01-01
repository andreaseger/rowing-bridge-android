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
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    @Test
    fun `draws a device number on the first start and keeps it`() {
        val numbers =
            List(20) {
                val preferences = FakePreferences()
                val number =
                    SettingsStore(preferences)
                        .settings.value.ant.deviceNumber
                assertEquals(
                    number,
                    SettingsStore(preferences)
                        .settings.value.ant.deviceNumber,
                )
                number
            }
        assertTrue(numbers.all { it in 1..0xffff })
        assertTrue(numbers.distinct().size > 1)
    }

    @Test
    fun `an update keeps the device number and replaces only the old default manufacturer`() {
        fun updated(manufacturer: Int) =
            SettingsStore(FakePreferences("ant.device" to 13555, "ant.manufacturer" to manufacturer))
                .settings.value.ant

        assertEquals(13555, updated(1).deviceNumber)
        assertEquals(255, updated(1).manufacturerId)
        assertEquals(118, updated(118).manufacturerId)
    }

    @Test
    fun `keeps the network key and a manufacturer chosen later`() {
        val preferences = FakePreferences()
        SettingsStore(preferences).update {
            it.copy(ant = it.ant.copy(manufacturerId = 1, networkKey = "0123456789abcdef"))
        }

        val ant = SettingsStore(preferences).settings.value.ant
        assertEquals(1, ant.manufacturerId)
        assertEquals("0123456789abcdef", ant.networkKey)
    }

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
