package io.a6.rowingbridge.session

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
        val target = File(directory, "${session.result.startedAtMs}${if (session.permanent) PERMANENT else ""}$SUFFIX")
        val replaced = find(session.result.startedAtMs)
        write(target, session)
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
        return JSONObject()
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
                            )
                        }
                    },
            )
        val effort = if (json.isNull("effort")) null else json.getInt("effort")
        return SavedSession(result, effort)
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

    private fun encodeSample(sample: Sample) =
        JSONArray()
            .put(sample.timeSec)
            .put(sample.distanceM)
            .put(sample.paceSec ?: JSONObject.NULL)
            .put(sample.spm)
            .put(sample.watts)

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
