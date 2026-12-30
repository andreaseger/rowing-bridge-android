package io.a6.rowingbridge.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.a6.rowingbridge.Targets
import io.a6.rowingbridge.Zone
import io.a6.rowingbridge.rower.ForceCurve
import io.a6.rowingbridge.session.LiveView
import io.a6.rowingbridge.session.SPLIT_METERS
import io.a6.rowingbridge.session.SessionTracker
import io.a6.rowingbridge.session.formatDelta
import io.a6.rowingbridge.session.formatInt
import io.a6.rowingbridge.session.formatPace
import io.a6.rowingbridge.session.formatPaceShort
import kotlin.math.ceil
import kotlin.math.max
import androidx.compose.ui.graphics.drawscope.Stroke as Outline

/** Framed area with a caption; [legend] sits at the right of it. */
@Composable
fun Panel(
    title: String,
    modifier: Modifier = Modifier,
    legend: @Composable () -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .clip(shape)
            .background(palette.panel)
            .border(1.dp, palette.line.copy(alpha = 0.6f), shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Caption(title, Modifier.weight(1f, fill = false))
            legend()
        }
        Box(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
fun Caption(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = palette.muted,
) = Text(
    text,
    modifier,
    color = color,
    style = MaterialTheme.typography.labelMedium,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

/** A number as big as its space allows. */
@Composable
fun Reading(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    unit: String = "",
    alignment: Alignment = Alignment.CenterStart,
) {
    val muted = palette.muted
    Box(modifier, contentAlignment = alignment) {
        BasicText(
            buildAnnotatedString {
                append(text)
                if (unit.isNotEmpty()) {
                    withStyle(SpanStyle(muted, 0.42.em, FontWeight.Medium)) { append(" $unit") }
                }
            },
            style = NumberStyle.copy(color = color, lineHeight = 1.em),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 96.sp, stepSize = 1.sp),
        )
    }
}

@Composable
private fun LegendItem(
    color: Color,
    text: String,
) = Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(8.dp).background(color, RoundedCornerShape(2.dp)))
    Caption(text)
}

/** The last strokes: height is power, colour is the stroke rate compared to the target. */
@Composable
fun StrokesPanel(
    view: LiveView,
    targets: Targets,
    modifier: Modifier = Modifier,
) = Panel(
    "Last ${SessionTracker.RECENT_STROKES} strokes · power",
    modifier,
    legend = {
        if (targets.spmEnabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LegendItem(palette.zone(Zone.LOW), "low")
                LegendItem(palette.zone(Zone.IN), "in zone")
                LegendItem(palette.zone(Zone.HIGH), "high")
            }
        }
    },
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val palette = palette
        Canvas(Modifier.fillMaxWidth().weight(2.2f)) {
            val top = niceCeiling(max(50.0, max(view.avgWatts, view.recentStrokes.maxOfOrNull { it.watts } ?: 0.0)))

            fun y(watts: Double) = (size.height * (1 - watts / top)).toFloat()
            val slot = size.width / SessionTracker.RECENT_STROKES
            val firstSlot = SessionTracker.RECENT_STROKES - view.recentStrokes.size
            val corner = CornerRadius(2.dp.toPx())
            view.recentStrokes.forEachIndexed { index, stroke ->
                val latest = index == view.recentStrokes.lastIndex
                val topLeft = Offset((firstSlot + index + 0.14f) * slot, y(stroke.watts))
                val bar = Size(slot * 0.72f, size.height - topLeft.y)
                val color = if (targets.spmEnabled) palette.zone(targets.zone(stroke.spm)) else palette.accent
                drawRoundRect(color.copy(alpha = if (latest) 1f else 0.85f), topLeft, bar, corner)
                if (latest) drawRoundRect(palette.ink, topLeft, bar, corner, Outline(2.dp.toPx()))
            }
            if (view.avgWatts > 0) {
                val average = y(view.avgWatts)
                drawLine(
                    palette.ink.copy(alpha = 0.75f),
                    Offset(0f, average),
                    Offset(size.width, average),
                    2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
                )
            }
        }
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
            Reading(formatInt(view.watts), palette.power, Modifier.weight(1f), "W")
            Reading("⌀ ${formatInt(view.avgWatts)}", palette.ink, Modifier.weight(1f), "W", Alignment.BottomEnd)
        }
    }
}

