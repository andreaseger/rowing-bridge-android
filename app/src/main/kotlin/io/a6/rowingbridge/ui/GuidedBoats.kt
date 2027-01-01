package io.a6.rowingbridge.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import io.a6.rowingbridge.workout.GuideState
import io.a6.rowingbridge.workout.StepKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

private const val BOAT_UPPER_Y = 200f
private const val BOAT_LOWER_Y = 360f
private const val BOAT_MID_Y = (BOAT_UPPER_Y + BOAT_LOWER_Y) / 2f
private const val BOAT_DIVIDER_Y = BOAT_MID_Y
private const val BOAT_HULL_HALF_WIDTH = 15f
private const val BOAT_BUOY_SPACING_M = 10.0
private const val BOAT_LABEL_GAP = 74f

/** A race against a pace boat on two lanes, seen from above. */
@Composable
fun GuidedBoats(
    state: GuideState,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val measurer = rememberTextMeasurer()
    val path = remember { Path() }
    GuideFrame(state, boatDescription(state), onSkip, modifier) { current, offset ->
        drawBoats(current, offset, measurer, palette, path)
    }
}

private fun boatDescription(state: GuideState): String {
    val gap = paceBoatGap(state)
    val base = stepName(state)
    return when {
        state.finished -> {
            "$base, finished"
        }

        gap != null -> {
            "$base, ${boatGapText(gap).lowercase()}, pace boat"
        }

        countdownPaceBoat(state) -> {
            "$base, level with pace boat, ${state.countdown} seconds to go"
        }

        state.step.kind == StepKind.WARM_UP -> {
            "$base, Row yourself warm"
        }

        else -> {
            base
        }
    }
}

private fun DrawScope.drawBoats(
    state: GuideState,
    offset: Double,
    measurer: TextMeasurer,
    palette: Palette,
    path: Path,
) {
    val sx = size.width / TRACK_WIDTH
    val sy = size.height / TRACK_HEIGHT
    val u = minOf(sx, sy)
    val nowSec = state.timeSec + offset
    val rowerDistance = extrapolatedDistance(state, offset)
    val advance = rowerDistance - state.distanceM
    val racing = paceBoatGap(state) != null
    val countdown = countdownPaceBoat(state)
    val pacePresent = racing || countdown
    val gap = if (racing) extrapolatedGap(state, offset) ?: 0.0 else 0.0

    val rowerY: Float
    val rowerX: Float
    val paceX: Float
    var paceClamped = 0
    if (pacePresent) {
        val layout = boatLayout(gap)
        rowerX = layout.rowerX
        paceX = layout.paceX
        paceClamped = layout.paceClamped
        rowerY = BOAT_LOWER_Y
    } else {
        rowerX = BOAT_CENTER_X
        paceX = BOAT_CENTER_X
        rowerY = BOAT_MID_Y
    }

    fun style(
        px: Float,
        color: Color,
        weight: FontWeight = FontWeight.Medium,
    ) = TextStyle(fontSize = (px * u).toSp(), color = color, fontWeight = weight)

    drawLine(
        palette.track,
        Offset(0f, BOAT_DIVIDER_Y * sy),
        Offset(size.width, BOAT_DIVIDER_Y * sy),
        1.5f * u,
    )
    val leftM = rowerDistance + (0.0 - rowerX) / BOAT_UNITS_PER_M
    val rightM = rowerDistance + (TRACK_WIDTH - rowerX) / BOAT_UNITS_PER_M
    val firstBuoy = ceil(leftM / BOAT_BUOY_SPACING_M).toInt()
    val lastBuoy = floor(rightM / BOAT_BUOY_SPACING_M).toInt()
    for (index in firstBuoy..lastBuoy) {
        val buoyM = index * BOAT_BUOY_SPACING_M
        val x = rowerX + ((buoyM - rowerDistance) * BOAT_UNITS_PER_M).toFloat()
        drawCircle(palette.trackMajor, 4.5f * u, Offset(x * sx, BOAT_DIVIDER_Y * sy))
    }

    val finishM = finishLineAheadM(state)
    if (finishM != null) {
        val finishX = rowerX + ((finishM - advance) * BOAT_UNITS_PER_M).toFloat()
        if (finishX > 0f && finishX < TRACK_WIDTH) {
            checkeredLine(finishX, sx, sy, palette.ink)
        }
    }

    val rowerPhase = oarPhase(nowSec, rowerStrokeSec(state), rowerRate(state))
    val rowerColor = guideRingColor(state, palette)
    if (pacePresent) {
        val paceStep = if (countdown) state.next ?: state.step else state.step
        val pacePhase = oarPhase(nowSec, 0.0, paceStep.target.spm.toDouble())
        drawScull(paceX, BOAT_UPPER_Y, palette.muted, pacePhase, path, palette, sx, sy, u)
        label(
            measurer,
            "pace boat",
            style(20f, palette.muted),
            Offset(paceX * sx, (BOAT_UPPER_Y - BOAT_LABEL_GAP + 10f) * sy),
            align = 0.5f,
        )
        if (paceClamped != 0) {
            val y = BOAT_UPPER_Y
            val tipX = if (paceClamped < 0) 3f else TRACK_WIDTH - 3f
            val baseX = if (paceClamped < 0) 17f else TRACK_WIDTH - 17f
            drawLine(
                palette.ink,
                Offset(baseX * sx, (y - 12f) * sy),
                Offset(tipX * sx, y * sy),
                3.5f * u,
                StrokeCap.Round,
            )
            drawLine(
                palette.ink,
                Offset(baseX * sx, (y + 12f) * sy),
                Offset(tipX * sx, y * sy),
                3.5f * u,
                StrokeCap.Round,
            )
        }
    }
    drawScull(rowerX, rowerY, rowerColor, rowerPhase, path, palette, sx, sy, u)
    label(
        measurer,
        "you",
        style(20f, palette.muted),
        Offset(rowerX * sx, (rowerY + BOAT_LABEL_GAP) * sy),
        align = 0.5f,
    )

    val topText: String
    val topColor: Color
    if (pacePresent) {
        topText = if (countdown) "Get ready" else boatGapText(gap)
        topColor =
            when {
                abs(gap) < 1.0 -> palette.ink
                gap > 0.0 -> palette.power
                else -> palette.rate
            }
    } else if (!state.finished && state.step.kind == StepKind.WARM_UP) {
        topText = "Row yourself warm"
        topColor = palette.muted
    } else {
        return
    }
    label(
        measurer,
        topText,
        NumberStyle.copy(fontSize = (48f * u).toSp(), color = topColor, fontWeight = FontWeight.Bold),
        Offset(24f * sx, 58f * sy),
        align = 0f,
    )
}

