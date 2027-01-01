package io.a6.rowingbridge.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        for (type in WorkoutType.entries.filterNot { it.benchmark }) {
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
                is StepEnd.Distance -> assertTrue("${end.meters} m", end.meters >= 10.0)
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
                    if (step.end is StepEnd.Distance) {
                        assertTrue("$type $goal", step.end.meters >= 10.0)
                    } else {
                        val seconds = (step.end as StepEnd.Time).seconds
                        assertEquals("$type $goal ${step.kind} $seconds", 0.0, seconds % 15.0, 1e-9)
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

            WorkoutType.PYRAMID -> {
                assertTrue(work.all { it.end is StepEnd.Distance })
            }

            WorkoutType.SPRINTS -> {
                assertTrue(work.all { it.target.spm == 30 })
            }

            WorkoutType.SURPRISE -> {
                assertTrue(work.isNotEmpty())
            }

            else -> {
                error("not a plan type")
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

    @Test
    fun `pyramid pieces get longer and slower and then mirror back`() {
        val workout = plan(WorkoutType.PYRAMID, Goal.Time(60 * 60), Abilities(150.0, 220.0))
        val work = workout.steps.filter { it.kind == StepKind.WORK }
        assertEquals(
            listOf(250.0, 500.0, 750.0, 1000.0, 750.0, 500.0, 250.0),
            work.map { (it.end as StepEnd.Distance).meters },
        )
        assertEquals(listOf(28, 26, 24, 24, 24, 26, 28), work.map { it.target.spm })
        listOf(1.05, 1.0, 0.92, 0.88).forEachIndexed { index, share ->
            assertEquals(share * 220.0, work[index].target.watts, 1e-9)
        }
        val rests = workout.steps.filter { it.kind == StepKind.EASY }
        assertEquals(6, rests.size)
        assertTrue(rests.all { (it.end as StepEnd.Distance).meters == 200.0 })
        assertTrue(workout.steps.any { it.kind == StepKind.STEADY })
    }

    @Test
    fun `pyramid grows with the goal instead of starting with a steady block`() {
        val goals = (10..40 step 5).map { Goal.Time(it * 60) } + (3_000..8_000 step 500).map { Goal.Distance(it) }
        for (goal in goals) {
            val steps = plan(WorkoutType.PYRAMID, goal, Abilities(110.0, 150.0)).steps
            val distances = steps.filter { it.kind == StepKind.WORK }.map { (it.end as StepEnd.Distance).meters }
            assertEquals("$goal", distances, distances.reversed())
            assertTrue("$goal $distances", distances.size >= 3)
            assertTrue("$goal $distances", steps.none { it.kind == StepKind.STEADY })
        }
    }

    @Test
    fun `sprints puts sets of eight with two minute breaks and shortens a short goal`() {
        val workout = plan(WorkoutType.SPRINTS, Goal.Time(30 * 60), Abilities(150.0, 220.0))
        val work = workout.steps.filter { it.kind == StepKind.WORK }
        assertEquals(16, work.size)
        assertTrue(work.all { it.target.spm == 30 && it.end == StepEnd.Time(30.0) })
        assertEquals(1.15 * 220.0, work.first().target.watts, 1e-9)
        val longRests =
            workout.steps.filter { it.kind == StepKind.EASY && (it.end as StepEnd.Time).seconds >= 120.0 }
        assertEquals(1, longRests.size)
        assertEquals(StepEnd.Time(120.0), longRests.single().end)

        val short = plan(WorkoutType.SPRINTS, Goal.Time(10 * 60), Abilities(150.0, 220.0))
        val shortWork = short.steps.filter { it.kind == StepKind.WORK }
        assertTrue(shortWork.size in 4..7)
        assertTrue(shortWork.all { it.end == StepEnd.Time(30.0) })
    }

    @Test
    fun `sprint steps round to ten metres for a distance goal`() {
        val workout = plan(WorkoutType.SPRINTS, Goal.Distance(5_000), Abilities(150.0, 220.0))
        val work = workout.steps.filter { it.kind == StepKind.WORK }
        assertTrue(work.isNotEmpty())
        assertTrue(work.all { (it.end as StepEnd.Distance).meters % 10.0 == 0.0 })
        val sum = workout.steps.sumOf { (it.end as StepEnd.Distance).meters }
        assertEquals(5_000.0, sum, 1e-9)
    }

    @Test
    fun `surprise is seeded and avoids equal neighbours`() {
        val abilities = Abilities(150.0, 220.0)
        val plans =
            (0L..4L).map { seed ->
                val first = plan(WorkoutType.SURPRISE, Goal.Time(30 * 60), abilities, seed)
                val second = plan(WorkoutType.SURPRISE, Goal.Time(30 * 60), abilities, seed)
                assertEquals(first, second)
                assertTrue(first.steps.any { it.kind == StepKind.WORK })
                assertTrue(first.steps.zipWithNext().none { (a, b) -> a == b })
                first
            }
        assertTrue(plans.distinct().size > 1)
    }

    @Test
    fun `cooper test has seven minute warm up one twelve minute piece and four minute cooldown`() {
        assertTrue(WorkoutType.COOPER.benchmark)
        assertTrue(WorkoutType.STEP_TEST.benchmark)
        assertFalse(WorkoutType.STEADY.benchmark)
        val abilities = Abilities(150.0, 220.0)
        assertTrue(
            runCatching { plan(WorkoutType.COOPER, Goal.Time(30 * 60), abilities) }.isFailure,
        )
        val workout = cooperTest(200.0, abilities)
        assertEquals(WorkoutType.COOPER, workout.type)
        val warm = workout.steps.takeWhile { it.kind == StepKind.WARM_UP }
        assertEquals(5, warm.size)
        assertEquals(420.0, warm.sumOf { (it.end as StepEnd.Time).seconds }, 1e-9)
        assertTrue(warm[0].target.watts < warm[1].target.watts)
        assertTrue(warm[1].target.watts < warm[2].target.watts)
        val work = workout.steps.filter { it.kind == StepKind.WORK }
        assertEquals(1, work.size)
        assertEquals(StepEnd.Time(720.0), work.single().end)
        assertEquals(Target(200.0, 26), work.single().target)
        assertEquals(Measure.POWER, work.single().judgedBy)
        val cooldown = workout.steps.takeLastWhile { it.kind == StepKind.COOLDOWN }
        assertEquals(2, cooldown.size)
        assertEquals(240.0, cooldown.sumOf { (it.end as StepEnd.Time).seconds }, 1e-9)
        assertTrue(cooldown.all { it.end is StepEnd.Time })
        val total = workout.steps.sumOf { (it.end as StepEnd.Time).seconds }
        val goal = workout.goal as Goal.Time
        assertEquals(total, goal.seconds.toDouble(), 1e-6)
    }

    @Test
    fun `step test has rising rate steps and exact total`() {
        val abilities = Abilities(150.0, 220.0)
        val watts = stepTestWatts(abilities)
        assertEquals(8, watts.size)
        assertEquals(90.0, watts.first(), 1e-9)
        assertEquals(295.0, watts.last(), 1e-9)
        for (index in 1 until watts.size) {
            assertTrue(watts[index] >= watts[index - 1] + 5.0)
        }
        val workout = stepTest(watts, abilities)
        assertEquals(WorkoutType.STEP_TEST, workout.type)
        val warm = workout.steps.first()
        assertEquals(StepKind.WARM_UP, warm.kind)
        assertEquals(StepEnd.Time(240.0), warm.end)
        val work = workout.steps.filter { it.kind == StepKind.WORK }
        assertEquals(8, work.size)
        assertEquals(watts, work.map { it.target.watts })
        assertEquals((0 until 8).map { 18 + 2 * it }, work.map { it.target.spm })
        assertTrue(work.all { it.end == StepEnd.Time(120.0) && it.judgedBy == Measure.POWER })
        val cooldown = workout.steps.takeLastWhile { it.kind == StepKind.COOLDOWN }
        assertEquals(2, cooldown.size)
        assertTrue(cooldown.last().end is StepEnd.Time)
        val goal = workout.goal as Goal.Time
        assertEquals(1440, goal.seconds)
        val total = workout.steps.sumOf { (it.end as StepEnd.Time).seconds }
        assertEquals(total, goal.seconds.toDouble(), 1e-9)
    }
}
