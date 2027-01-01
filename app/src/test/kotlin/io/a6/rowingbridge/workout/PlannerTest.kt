package io.a6.rowingbridge.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PlannerTest {
    private val abilities =
        listOf(
            Abilities(70.0, 100.0),
            Abilities(112.0, 150.0),
            Abilities(120.0, 180.0),
            Abilities(150.0, 220.0),
            Abilities(200.0, 300.0),
        )

    @Test
    fun `pace and watts convert both ways`() {
        for (watts in listOf(50.0, 100.0, 150.0, 250.0, 400.0)) {
            assertEquals(watts, paceToWatts(wattsToPace(watts)), 1e-9)
        }
        assertEquals(150.0, paceToWatts(500.0 * kotlin.math.cbrt(2.8 / 150.0)), 1e-9)
    }

    @Test
    fun `rejects goals outside the supported ranges`() {
        val failDistance = listOf(1_999, 30_001)
        for (meters in failDistance) {
            runCatching { plan(WorkoutType.STEADY, Goal.Distance(meters), abilities.first()) }.let {
                assertTrue("$meters m should be rejected", it.isFailure)
            }
        }
        val failTime = listOf(599, 7_201)
        for (seconds in failTime) {
            runCatching { plan(WorkoutType.STEADY, Goal.Time(seconds), abilities.first()) }.let {
                assertTrue("$seconds s should be rejected", it.isFailure)
            }
        }
    }

    @Test
    fun `plans the whole grid sensibly`() {
        val goals =
            (2_000..30_000 step 500).map { Goal.Distance(it) } +
                (10..120 step 5).map { Goal.Time(it * 60) }
        for (type in WorkoutType.entries) {
            for (goal in goals) {
                for (ability in abilities) {
                    val workout = plan(type, goal, ability)
                    assertPlan(workout, type, goal)
                }
            }
        }
    }

    @Test
    fun `30 minute steady plan uses the warm up and cooldown tables`() {
        val workout = plan(WorkoutType.STEADY, Goal.Time(30 * 60), Abilities(150.0, 220.0))
        val warm = workout.steps.takeWhile { it.kind == StepKind.WARM_UP }
        val cool = workout.steps.takeLastWhile { it.kind == StepKind.COOLDOWN }
        assertEquals(3, warm.size)
        assertEquals(420.0, warm.sumOf { (it.end as StepEnd.Time).seconds }, 15.0 * warm.size)
        assertEquals(2, cool.size)
        assertEquals(StepEnd.Goal(60.0), cool.last().end)
        val work = workout.steps.filter { it.kind == StepKind.WORK }
        assertEquals(1, work.size)
        assertEquals(150.0, work.single().target.watts, 1e-9)
        assertEquals(20, work.single().target.spm)
    }

    @Test
    fun `leftover time over three minutes becomes a steady step`() {
        val workout = plan(WorkoutType.RATE_LADDER, Goal.Time(45 * 60), Abilities(150.0, 220.0))
        val steady = workout.steps.filter { it.kind == StepKind.STEADY }
        assertEquals(1, steady.size)
        assertTrue((steady.single().end as StepEnd.Time).seconds >= 180.0)
        assertTrue(steady.single().target.watts > 0)
    }

    @Test
    fun `very short ladder shortens the block proportionally`() {
        val workout = plan(WorkoutType.RATE_LADDER, Goal.Distance(2_000), Abilities(400.0, 500.0))
        val work = workout.steps.filter { it.kind == StepKind.WORK }
        assertEquals(3, work.size)
        assertTrue(work.all { it.judgedBy == Measure.RATE })
        assertTrue(work.all { (it.end as StepEnd.Distance).meters > 0 })
    }

    @Test
    fun `pace conversion is positive for positive inputs`() {
        for (watts in 10..500) {
            val pace = wattsToPace(watts.toDouble())
            assertTrue(abs(paceToWatts(pace) - watts) < 1e-6)
        }
    }

    private fun assertPlan(
        workout: Workout,
        type: WorkoutType,
        goal: Goal,
    ) {
        assertEquals(type, workout.type)
        assertEquals(goal, workout.goal)
        assertTrue(workout.steps.isNotEmpty())
        assertEquals(StepKind.WARM_UP, workout.steps.first().kind)
        assertEquals(StepKind.COOLDOWN, workout.steps.last().kind)
        for (step in workout.steps) {
            when (val end = step.end) {
                is StepEnd.Distance -> assertTrue("${end.meters} m", end.meters >= 50.0)
                is StepEnd.Time -> assertTrue("${end.seconds} s", end.seconds >= 15.0)
                is StepEnd.Goal -> assertTrue("${end.minSeconds} s", end.minSeconds >= 60.0)
            }
            assertTrue(step.target.watts > 0)
            assertTrue(step.target.spm > 0)
        }
        when (goal) {
            is Goal.Distance -> {
                assertTrue(workout.steps.all { it.end is StepEnd.Distance })
                val sum = workout.steps.sumOf { (it.end as StepEnd.Distance).meters }
                assertEquals(goal.meters.toDouble(), sum, 1e-9)
                val cooldown =
                    workout.steps
                        .filter { it.kind == StepKind.COOLDOWN }
                        .sumOf { (it.end as StepEnd.Distance).meters / 500 * wattsToPace(it.target.watts) }
                assertTrue("$type $goal: cooldown of $cooldown s", cooldown in 90.0..480.0)
            }

            is Goal.Time -> {
                assertEquals(StepEnd.Goal(60.0), workout.steps.last().end)
                for (step in workout.steps.dropLast(1)) {
                    if (type == WorkoutType.REPEATS_500 && step.kind == StepKind.WORK) {
                        assertEquals(StepEnd.Distance(500.0), step.end)
                    } else {
                        val seconds = (step.end as StepEnd.Time).seconds
                        assertEquals(0.0, seconds % 15.0, 1e-9)
                    }
                }
            }
        }
        val work = workout.steps.filter { it.kind == StepKind.WORK }
        assertTrue(work.isNotEmpty())
        when (type) {
            WorkoutType.STEADY -> {
                assertEquals(1, work.size)
                assertTrue(work.single().judgedBy == Measure.POWER)
            }

            WorkoutType.RATE_LADDER -> {
                assertEquals(0, work.size % 3)
                assertTrue(work.all { it.judgedBy == Measure.RATE })
            }

            WorkoutType.REPEATS_500 -> {
                assertTrue("${work.size} repeats", work.size in 1..Planner.MAX_REPEATS)
                assertTrue(
                    work.all {
                        it.target.spm == 26 && it.end == StepEnd.Distance(500.0)
                    },
                )
            }
        }
        val rest = workout.steps.filter { it.kind == StepKind.EASY }
        if (type == WorkoutType.RATE_LADDER) {
            assertEquals((work.size / 3 - 1).coerceAtLeast(0), rest.size)
        }
        if (type == WorkoutType.REPEATS_500) {
            assertEquals((work.size - 1).coerceAtLeast(0), rest.size)
        }
    }
}
