package io.a6.rowingbridge.session

import io.a6.rowingbridge.workout.Abilities
import io.a6.rowingbridge.workout.Goal
import io.a6.rowingbridge.workout.Measure
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.StepRecord
import io.a6.rowingbridge.workout.Target
import io.a6.rowingbridge.workout.WorkoutRecord
import io.a6.rowingbridge.workout.WorkoutType
import io.a6.rowingbridge.workout.attemptOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class SavedSession(
    val result: SessionResult,
    val effort: Int? = null,
    /** Never deleted to make room. */
    val permanent: Boolean = false,
    val workout: WorkoutRecord? = null,
)

/** Keeps sessions until they take more than [maxBytes]; then the oldest that aren't permanent have to go. */
class SessionStore(
    private val directory: File,
    private val maxBytes: Long = MAX_BYTES,
) {
    @Synchronized
    fun save(session: SavedSession) {
        requireEffort(session.effort)
        if (session.result.timeSec < MIN_SESSION_SEC) return
        val permanent = session.permanent || attemptOf(session) != null
        val stored = if (permanent == session.permanent) session else session.copy(permanent = permanent)
        val target = File(directory, "${session.result.startedAtMs}${if (permanent) PERMANENT else ""}$SUFFIX")
        val replaced = find(session.result.startedAtMs)
        write(target, stored)
        if (replaced != null && replaced != target) replaced.delete()
        makeRoom()
    }

    /** The newest [limit] sessions, newest first. */
    @Synchronized
    fun load(limit: Int = Int.MAX_VALUE): List<SavedSession> =
        sessionFiles()
            .asSequence()
            .mapNotNull(::read)
            .take(limit)
            .toList()

    /** Walks the saved sessions lazily, newest first, while holding the store. */
    @Synchronized
    fun <T> read(block: (Sequence<SavedSession>) -> T): T =
        block(
            sessionFiles()
                .asSequence()
                .mapNotNull(::read),
        )

    /** Like [read], but opens only the permanent files, newest first. */
    @Synchronized
    fun <T> readPermanent(block: (Sequence<SavedSession>) -> T): T =
        block(
            sessionFiles()
                .asSequence()
                .filter { it.permanent }
                .mapNotNull(::read),
        )

    @Synchronized
    fun setEffort(
        startedAtMs: Long,
        effort: Int?,
    ) {
        requireEffort(effort)
        val session = find(startedAtMs)?.let(::read) ?: return
        save(session.copy(effort = effort))
    }

    /** Newest first. */
    private fun sessionFiles(): List<File> =
        directory
            .listFiles()
            .orEmpty()
            .filter { it.startedAtMs != null }
            .sortedByDescending { it.startedAtMs }

    private fun find(startedAtMs: Long) = sessionFiles().find { it.startedAtMs == startedAtMs }

    private val File.startedAtMs
        get() = if (name.endsWith(SUFFIX)) name.removeSuffix(SUFFIX).removeSuffix(PERMANENT).toLongOrNull() else null

    private val File.permanent get() = name.endsWith(PERMANENT + SUFFIX)

    private fun write(
        target: File,
        session: SavedSession,
    ) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create $directory")
        val temp = File(directory, "${target.name}.tmp")
        try {
            GZIPOutputStream(FileOutputStream(temp)).bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(encode(session).toString())
            }
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } finally {
            temp.delete()
        }
    }

    private fun makeRoom() {
        val files = sessionFiles()
        var excess = files.sumOf { it.length() } - maxBytes
        for (file in files.drop(1).filterNot { it.permanent }.asReversed()) {
            if (excess <= 0) return
            val size = file.length()
            if (file.delete()) excess -= size
        }
    }

    private fun read(file: File): SavedSession? =
        try {
            val text =
                GZIPInputStream(FileInputStream(file)).bufferedReader(Charsets.UTF_8).use {
                    it.readText()
                }
            decode(JSONObject(text)).copy(permanent = file.permanent)
        } catch (_: Exception) {
            null
        }

    private fun encode(session: SavedSession): JSONObject {
        val result = session.result
        val json =
            JSONObject()
                .put("version", VERSION)
                .put("startedAtMs", result.startedAtMs)
                .put("endedAtMs", result.endedAtMs)
                .put("timeSec", result.timeSec)
                .put("distanceM", result.distanceM)
                .put("strokes", result.strokes)
                .put("kcal", result.kcal)
                .put("avgPaceSec", result.avgPaceSec)
                .put("avgSpm", result.avgSpm)
                .put("avgWatts", result.avgWatts)
                .put("spmDeviation", result.spmDeviation)
                .put("splits", JSONArray().apply { result.splits.forEach { put(encodeSplit(it)) } })
                .put("fastestSplit", result.fastestSplit?.let(::encodeSplit) ?: JSONObject.NULL)
                .put("slowestSplit", result.slowestSplit?.let(::encodeSplit) ?: JSONObject.NULL)
                .put("maxWatts", result.maxWatts?.let(::encodePeak) ?: JSONObject.NULL)
                .put("maxSpm", result.maxSpm?.let(::encodePeak) ?: JSONObject.NULL)
                .put("steady", result.steady?.let(::encodeSteady) ?: JSONObject.NULL)
                .put("samples", JSONArray().apply { result.samples.forEach { put(encodeSample(it)) } })
                .put("effort", session.effort ?: JSONObject.NULL)
        result.avgHeartRate?.let { json.put("avgHeartRate", it) }
        result.maxHeartRate?.let { json.put("maxHeartRate", it) }
        session.workout?.let { json.put("workout", encodeWorkout(it)) }
        return json
    }

    private fun decode(json: JSONObject): SavedSession {
        if (json.getInt("version") != VERSION) throw IllegalArgumentException("Unknown session version")
        val result =
            SessionResult(
                startedAtMs = json.getLong("startedAtMs"),
                endedAtMs = json.getLong("endedAtMs"),
                timeSec = json.getDouble("timeSec"),
                distanceM = json.getDouble("distanceM"),
                strokes = json.getInt("strokes"),
                kcal = json.getDouble("kcal"),
                avgPaceSec = json.getDouble("avgPaceSec"),
                avgSpm = json.getDouble("avgSpm"),
                avgWatts = json.getDouble("avgWatts"),
                spmDeviation = json.getDouble("spmDeviation"),
                splits = json.getJSONArray("splits").objects().map(::decodeSplit),
                fastestSplit = json.objectOrNull("fastestSplit")?.let(::decodeSplit),
                slowestSplit = json.objectOrNull("slowestSplit")?.let(::decodeSplit),
                maxWatts = json.objectOrNull("maxWatts")?.let(::decodePeak),
                maxSpm = json.objectOrNull("maxSpm")?.let(::decodePeak),
                steady = json.objectOrNull("steady")?.let(::decodeSteady),
                samples =
                    json.getJSONArray("samples").let { samples ->
                        List(samples.length()) { index ->
                            val sample = samples.getJSONArray(index)
                            Sample(
                                timeSec = sample.getDouble(0),
                                distanceM = sample.getDouble(1),
                                paceSec = if (sample.isNull(2)) null else sample.getDouble(2),
                                spm = sample.getDouble(3),
                                watts = sample.getDouble(4),
                                heartRate = if (sample.length() > 5 && !sample.isNull(5)) sample.getInt(5) else null,
                            )
                        }
                    },
                avgHeartRate = json.optionalInt("avgHeartRate"),
                maxHeartRate = json.optionalInt("maxHeartRate"),
            )
        val effort = if (json.isNull("effort")) null else json.getInt("effort")
        val workout =
            if (json.isNull("workout")) {
                null
            } else {
                try {
                    decodeWorkout(json.getJSONObject("workout"))
                } catch (_: Exception) {
                    null
                }
            }
        return SavedSession(result, effort, workout = workout)
    }

    private fun encodeWorkout(record: WorkoutRecord): JSONObject =
        JSONObject()
            .put("type", record.type.name)
            .put("goal", encodeGoal(record.goal))
            .put(
                "abilities",
                JSONObject()
                    .putFinite("steadyWatts", record.abilities.steadyWatts)
                    .putFinite("intervalWatts", record.abilities.intervalWatts),
            ).put("plannedWorkSteps", record.plannedWorkSteps)
            .put("plannedWatts", JSONArray().apply { record.plannedWatts.forEach { put(it.finite()) } })
            .put("steps", JSONArray().apply { record.steps.forEach { put(encodeStepRecord(it)) } })

    private fun decodeWorkout(json: JSONObject): WorkoutRecord {
        val goalJson = json.getJSONObject("goal")
        val goal =
            when (goalJson.getString("kind")) {
                "distance" -> Goal.Distance(goalJson.getInt("meters"))
                "time" -> Goal.Time(goalJson.getInt("seconds"))
                else -> throw IllegalArgumentException("Unknown goal")
            }
        val abilitiesJson = json.getJSONObject("abilities")
        val abilities =
            Abilities(
                steadyWatts = abilitiesJson.doubleOrZero("steadyWatts"),
                intervalWatts = abilitiesJson.doubleOrZero("intervalWatts"),
            )
        val stepsJson = json.getJSONArray("steps")
        val steps =
            List(stepsJson.length()) { index ->
                val step = stepsJson.getJSONObject(index)
                StepRecord(
                    kind = StepKind.valueOf(step.getString("kind")),
                    target = Target(watts = step.doubleOrZero("watts"), spm = step.getInt("spm")),
                    judgedBy = Measure.valueOf(step.getString("judgedBy")),
                    startSec = step.doubleOrZero("startSec"),
                    endSec = step.doubleOrZero("endSec"),
                    startM = step.doubleOrZero("startM"),
                    endM = step.doubleOrZero("endM"),
                    complete = step.getBoolean("complete"),
                    inChannel = step.optionalDouble("inChannel"),
                    above = step.optionalDouble("above"),
                    avgWatts = step.doubleOrZero("avgWatts"),
                    avgSpm = step.doubleOrZero("avgSpm"),
                    avgHeartRate = step.optionalInt("avgHeartRate"),
                    maxHeartRate = step.optionalInt("maxHeartRate"),
                )
            }
        val plannedWatts =
            if (json.has("plannedWatts")) {
                json.getJSONArray("plannedWatts").let { watts ->
                    List(watts.length()) { index -> watts.doubleOrZero(index) }
                }
            } else {
                steps.filter { it.kind == StepKind.WORK }.map { it.target.watts }
            }
        return WorkoutRecord(
            type = WorkoutType.valueOf(json.getString("type")),
            goal = goal,
            abilities = abilities,
            steps = steps,
            plannedWorkSteps = json.getInt("plannedWorkSteps"),
            plannedWatts = plannedWatts,
        )
    }

    private fun encodeGoal(goal: Goal): JSONObject =
        when (goal) {
            is Goal.Distance -> {
                JSONObject().put("kind", "distance").put("meters", goal.meters)
            }

            is Goal.Time -> {
                JSONObject().put("kind", "time").put("seconds", goal.seconds)
            }
        }

    private fun encodeStepRecord(step: StepRecord): JSONObject {
        val json =
            JSONObject()
                .put("kind", step.kind.name)
                .put("watts", step.target.watts.finite())
                .put("spm", step.target.spm)
                .put("judgedBy", step.judgedBy.name)
                .put("startSec", step.startSec.finite())
                .put("endSec", step.endSec.finite())
                .put("startM", step.startM.finite())
                .put("endM", step.endM.finite())
                .put("complete", step.complete)
                .put("inChannel", step.inChannel?.finite() ?: JSONObject.NULL)
                .put("above", step.above?.finite() ?: JSONObject.NULL)
                .put("avgWatts", step.avgWatts.finite())
                .put("avgSpm", step.avgSpm.finite())
        step.avgHeartRate?.let { json.put("avgHeartRate", it) }
        step.maxHeartRate?.let { json.put("maxHeartRate", it) }
        return json
    }

    private fun encodeSplit(split: Split) =
        JSONObject()
            .put("index", split.index)
            .put("fromM", split.fromM)
            .put("toM", split.toM)
            .put("timeSec", split.timeSec)
            .put("paceSec", split.paceSec)
            .put("spm", split.spm)
            .put("watts", split.watts)
            .put("partial", split.partial)

    private fun decodeSplit(json: JSONObject) =
        Split(
            index = json.getInt("index"),
            fromM = json.getInt("fromM"),
            toM = json.getDouble("toM"),
            timeSec = json.getDouble("timeSec"),
            paceSec = json.getDouble("paceSec"),
            spm = json.getDouble("spm"),
            watts = json.getDouble("watts"),
            partial = json.getBoolean("partial"),
        )

    private fun encodePeak(peak: Peak) =
        JSONObject()
            .put("value", peak.value)
            .put("timeSec", peak.timeSec)
            .put("distanceM", peak.distanceM)

    private fun decodePeak(json: JSONObject) =
        Peak(
            value = json.getDouble("value"),
            timeSec = json.getDouble("timeSec"),
            distanceM = json.getDouble("distanceM"),
        )

    private fun encodeSteady(steady: SteadyStretch) =
        JSONObject()
            .put("fromSec", steady.fromSec)
            .put("toSec", steady.toSec)
            .put("fromM", steady.fromM)
            .put("toM", steady.toM)
            .put("paceSec", steady.paceSec)

    private fun decodeSteady(json: JSONObject) =
        SteadyStretch(
            fromSec = json.getDouble("fromSec"),
            toSec = json.getDouble("toSec"),
            fromM = json.getDouble("fromM"),
            toM = json.getDouble("toM"),
            paceSec = json.getDouble("paceSec"),
        )

    private fun encodeSample(sample: Sample): JSONArray {
        val array =
            JSONArray()
                .put(sample.timeSec)
                .put(sample.distanceM)
                .put(sample.paceSec ?: JSONObject.NULL)
                .put(sample.spm)
                .put(sample.watts)
        sample.heartRate?.let { array.put(it) }
        return array
    }

    private fun requireEffort(effort: Int?) {
        require(effort == null || effort in 1..10) { "effort must be between 1 and 10" }
    }

    companion object {
        const val MIN_SESSION_SEC = 120.0

        private const val VERSION = 1
        private const val MAX_BYTES = 5_000_000L
        private const val SUFFIX = ".json.gz"

        /** Part of the file name, so making room doesn't have to read every session. */
        private const val PERMANENT = "-permanent"
    }
}

private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

private fun JSONObject.objectOrNull(key: String): JSONObject? = if (isNull(key)) null else getJSONObject(key)

private fun Double.finite(): Any = if (isFinite()) this else JSONObject.NULL

private fun JSONObject.putFinite(
    key: String,
    value: Double,
): JSONObject = put(key, value.finite())

private fun JSONObject.doubleOrZero(key: String): Double = if (isNull(key)) 0.0 else getDouble(key)

private fun JSONArray.doubleOrZero(index: Int): Double = if (isNull(index)) 0.0 else getDouble(index)

private fun JSONObject.optionalDouble(key: String): Double? =
    if (isNull(key)) null else getDouble(key).takeIf { it.isFinite() }

private fun JSONObject.optionalInt(key: String): Int? = if (!has(key) || isNull(key)) null else getInt(key)
