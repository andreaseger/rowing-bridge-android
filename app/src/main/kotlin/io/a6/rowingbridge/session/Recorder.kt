package io.a6.rowingbridge.session

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** Collects raw frames in the format the web app's replay page reads. */
class Recorder {
    private class Item(
        val timeMs: Long,
        val frame: String,
    )

    private val items = mutableListOf<Item>()

    fun add(
        timeMs: Long,
        frame: String,
    ) {
        items += Item(timeMs, frame)
    }

    fun finish(source: String): Recording? {
        val startMs = items.firstOrNull()?.timeMs ?: return null
        val json =
            JSONObject()
                .put("version", 1)
                .put("started_ms", startMs)
                .put("stopped_ms", items.last().timeMs)
                .put("active", false)
                .put("source", source)
                .put("items", JSONArray(items.map { JSONObject().put("t", it.timeMs - startMs).put("d", it.frame) }))
        val time = Instant.ofEpochMilli(startMs).toString().replace(Regex("[:.]"), "-")
        return Recording("$source-raw-$time.json", json.toString())
    }
}

class Recording(
    val fileName: String,
    val json: String,
)