private fun DrawScope.drawScull(
    x: Float,
    y: Float,
    color: Color,
    phase: Float,
    path: Path,
    palette: Palette,
    sx: Float,
    sy: Float,
    u: Float,
) {
    val angle = sin(phase * 2f * PI.toFloat()) * 0.65f
    val reachX = sin(angle) * 42f
    val reachY = cos(angle) * 46f
    val lockX = x + 8f
    drawLine(
        color,
        Offset(lockX * sx, (y - 5f) * sy),
        Offset((lockX + reachX) * sx, (y - reachY) * sy),
        4.5f * u,
        StrokeCap.Round,
    )
    drawLine(
        color,
        Offset(lockX * sx, (y + 5f) * sy),
        Offset((lockX + reachX) * sx, (y + reachY) * sy),
        4.5f * u,
        StrokeCap.Round,
    )
    val half = BOAT_LENGTH / 2f
    path.reset()
    path.moveTo((x - half) * sx, y * sy)
    path.cubicTo(
        (x - 66f) * sx,
        (y - BOAT_HULL_HALF_WIDTH) * sy,
        (x + 60f) * sx,
        (y - BOAT_HULL_HALF_WIDTH) * sy,
        (x + half) * sx,
        y * sy,
    )
    path.cubicTo(
        (x + 60f) * sx,
        (y + BOAT_HULL_HALF_WIDTH) * sy,
        (x - 66f) * sx,
        (y + BOAT_HULL_HALF_WIDTH) * sy,
        (x - half) * sx,
        y * sy,
    )
    path.close()
    drawPath(path, color)
    drawCircle(palette.ink, 6f * u, Offset((x - 12f) * sx, y * sy))
}