/** Force over the handle's travel, compared to the stroke before. */
@Composable
fun ForcePanel(
    current: ForceCurve?,
    previous: ForceCurve?,
    modifier: Modifier = Modifier,
) = Panel(
    "Force",
    modifier,
    legend = { if (current != null) Caption("peak ${current.peak}") },
) {
    if (current == null) {
        Caption("Only sent by SmartRow", Modifier.align(Alignment.Center))
        return@Panel
    }
    val palette = palette
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.fillMaxSize()) {
        val curves = listOfNotNull(current, previous)
        val top = niceCeiling(curves.maxOf { it.peak } * 1.05)
        val lastPosition = max(8, curves.maxOf { curve -> curve.values.indexOfLast { it > 0 } } + 1)
        val left = 24.dp.toPx()
        val verticalPadding = 6.dp.toPx()

        fun point(
            position: Int,
            force: Double,
        ) = Offset(
            left + (size.width - left) * position / lastPosition,
            (verticalPadding + (size.height - 2 * verticalPadding) * (1 - force / top)).toFloat(),
        )

        fun path(curve: ForceCurve) =
            linePath(
                curve.values.take(lastPosition + 1).mapIndexed { position, force -> point(position, force.toDouble()) },
            )

        val axis = NumberStyle.copy(fontSize = 11.sp, color = palette.muted, fontWeight = FontWeight.Medium)
        for (value in listOf(0.0, top / 2, top)) {
            val start = point(0, value)
            drawLine(palette.line.copy(alpha = 0.5f), start, Offset(size.width, start.y))
            label(measurer, formatInt(value), axis, start + Offset(-6.dp.toPx(), 4.dp.toPx()), align = 1f)
        }
        if (previous != null) {
            val dashes = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
            drawPath(path(previous), palette.muted, alpha = 0.75f, style = Stroke(2.dp.toPx(), pathEffect = dashes))
        }
        val line = path(current)
        val area =
            Path().apply {
                addPath(line)
                val lastValue = minOf(lastPosition, current.values.lastIndex)
                lineTo(point(lastValue, 0.0).x, point(0, 0.0).y)
                lineTo(left, point(0, 0.0).y)
                close()
            }
        drawPath(area, palette.accent, alpha = 0.18f)
        drawPath(line, palette.accent, style = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
    }
}

/** The last split and the average so far. */
@Composable
fun PacePanel(
    view: LiveView,
    targets: Targets,
    modifier: Modifier = Modifier,
) {
    val lastSplit = view.splits.lastOrNull()
    Panel(
        "Last 500 m",
        modifier,
        legend = { Caption(lastSplit?.let { "#${it.index}" } ?: "running") },
    ) {
        Column(Modifier.fillMaxSize()) {
            Reading(formatPace(lastSplit?.paceSec ?: view.currentSplitPaceSec), palette.pace, Modifier.weight(1f))
            AveragePace(view, targets)
        }
    }
}

@Composable
private fun ColumnScope.AveragePace(
    view: LiveView,
    targets: Targets,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Caption("Average")
        if (targets.paceEnabled && view.avgPaceSec > 0) {
            val delta = view.avgPaceSec - targets.paceSec
            Caption(formatDelta(delta), color = if (delta <= 0) palette.power else palette.alert)
        }
    }
    Reading(formatPace(view.avgPaceSec), palette.ink, Modifier.weight(1f))
    if (targets.paceEnabled) Caption("target ${formatPaceShort(targets.paceSec.toDouble())}")
}

/** The split being rowed and the average so far, for where the finished splits have a panel of their own. */
@Composable
fun CurrentSplitPanel(
    view: LiveView,
    targets: Targets,
    modifier: Modifier = Modifier,
) {
    val meters = view.distanceM - view.splits.size * SPLIT_METERS
    Panel(
        "Split ${view.splits.size + 1}",
        modifier,
        legend = { Caption("${ceil(SPLIT_METERS - meters).toInt()} m left") },
    ) {
        Column(Modifier.fillMaxSize()) {
            Reading(formatPace(view.currentSplitPaceSec), palette.pace, Modifier.weight(1f))
            AveragePace(view, targets)
        }
    }
}

@Composable
fun StatTile(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String = "",
    color: Color = palette.ink,
) = Panel(title, modifier) { Reading(value, color, Modifier.fillMaxSize(), unit) }
