package io.a6.rowingbridge.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.a6.rowingbridge.session.Metric
import io.a6.rowingbridge.session.Sample
import io.a6.rowingbridge.session.Split
import io.a6.rowingbridge.session.formatDecimal
import io.a6.rowingbridge.session.formatDuration
import io.a6.rowingbridge.session.formatInt
import io.a6.rowingbridge.session.formatPace
import io.a6.rowingbridge.session.formatPaceShort
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

fun Sample.valueOf(metric: Metric): Double? =
    when (metric) {
        Metric.PACE -> paceSec
        Metric.SPM -> spm.takeIf { paceSec != null }
        Metric.WATTS -> watts.takeIf { paceSec != null }
        Metric.HEART_RATE -> heartRate?.toDouble()
    }

/** Values averaged into as many buckets as can be told apart on screen. */
private class Curve(
    val metric: Metric,
    samples: List<Sample>,
    maxPoints: Int,
) {
    val points: List<Pair<Double, Double?>> =
        samples.chunked(max(1, ceil(samples.size / maxPoints.toDouble()).toInt())) { bucket ->
            val values = bucket.mapNotNull { it.valueOf(metric) }
            bucket.first().timeSec to if (values.isEmpty()) null else values.average()
        }
    private val values = points.mapNotNull { it.second }.sorted()

    /** Pace is better when it is lower, and single slow strokes shouldn't squash the rest. */
    val low =
        when {
            values.isEmpty() -> 0.0
            metric == Metric.PACE -> floor((values.first() - 3) / 5) * 5
            metric == Metric.SPM -> max(0.0, floor(values.first() - 2))
            else -> max(0.0, floor((values.first() - 20) / 25) * 25)
        }
    val high =
        when {
            values.isEmpty() -> 1.0
            metric == Metric.PACE -> max(low + 10, ceil((values[(values.lastIndex * 0.98).toInt()] + 3) / 5) * 5)
            metric == Metric.SPM -> ceil(values.last() + 2)
            else -> ceil(values.last() * 1.08 / 25) * 25
        }
    val best =
        points
            .filter {
                it.second != null
            }.let { p -> if (metric == Metric.PACE) p.minByOrNull { it.second!! } else p.maxByOrNull { it.second!! } }
}

/** Stacked charts of the session. With [windowSec], only the time before now. */
@Composable
fun Timeline(
    samples: List<Sample>,
    averages: Map<Metric, Double>,
    modifier: Modifier = Modifier,
    windowSec: Int? = null,
    splits: List<Split> = emptyList(),
) {
    val palette = palette
    val measurer = rememberTextMeasurer()
    Canvas(modifier.fillMaxSize()) {
        if (samples.isEmpty()) return@Canvas
        val end = samples.last().timeSec
        val start = if (windowSec != null) max(0.0, end - windowSec) else 0.0
        val chart =
            ChartArea(
                right = size.width - 36.dp.toPx(),
                bottom = size.height - 20.dp.toPx(),
                startSec = start,
                endSec = max(end, start + 10),
            )

        splits
            .filterNot { it.partial }
            .runningFold(0.0) { sum, split -> sum + split.timeSec }
            .drop(1)
            .forEach { time ->
                drawLine(
                    palette.line,
                    Offset(chart.x(time), 0f),
                    Offset(chart.x(time), chart.bottom),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())),
                )
            }

        val gap = 10.dp.toPx()
        val height = (chart.bottom - gap * (averages.size - 1)) / averages.size
        averages.entries.forEachIndexed { index, (metric, average) ->
            val curve = Curve(metric, samples, maxPoints = (size.width / 3.dp.toPx()).toInt().coerceAtLeast(10))
            drawMetric(
                measurer,
                palette,
                chart,
                curve,
                average,
                top = index * (height + gap),
                height,
                live = windowSec != null,
            )
        }
        drawTimeAxis(measurer, palette, chart, live = windowSec != null)
    }
}

private class ChartArea(
    val right: Float,
    val bottom: Float,
    val startSec: Double,
    val endSec: Double,
) {
    fun x(timeSec: Double) = (right * (timeSec - startSec) / (endSec - startSec)).toFloat()
}

