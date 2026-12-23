package io.a6.rowingbridge.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import io.a6.rowingbridge.Targets
import io.a6.rowingbridge.Zone
import io.a6.rowingbridge.session.LiveView
import io.a6.rowingbridge.session.formatElapsed
import io.a6.rowingbridge.session.formatMeters
import io.a6.rowingbridge.session.formatPace
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

private const val DIAL_DEGREES = 64f

/** The stroke rates the dial spans: the target zone in the middle with some room around it. */
private class DialRange(
    targets: Targets,
) {
    val middle = if (targets.spmEnabled) (targets.spmMin + targets.spmMax) / 2f else 22f
    val half = if (targets.spmEnabled) max(8f, (targets.spmMax - targets.spmMin) / 2f + 4) else 8f

    fun degrees(spm: Float) = ((spm - middle) / half * DIAL_DEGREES).coerceIn(-DIAL_DEGREES, DIAL_DEGREES)
}

/**
 * The main instrument. The 100 outer ticks are the metres of the current 100 m,
 * the ring is the progress through the lap, the dial on top is the stroke rate.
 */
@Composable
fun LiveGauge(
    view: LiveView,
    targets: Targets,
    lapMeters: Int,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val measurer = rememberTextMeasurer()
    val zone = targets.zone(view.spm)
    val description =
        "${formatMeters(view.distanceM)} metres, ${view.spm.roundToInt()} strokes per minute, " +
            "pace ${formatPace(view.paceSec)}, time ${formatElapsed(view.elapsedSec)}"

    Canvas(modifier.semantics { contentDescription = description }) {
        val unit = size.minDimension / 412
        val meters = view.distanceM.toInt()

        for (tick in 0 until 100) {
            val major = tick % 10 == 0
            val degrees = 180 + tick * 3.6f
            drawLine(
                color =
                    when {
                        tick < meters % 100 -> palette.distance
                        major -> palette.trackMajor
                        else -> palette.track
                    },
                start = polar(unit * if (major) 169 else 175, degrees),
                end = polar(unit * 201, degrees),
                strokeWidth = unit * 3.5f,
            )
        }

        ring(palette.raised, unit * 164, 0f, 360f, unit * 14)
        ring(palette.accent, unit * 164, 180f, 360f * (meters % lapMeters) / lapMeters, unit * 14)

        val dial = DialRange(targets)
        val dialRadius = unit * 145
        ring(palette.raised, dialRadius, -DIAL_DEGREES, DIAL_DEGREES * 2, unit * 10, StrokeCap.Round)
        if (targets.spmEnabled) {
            val from = dial.degrees(targets.spmMin.toFloat())
            ring(palette.power, dialRadius, from, dial.degrees(targets.spmMax.toFloat()) - from, unit * 10)
        }
        val needle = if (view.spm > 0) dial.degrees(view.spm.toFloat()) else -DIAL_DEGREES
        if (view.spm > 0) {
            ring(palette.zone(zone), dialRadius, -DIAL_DEGREES, needle + DIAL_DEGREES, unit * 4, StrokeCap.Round)
        }
        var spm = ceil((dial.middle - dial.half) / 2).toInt() * 2
        while (spm <= dial.middle + dial.half) {
            val degrees = dial.degrees(spm.toFloat())
            drawLine(
                palette.muted.copy(alpha = 0.6f),
                polar(unit * 131, degrees),
                polar(unit * 136, degrees),
                unit * 2,
            )
            spm += 2
        }
        val labelStep = max(2, (dial.half * 0.75f / 2).roundToInt() * 2)
        val small =
            NumberStyle.copy(fontSize = (unit * 14).toSp(), color = palette.muted, fontWeight = FontWeight.Medium)
        for (value in listOf(dial.middle.roundToInt() - labelStep, dial.middle.roundToInt() + labelStep)) {
            label(measurer, "$value", small, polar(unit * 115, dial.degrees(value.toFloat())) + Offset(0f, unit * 5))
        }
        drawLine(
            palette.ink.copy(alpha = if (view.spm > 0) 1f else 0.35f),
            polar(unit * 133, needle),
            polar(unit * 155, needle),
            unit * 5,
            StrokeCap.Round,
        )

        fun reading(
            y: Int,
            text: String,
            size: Int,
            color: androidx.compose.ui.graphics.Color,
            suffix: String = "",
            suffixSize: Int = 0,
            suffixColor: androidx.compose.ui.graphics.Color = palette.muted,
        ) = label(
            measurer,
            buildAnnotatedString {
                append(text)
                if (suffix.isNotEmpty()) {
                    withStyle(SpanStyle(suffixColor, (unit * suffixSize).toSp(), FontWeight.Medium)) {
                        append(" $suffix")
                    }
                }
            },
            NumberStyle.copy(fontSize = (unit * size).toSp(), color = color),
            center + Offset(0f, unit * y),
        )

        val paceOnTarget = view.paceSec <= targets.paceSec + 1
        val paceColor =
            when {
                !targets.paceEnabled || view.paceSec <= 0 -> palette.pace
                paceOnTarget -> palette.power
                else -> palette.alert
            }
        val distance = formatMeters(view.distanceM)
        reading(-74, "${view.spm.roundToInt()}", 66, palette.zone(if (view.spm > 0) zone else Zone.NONE))
        label(
            measurer,
            "SPM",
            TextStyle(fontSize = (unit * 15).toSp(), color = palette.muted, fontWeight = FontWeight.SemiBold),
            center + Offset(0f, unit * -54),
        )
        reading(30, distance, if (distance.length > 5) 78 else 92, palette.distance, "m", 30, palette.distance)
        reading(82, formatPace(view.paceSec), 42, paceColor, "/500m", 15)
        reading(130, formatElapsed(view.elapsedSec), 42, palette.ink)
    }
}
