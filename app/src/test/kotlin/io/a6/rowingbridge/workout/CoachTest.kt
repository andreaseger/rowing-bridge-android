package io.a6.rowingbridge.workout

import io.a6.rowingbridge.session.Sample
import io.a6.rowingbridge.session.SavedSession
import io.a6.rowingbridge.session.SessionResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoachTest {
    private fun session(
        startedAtMs: Long = 0L,
        watts: Double = 150.0,
        workout: WorkoutRecord? = null,
        effort: Int? = null,
        heartRate: Int? = null,
    ) = SavedSession(
        result =
            SessionResult(
                startedAtMs = startedAtMs,
                endedAtMs = startedAtMs + 4_000,
                timeSec = 4.0,
                distanceM = 16.0,
                strokes = 0,
                kcal = 0.0,
                avgPaceSec = 125.0,
                avgSpm = 22.0,
                avgWatts = watts,
                spmDeviation = 0.0,
                splits = emptyList(),
                fastestSplit = null,
                slowestSplit = null,
                maxWatts = null,
                maxSpm = null,
                steady = null,
                samples = (0..4).map { Sample(it.toDouble(), it * 4.0, 125.0, 22.0, watts, heartRate) },
            ),
        effort = effort,
        workout = workout,
    )

    private fun record(
        type: WorkoutType = WorkoutType.STEADY,
        abilities: Abilities = Abilities(100.0, 130.0),
        share: Double = 0.8,
    ) = WorkoutRecord(
        type = type,
        goal = Goal.Distance(5_000),
        abilities = abilities,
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
                    inChannel = share,
                    above = 0.0,
                    avgWatts = 150.0,
                    avgSpm = 24.0,
                ),
            ),
        plannedWorkSteps = 1,
    )

    @Test
    fun `without history suggestions come from the profile`() {
        val profile = Profile(steadyWatts = 120.0, best500PaceSec = 130.0)
        val coach = Coach(profile)

        val suggestion = coach.suggest(WorkoutType.STEADY, 150)

        assertEquals(profile.abilities(150), suggestion.abilities)
        assertNull(suggestion.tuning)
    }

    @Test
    fun `steady types only change steady watts and keep intervals above them`() {
        val coach = Coach(last = mapOf(WorkoutType.STEADY to LastWorkout(record(), 2)))
        val suggestion = coach.suggest(WorkoutType.STEADY, 150)

        assertEquals(1.04 * 100.0, suggestion.abilities.steadyWatts, 1e-9)
        assertEquals(130.0, suggestion.abilities.intervalWatts, 1e-9)
        assertEquals(4, suggestion.tuning!!.percent)

        val close =
            Coach(
                last =
                    mapOf(
                        WorkoutType.STEADY to LastWorkout(record(abilities = Abilities(100.0, 110.0)), 2),
                    ),
            )
        val raised = close.suggest(WorkoutType.STEADY, 150)
        assertEquals(104.0, raised.abilities.steadyWatts, 1e-9)
        assertEquals(104.0 * 1.1, raised.abilities.intervalWatts, 1e-9)
    }

    @Test
    fun `interval types only change interval watts and stay above steady`() {
        val easy =
            record(type = WorkoutType.REPEATS_500, abilities = Abilities(100.0, 150.0))
        val suggestion =
            Coach(last = mapOf(WorkoutType.REPEATS_500 to LastWorkout(easy, 5)))
                .suggest(WorkoutType.REPEATS_500, 150)
        assertEquals(100.0, suggestion.abilities.steadyWatts, 1e-9)
        assertEquals(156.0, suggestion.abilities.intervalWatts, 1e-9)
        assertEquals(4, suggestion.tuning!!.percent)

        val low =
            record(
                type = WorkoutType.REPEATS_500,
                abilities = Abilities(100.0, 110.0),
                share = 0.4,
            )
        val clamped =
            Coach(last = mapOf(WorkoutType.REPEATS_500 to LastWorkout(low, 6)))
                .suggest(WorkoutType.REPEATS_500, 150)
        assertEquals(100.0, clamped.abilities.steadyWatts, 1e-9)
        assertEquals(110.0, clamped.abilities.intervalWatts, 1e-9)
        assertEquals(-2, clamped.tuning!!.percent)
    }

    @Test
    fun `profile ignores guided sessions and each type keeps its newest workout`() {
        val older = record(abilities = Abilities(90.0, 120.0))
        val newest =
            record(
                type = WorkoutType.STEADY,
                abilities = Abilities(110.0, 140.0),
                share = 0.4,
            )
        val repeats = record(type = WorkoutType.REPEATS_500, abilities = Abilities(100.0, 150.0), share = 0.6)
        val sessions =
            listOf(
                session(startedAtMs = 5, watts = 100.0, workout = newest, effort = 7),
                session(startedAtMs = 4, watts = 100.0, workout = repeats, effort = 6),
                session(startedAtMs = 3, watts = 100.0, workout = older, effort = 2),
                session(startedAtMs = 2, watts = 200.0),
            )

        val coach = learnCoach(sessions.asSequence())

        assertEquals(LastWorkout(newest, 7), coach.last[WorkoutType.STEADY])
        assertEquals(LastWorkout(repeats, 6), coach.last[WorkoutType.REPEATS_500])
        assertEquals(1, coach.profile.sessions)
        assertEquals(200.0, coach.profile.steadyWatts!!, 1e-9)
    }

    @Test
    fun `without plain sessions the profile falls back to the newest ten of any kind`() {
        val sessions =
            (0..11).map { index ->
                session(
                    startedAtMs = index.toLong(),
                    watts = if (index < 10) 150.0 else 500.0,
                    workout = record(),
                )
            }
        val coach = learnCoach(sessions.asSequence())

        assertEquals(10, coach.profile.sessions)
        assertEquals(150.0, coach.profile.steadyWatts!!, 1e-9)
    }

    @Test
    fun `stops reading after fifty sessions`() {
        var pulled = 0
        val sessions =
            generateSequence {
                pulled++
                if (pulled <= 50) {
                    session(startedAtMs = pulled.toLong(), watts = 150.0)
                } else {
                    session(
                        startedAtMs = pulled.toLong(),
                        watts = 150.0,
                        workout = record(type = WorkoutType.STEADY),
                    )
                }
            }
        val coach = learnCoach(sessions)

        assertEquals(50, pulled)
        assertEquals(10, coach.profile.sessions)
        assertNull(coach.last[WorkoutType.STEADY])
    }

    @Test
    fun `benchmarks stay out of last and out of the profile`() {
        val cooper = record(type = WorkoutType.COOPER, share = 0.4)
        val stepTest = record(type = WorkoutType.STEP_TEST, share = 0.4)
        val sessions =
            listOf(
                session(startedAtMs = 3, watts = 500.0, workout = cooper, effort = 9),
                session(startedAtMs = 2, watts = 500.0, workout = stepTest, effort = 9),
            )

        val coach = learnCoach(sessions.asSequence())

        assertNull(coach.last[WorkoutType.COOPER])
        assertNull(coach.last[WorkoutType.STEP_TEST])
        assertNull(coach.profile.steadyWatts)
        assertEquals(0, coach.profile.sessions)
    }

    @Test
    fun `learned maximum heart rate includes benchmarks and ignores spikes`() {
        val spike =
            session(startedAtMs = 1, heartRate = 160).let { saved ->
                saved.copy(
                    result =
                        saved.result.copy(
                            samples =
                                saved.result.samples.mapIndexed { index, sample ->
                                    if (index == 2) sample.copy(heartRate = 220) else sample
                                },
                        ),
                )
            }
        val sessions =
            listOf(
                session(startedAtMs = 3, workout = record(type = WorkoutType.COOPER), heartRate = 155),
                spike,
                session(startedAtMs = 2, heartRate = 170),
            )

        val coach = learnCoach(sessions.asSequence())

        assertEquals(170, coach.maxHeartRate)
        assertNull(learnCoach(listOf(session(startedAtMs = 1)).asSequence()).maxHeartRate)
    }

    @Test
    fun `the fiftieth session still counts`() {
        val sessions =
            (1..50).map { index ->
                session(
                    startedAtMs = index.toLong(),
                    workout = if (index == 50) record(type = WorkoutType.STEADY) else null,
                )
            }
        val coach = learnCoach(sessions.asSequence())

        assertEquals(WorkoutType.STEADY, coach.last.keys.single())
        assertEquals(10, coach.profile.sessions)
    }
}
