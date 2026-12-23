package io.a6.rowingbridge.rower

import android.content.Context
import io.a6.rowingbridge.nowMs
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import org.json.JSONObject
import java.util.UUID

/** Debug builds always "find" SmartRows that replay a recorded session. */
fun RowerFinder.withSimulation(context: Context): RowerFinder =
    RowerFinder {
        val simulated =
            flow {
                for (speed in listOf(1, 10)) {
                    val name = "Simulated SmartRow ($speed×)"
                    emit(FoundRower("sim-$speed", name, "Recording") { Replay(context, speed) })
                }
            }
        merge(simulated, scan())
    }

private class Replay(
    context: Context,
    speed: Int,
) : RowerLink {
    private val frames =
        context.assets
            .open("recordings/smartrow-raw-2025-10-06T11-26-32-060Z.json")
            .use { JSONObject(it.reader().readText()) }
            .getJSONArray("items")

    override val packets =
        flow {
            val startMs = nowMs()
            for (index in 0 until frames.length()) {
                val item = frames.getJSONObject(index)
                val offsetMs = item.getLong("t")
                delay(startMs + offsetMs / speed - nowMs())
                emit(RowerLink.Packet(SmartRow.DATA, item.getString("d").toByteArray(), startMs + offsetMs))
            }
            awaitCancellation()
        }

    override fun has(characteristic: UUID) = characteristic == SmartRow.DATA

    override suspend fun subscribe(characteristic: UUID) = Unit

    override suspend fun write(
        characteristic: UUID,
        bytes: ByteArray,
    ) = Unit

    override fun close() = Unit
}
