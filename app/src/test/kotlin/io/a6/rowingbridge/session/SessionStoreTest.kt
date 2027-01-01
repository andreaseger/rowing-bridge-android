package io.a6.rowingbridge.session

import io.a6.rowingbridge.FROM_ZERO
import io.a6.rowingbridge.recording
import io.a6.rowingbridge.rower.SmartRowParser
import io.a6.rowingbridge.workout.Abilities
import io.a6.rowingbridge.workout.Goal
import io.a6.rowingbridge.workout.Measure
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.StepRecord
import io.a6.rowingbridge.workout.Target
import io.a6.rowingbridge.workout.WorkoutRecord
import io.a6.rowingbridge.workout.WorkoutType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class SessionStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun realSession(): SessionResult {
        val tracker = SessionTracker()
        val parser = SmartRowParser()
        for ((timeMs, frame) in recording(FROM_ZERO)) {
            val curve = parser.parse(frame)
            tracker.add(parser.telemetry(timeMs))
            if (curve != null) tracker.add(curve)
        }
        return tracker.finish()
    }

    @Test
    fun `round trips a real session`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()
        assertTrue(result.samples.any { it.paceSec == null })

        store.save(SavedSession(result))

        assertEquals(listOf(SavedSession(result)), store.load())
        val file = File(directory, "${result.startedAtMs}.json.gz")
        assertTrue(file.isFile)
        val json = readJson(file)
        assertFalse(json.has("avgHeartRate"))
        assertFalse(json.has("maxHeartRate"))
        assertEquals(5, json.getJSONArray("samples").getJSONArray(0).length())
    }

    @Test
    fun `round trips heart rate`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()
        val withHeartRate =
            result.copy(
                avgHeartRate = 148,
                maxHeartRate = 172,
                samples =
                    result.samples.mapIndexed { index, sample ->
                        if (index % 2 == 0) sample.copy(heartRate = 130 + index % 40) else sample
                    },
            )

        store.save(SavedSession(withHeartRate))

        val json = readJson(File(directory, "${result.startedAtMs}.json.gz"))
        assertEquals(148, json.getInt("avgHeartRate"))
        assertEquals(172, json.getInt("maxHeartRate"))
        val samples = json.getJSONArray("samples")
        assertEquals(6, samples.getJSONArray(0).length())
        assertEquals(5, samples.getJSONArray(1).length())
        assertEquals(withHeartRate, store.load().single().result)
    }

    @Test
    fun `old files without heart rate fields still load`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()
        val withHeartRate =
            result.copy(
                avgHeartRate = 148,
                maxHeartRate = 172,
                samples = result.samples.map { it.copy(heartRate = 150) },
            )
        store.save(SavedSession(withHeartRate))
        val file = File(directory, "${result.startedAtMs}.json.gz")
        val json = readJson(file)
        json.remove("avgHeartRate")
        json.remove("maxHeartRate")
        val samples = json.getJSONArray("samples")
        for (index in 0 until samples.length()) {
            val sample = samples.getJSONArray(index)
            while (sample.length() > 5) sample.remove(sample.length() - 1)
        }
        writeJson(file, json)

        val loaded = store.load().single().result
        assertNull(loaded.avgHeartRate)
        assertNull(loaded.maxHeartRate)
        assertTrue(loaded.samples.all { it.heartRate == null })
    }

    @Test
    fun `saving the same session replaces it`() {
        val store = SessionStore(folder.newFolder())
        val result = realSession()

        store.save(SavedSession(result, effort = 3))
        store.save(SavedSession(result.copy(strokes = 1), effort = null))

        assertEquals(listOf(SavedSession(result.copy(strokes = 1))), store.load())
    }

    private fun sessions(count: Int): List<SessionResult> {
        val base = realSession()
        return (0 until count).map { base.copy(startedAtMs = base.startedAtMs + it * 1000L) }
    }

    private fun sizeOfOne(): Long {
        val directory = folder.newFolder()
        SessionStore(directory).save(SavedSession(realSession()))
        return directory.listFiles().orEmpty().sumOf { it.length() }
    }

    @Test
    fun `deletes the oldest sessions once they take too much space`() {
        val store = SessionStore(folder.newFolder(), maxBytes = sizeOfOne() * 7 / 2)
        val results = sessions(5)

        results.take(3).forEach { store.save(SavedSession(it)) }
        assertEquals(3, store.load().size)

        results.drop(3).forEach { store.save(SavedSession(it)) }
        assertEquals(results.takeLast(3).reversed(), store.load().map { it.result })
    }

    @Test
    fun `permanent sessions take space but stay`() {
        val store = SessionStore(folder.newFolder(), maxBytes = sizeOfOne() * 7 / 2)
        val results = sessions(5)

        results.forEachIndexed { index, result -> store.save(SavedSession(result, permanent = index == 0)) }
        store.setEffort(results[0].startedAtMs, 9)

        val saved = store.load()
        assertEquals(listOf(results[4], results[3], results[0]), saved.map { it.result })
        assertEquals(SavedSession(results[0], effort = 9, permanent = true), saved.last())
    }

    @Test
    fun `the newest session stays even without any space`() {
        val store = SessionStore(folder.newFolder(), maxBytes = 0)
        val results = sessions(2)

        results.forEach { store.save(SavedSession(it)) }

        assertEquals(listOf(results[1]), store.load().map { it.result })
    }

    @Test
    fun `loads only as many as asked for`() {
        val store = SessionStore(folder.newFolder())
        val results = sessions(3)
        results.forEach { store.save(SavedSession(it)) }

        assertEquals(listOf(results[2], results[1]), store.load(limit = 2).map { it.result })
    }

    @Test
    fun `skips files that cannot be read or parsed`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()
        store.save(SavedSession(result))
        File(directory, "1.json.gz").writeText("not gzip")
        File(directory, "2.json.gz").outputStream().use { file ->
            GZIPOutputStream(file).use { it.write("{".toByteArray()) }
        }

        assertEquals(listOf(SavedSession(result)), store.load())
    }

    @Test
    fun `sets and clears effort`() {
        val store = SessionStore(folder.newFolder())
        val result = realSession()
        store.save(SavedSession(result))

        store.setEffort(result.startedAtMs, 7)
        assertEquals(7, store.load().single().effort)

        store.setEffort(result.startedAtMs, null)
        val saved = store.load().single()
        assertNull(saved.effort)
        assertEquals(result, saved.result)
    }

    @Test
    fun `setting effort keeps the workout`() {
        val store = SessionStore(folder.newFolder())
        val result = realSession()
        val workout = workoutRecord()
        store.save(SavedSession(result, workout = workout))

        store.setEffort(result.startedAtMs, 8)
        val saved = store.load().single()
        assertEquals(8, saved.effort)
        assertEquals(workout, saved.workout)

        store.setEffort(result.startedAtMs, null)
        assertEquals(workout, store.load().single().workout)
    }

    @Test
    fun `does not save a session shorter than the minimum`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()

        store.save(SavedSession(result.copy(timeSec = SessionStore.MIN_SESSION_SEC - 0.001)))
        assertTrue(store.load().isEmpty())
        assertTrue(directory.listFiles().orEmpty().isEmpty())

        store.save(SavedSession(result.copy(timeSec = SessionStore.MIN_SESSION_SEC)))
        assertEquals(1, store.load().size)
    }

    private fun workoutRecord() =
        WorkoutRecord(
            type = WorkoutType.STEADY,
            goal = Goal.Distance(5_000),
            abilities = Abilities(150.0, 220.0),
            steps =
                listOf(
                    StepRecord(
                        kind = StepKind.WARM_UP,
                        target = Target(100.0, 20),
                        judgedBy = Measure.POWER,
                        startSec = 0.0,
                        endSec = 60.0,
                        startM = 0.0,
                        endM = 200.0,
                        complete = true,
                        inChannel = null,
                        above = null,
                        avgWatts = 100.0,
                        avgSpm = 20.0,
                    ),
                    StepRecord(
                        kind = StepKind.WORK,
                        target = Target(150.0, 24),
                        judgedBy = Measure.POWER,
                        startSec = 60.0,
                        endSec = 300.0,
                        startM = 200.0,
                        endM = 1_000.0,
                        complete = false,
                        inChannel = 0.75,
                        above = 0.125,
                        avgWatts = 148.0,
                        avgSpm = 23.5,
                    ),
                ),
            plannedWorkSteps = 1,
        )

    private fun cooperRecord() =
        WorkoutRecord(
            type = WorkoutType.COOPER,
            goal = Goal.Time(1_380),
            abilities = Abilities(150.0, 220.0),
            steps =
                listOf(
                    StepRecord(
                        kind = StepKind.WORK,
                        target = Target(200.0, 26),
                        judgedBy = Measure.POWER,
                        startSec = 420.0,
                        endSec = 1_140.0,
                        startM = 0.0,
                        endM = 2_940.0,
                        complete = true,
                        inChannel = 0.8,
                        above = 0.1,
                        avgWatts = 200.0,
                        avgSpm = 26.0,
                    ),
                ),
            plannedWorkSteps = 1,
            plannedWatts = listOf(200.0),
        )

    private fun stepTestRecord(
        plannedWatts: List<Double>,
        started: Int = plannedWatts.size,
        complete: Boolean,
    ) = WorkoutRecord(
        type = WorkoutType.STEP_TEST,
        goal = Goal.Time(1_440),
        abilities = Abilities(150.0, 220.0),
        steps =
            plannedWatts.take(started).mapIndexed { index, target ->
                StepRecord(
                    kind = StepKind.WORK,
                    target = Target(target, 18 + 2 * index),
                    judgedBy = Measure.POWER,
                    startSec = index * 120.0,
                    endSec = (index + 1) * 120.0,
                    startM = index * 500.0,
                    endM = (index + 1) * 500.0,
                    complete = complete && index == 0,
                    inChannel = 1.0,
                    above = 0.0,
                    avgWatts = target,
                    avgSpm = 18.0 + 2 * index,
                )
            },
        plannedWorkSteps = plannedWatts.size,
        plannedWatts = plannedWatts,
    )

    private fun readJson(file: File): JSONObject =
        GZIPInputStream(FileInputStream(file)).bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }

    private fun writeJson(
        file: File,
        json: JSONObject,
    ) {
        GZIPOutputStream(FileOutputStream(file)).bufferedWriter(Charsets.UTF_8).use { it.write(json.toString()) }
    }

    @Test
    fun `round trips a guided workout`() {
        val store = SessionStore(folder.newFolder())
        val result = realSession()
        val workout = workoutRecord()

        store.save(SavedSession(result, effort = 7, workout = workout))

        assertEquals(SavedSession(result, effort = 7, workout = workout), store.load().single())
    }

    @Test
    fun `sessions without a workout have no workout key`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()
        store.save(SavedSession(result))

        val file = File(directory, "${result.startedAtMs}.json.gz")
        val json = readJson(file)
        assertEquals(1, json.getInt("version"))
        assertFalse(json.has("workout"))
        assertNull(store.load().single().workout)
    }

    @Test
    fun `old files without a workout key still load`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()
        store.save(SavedSession(result, workout = workoutRecord()))
        val file = File(directory, "${result.startedAtMs}.json.gz")
        val json = readJson(file)
        json.remove("workout")
        writeJson(file, json)

        assertEquals(SavedSession(result), store.load().single())
    }

    @Test
    fun `an unknown workout type loses only the workout`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()
        store.save(SavedSession(result, effort = 6, workout = workoutRecord()))
        val file = File(directory, "${result.startedAtMs}.json.gz")
        val json = readJson(file)
        json.getJSONObject("workout").put("type", "UNKNOWN")
        writeJson(file, json)

        val loaded = store.load().single()
        assertEquals(result, loaded.result)
        assertEquals(6, loaded.effort)
        assertNull(loaded.workout)
    }

    @Test
    fun `planned watts round trip even when the test stopped early`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()
        val watts = listOf(90.0, 105.0, 120.0, 135.0, 150.0, 170.0, 190.0, 220.0)
        val workout = stepTestRecord(watts, started = 2, complete = true)

        store.save(SavedSession(result, workout = workout))

        assertEquals(workout, store.load().single().workout)
    }

    @Test
    fun `old benchmark files without planned watts keep only the started steps`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()
        val watts = listOf(90.0, 105.0, 120.0, 135.0, 150.0, 170.0, 190.0, 220.0)
        val workout = stepTestRecord(watts, started = 2, complete = true)

        store.save(SavedSession(result, workout = workout))
        val file = directory.listFiles().orEmpty().single()
        val json = readJson(file)
        json.getJSONObject("workout").remove("plannedWatts")
        writeJson(file, json)

        val old = store.load().single().workout!!
        assertEquals(8, old.plannedWorkSteps)
        assertEquals(listOf(90.0, 105.0), old.plannedWatts)
    }

    @Test
    fun `round trips step heart rate`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()
        val workout =
            workoutRecord().let { record ->
                record.copy(
                    steps =
                        record.steps.mapIndexed { index, step ->
                            if (index == 0) step.copy(avgHeartRate = 120, maxHeartRate = 155) else step
                        },
                )
            }

        store.save(SavedSession(result, workout = workout))

        val steps =
            readJson(File(directory, "${result.startedAtMs}.json.gz")).getJSONObject("workout").getJSONArray("steps")
        assertEquals(120, steps.getJSONObject(0).getInt("avgHeartRate"))
        assertEquals(155, steps.getJSONObject(0).getInt("maxHeartRate"))
        assertFalse(steps.getJSONObject(1).has("avgHeartRate"))
        assertFalse(steps.getJSONObject(1).has("maxHeartRate"))
        assertEquals(workout, store.load().single().workout)
    }

    @Test
    fun `old workout files without step heart rate still load`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()
        val workout =
            workoutRecord().let { record ->
                record.copy(steps = record.steps.map { it.copy(avgHeartRate = 120, maxHeartRate = 155) })
            }
        store.save(SavedSession(result, workout = workout))
        val file = File(directory, "${result.startedAtMs}.json.gz")
        val json = readJson(file)
        val steps = json.getJSONObject("workout").getJSONArray("steps")
        for (index in 0 until steps.length()) {
            steps.getJSONObject(index).remove("avgHeartRate")
            steps.getJSONObject(index).remove("maxHeartRate")
        }
        writeJson(file, json)

        val loaded = store.load().single().workout!!
        assertTrue(loaded.steps.all { it.avgHeartRate == null && it.maxHeartRate == null })
    }

    @Test
    fun `benchmark attempts are saved permanent and reading permanent skips the rest`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val results = sessions(4)
        val cooper = cooperRecord()
        val unfinished = stepTestRecord(listOf(90.0, 105.0), complete = false)

        store.save(SavedSession(results[0]))
        store.save(SavedSession(results[1], workout = unfinished))
        store.save(SavedSession(results[2], workout = cooper))
        store.save(SavedSession(results[3], workout = cooper))

        val loaded = store.load()
        assertEquals(listOf(true, true, false, false), loaded.map { it.permanent })
        assertTrue(File(directory, "${results[3].startedAtMs}-permanent.json.gz").isFile)
        assertTrue(File(directory, "${results[2].startedAtMs}-permanent.json.gz").isFile)
        assertFalse(File(directory, "${results[0].startedAtMs}-permanent.json.gz").isFile)

        val permanent =
            store.readPermanent { sessions ->
                sessions.map { it.result.startedAtMs to it.workout }.toList()
            }
        assertEquals(listOf(results[3].startedAtMs, results[2].startedAtMs), permanent.map { it.first })
        assertTrue(permanent.all { it.second == cooper })
    }

    @Test
    fun `walks sessions newest first and lazily`() {
        val store = SessionStore(folder.newFolder())
        val results = sessions(3)
        results.forEach { store.save(SavedSession(it)) }

        val newest = store.read { sessions -> sessions.take(2).map { it.result.startedAtMs }.toList() }
        assertEquals(listOf(results[2].startedAtMs, results[1].startedAtMs), newest)
    }
}