private fun DrawScope.drawMetric(
    measurer: TextMeasurer,
    palette: Palette,
    chart: ChartArea,
    curve: Curve,
    average: Double,
    top: Float,
    height: Float,
    live: Boolean,
) {
    fun y(value: Double): Float {
        val fraction = ((value - curve.low) / (curve.high - curve.low)).coerceIn(0.0, 1.0)
        val inset = 3.dp.toPx()
        val offset = (height - 2 * inset) * (if (curve.metric == Metric.PACE) fraction else 1 - fraction)
        return top + inset + offset.toFloat()
    }

    val color = palette.colorOf(curve.metric)
    val text = NumberStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.muted)
    val steps = if (curve.metric == Metric.PACE) listOf(5, 10, 15, 30, 60) else listOf(1, 2, 5, 10, 25, 50, 100, 200)

    drawRect(palette.background.copy(alpha = 0.5f), Offset(0f, top), Size(chart.right, height))
    for (tick in axisTicks(curve.low, curve.high, steps)) {
        drawLine(palette.line.copy(alpha = 0.4f), Offset(0f, y(tick)), Offset(chart.right, y(tick)))
        val value = if (curve.metric == Metric.PACE) formatPaceShort(tick) else formatInt(tick)
        label(measurer, value, text, Offset(chart.right + 6.dp.toPx(), y(tick) + 4.dp.toPx()), align = 0f)
    }
    drawPath(
        linePath(curve.points.map { (time, value) -> value?.let { Offset(chart.x(time), y(it)) } }),
        color,
        style = Stroke(2.dp.toPx(), join = StrokeJoin.Round),
    )
    if (average in curve.low..curve.high) {
        drawLine(
            palette.ink.copy(alpha = 0.7f),
            Offset(0f, y(average)),
            Offset(chart.right, y(average)),
            1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
        )
    }
    val name =
        when (curve.metric) {
            Metric.PACE -> "Pace ⌀ ${formatPace(average)}"
            Metric.SPM -> "Rate ⌀ ${formatDecimal(average)}"
            Metric.WATTS -> "Power ⌀ ${formatInt(average)}"
            Metric.HEART_RATE -> "Heart ⌀ ${formatInt(average)}"
        }
    label(measurer, name, text.copy(color = color), Offset(6.dp.toPx(), top + height - 6.dp.toPx()), align = 0f)

    val (bestTime, bestValue) = curve.best ?: return
    if (live || bestValue == null) return
    val dot = Offset(chart.x(bestTime), y(bestValue))
    drawCircle(color, 4.dp.toPx(), dot)
    val best =
        when (curve.metric) {
            Metric.PACE -> "best ${formatPaceShort(bestValue)}"
            Metric.SPM -> "max ${formatInt(bestValue)}"
            Metric.WATTS -> "peak ${formatInt(bestValue)}"
            Metric.HEART_RATE -> "max ${formatInt(bestValue)}"
        }
    val onRight = dot.x < chart.right * 0.7f
    label(
        measurer,
        best,
        text.copy(color = palette.ink),
        Offset(dot.x + (if (onRight) 8 else -8).dp.toPx(), max(dot.y + 4.dp.toPx(), top + 12.dp.toPx())),
        align = if (onRight) 0f else 1f,
    )
}

private fun DrawScope.drawTimeAxis(
    measurer: TextMeasurer,
    palette: Palette,
    chart: ChartArea,
    live: Boolean,
) {
    val style = NumberStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.muted)
    val duration = chart.endSec - chart.startSec
    val maxLabels = (chart.right / 70.dp.toPx()).coerceIn(2f, 7f)
    val step = listOf(15, 30, 60, 120, 300, 600, 900, 1800, 3600).firstOrNull { duration / it <= maxLabels } ?: 7200
    var offset = 0.0
    while (offset <= duration) {
        val time = if (live) chart.endSec - offset else offset
        val text =
            when {
                !live -> formatDuration(time)
                offset == 0.0 -> "now"
                else -> "−${formatDuration(offset)}"
            }
        val x = chart.x(time)
        val align =
            if (x < 20.dp.toPx()) {
                0f
            } else if (x > chart.right - 20.dp.toPx()) {
                1f
            } else {
                0.5f
            }
        label(measurer, text, style, Offset(x, size.height - 4.dp.toPx()), align)
        offset += step
    }
}

fun Palette.colorOf(metric: Metric): Color =
    when (metric) {
        Metric.PACE -> pace
        Metric.SPM -> rate
        Metric.WATTS -> power
        Metric.HEART_RATE -> alert
    }
