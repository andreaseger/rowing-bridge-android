package io.a6.rowingbridge.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Constraints
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/** Point on a circle, in degrees clockwise from the top. */
fun DrawScope.polar(
    radius: Float,
    degrees: Float,
): Offset {
    val radians = degrees * PI / 180
    return center + Offset((radius * sin(radians)).toFloat(), (-radius * cos(radians)).toFloat())
}

/** Arc around the centre, in degrees clockwise from the top. */
fun DrawScope.ring(
    color: Color,
    radius: Float,
    from: Float,
    sweep: Float,
    width: Float,
    cap: StrokeCap = StrokeCap.Butt,
) = drawArc(
    color = color,
    startAngle = from - 90,
    sweepAngle = sweep,
    useCenter = false,
    topLeft = center - Offset(radius, radius),
    size = Size(radius * 2, radius * 2),
    style = Stroke(width, cap = cap),
)

/** Draws text with [anchor] at its baseline; [align] 0 puts the anchor left, 0.5 centred, 1 right. */
fun DrawScope.label(
    measurer: TextMeasurer,
    text: AnnotatedString,
    style: TextStyle,
    anchor: Offset,
    align: Float = 0.5f,
) {
    val layout = measurer.measure(text, style, softWrap = false, maxLines = 1, constraints = Constraints())
    drawText(layout, topLeft = Offset(anchor.x - layout.size.width * align, anchor.y - layout.firstBaseline))
}

fun DrawScope.label(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    anchor: Offset,
    align: Float = 0.5f,
) = label(measurer, AnnotatedString(text), style, anchor, align)

/** Path through the points; null interrupts the line. */
fun linePath(points: Iterable<Offset?>): Path {
    val path = Path()
    var drawing = false
    for (point in points) {
        when {
            point == null -> drawing = false
            drawing -> path.lineTo(point.x, point.y)
            else -> path.moveTo(point.x, point.y).also { drawing = true }
        }
    }
    return path
}

/** Two staggered columns of squares, the finished line of the track and the boats. */
fun DrawScope.checkeredLine(
    x: Float,
    sx: Float,
    sy: Float,
    color: Color,
) {
    val cell = 10f
    for (row in 0 until 26) {
        for (col in 0 until 2) {
            val left = x + col * cell
            val top = row * cell * 2 + if (col == 1) cell else 0f
            drawRect(color, Offset(left * sx, top * sy), Size(cell * sx, cell * sy))
        }
    }
}

/** The next round number that makes a good end of an axis. */
fun niceCeiling(value: Double): Double {
    if (value <= 0) return 1.0
    val power = 10.0.pow(floor(log10(value)))
    return listOf(1.0, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0).first { it * power >= value * 0.9999 } * power
}

/** Round values between [from] and [to], at most about four of them. */
fun axisTicks(
    from: Double,
    to: Double,
    steps: List<Int>,
): List<Double> {
    val step = steps.firstOrNull { (to - from) / it <= 4 } ?: steps.last()
    return generateSequence(ceil(from / step) * step) { it + step }.takeWhile { it <= to }.toList()
}
