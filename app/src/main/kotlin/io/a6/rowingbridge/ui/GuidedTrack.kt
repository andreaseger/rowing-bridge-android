package io.a6.rowingbridge.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.a6.rowingbridge.GuideBy
import io.a6.rowingbridge.Zone
import io.a6.rowingbridge.workout.GuideState
import io.a6.rowingbridge.workout.Nudge
import io.a6.rowingbridge.workout.StepKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.max

/** The workout over time: channels to hold, dots for strokes and the goal ahead. */
@Composable
fun GuidedTrack(
    state: GuideState,
    guideBy: GuideBy,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val measurer = rememberTextMeasurer()
    val shape = RoundedCornerShape(12.dp)
    val frameNanos = remember { mutableLongStateOf(0L) }
    val animation = remember { TrackAnimation() }
    animation.state = state
    val scene = remember(state) { TrackScene(state) }
    LaunchedEffect(Unit) {
        while (isActive) {
            withFrameNanos { frameNanos.longValue = it }
            delay(FRAME_PAUSE_MS)
        }
    }
    Box(
        modifier
            .clip(shape)
            .background(palette.panel)
            .border(1.5.dp, palette.raised, shape),
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = trackDescription(state) },
        ) {
            val current = animation.state ?: return@Canvas
            val nowNanos = frameNanos.longValue
            if (animation.arrivalState !== current || animation.arrivalNanos == 0L) {
                animation.arrivalState = current
                if (nowNanos != 0L) animation.arrivalNanos = nowNanos
            }
            val offset =
                if (nowNanos > animation.arrivalNanos) {
                    extrapolationSec(animation.arrivalNanos, nowNanos)
                } else {
                    0.0
                }
            drawTrack(scene, current.timeSec + offset, guideBy, measurer, palette)
        }
        val skipClearance = if (state.canSkip) SKIP_BUTTON_CLEARANCE else 0.dp
        NudgeOverlay(state, Modifier.align(Alignment.BottomCenter).padding(bottom = skipClearance))
        if (state.canSkip) {
            Button(
                onClick = onSkip,
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp)
                        .heightIn(min = 48.dp),
            ) {
                Text("That's my limit", maxLines = 1)
            }
        }
    }
}

private val SKIP_BUTTON_CLEARANCE = 68.dp

/** The track moves about a pixel in this time, so more frames would only cost battery. */
private const val FRAME_PAUSE_MS = 60L

/** Everything that stays the same between two readings. */
private class TrackScene(
    val state: GuideState,
) {
    val axis = trackAxis(state.workout)
    val steps = trackSteps(state, state.timeSec)
    val goalSec = trackGoalSec(state, steps)
}

private class TrackAnimation {
    var state: GuideState? = null
    var arrivalState: GuideState? = null
    var arrivalNanos = 0L
}

private class NudgeHolder {
    var nudge: Nudge? = null
    var text = ""
}

@Composable
private fun NudgeOverlay(
    state: GuideState,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val holder = remember { NudgeHolder() }
    val nudge = state.nudge
    if (nudge != null && holder.nudge != nudge) {
        holder.nudge = nudge
        holder.text = nudgeText(nudge, state.remaining)
    }
    val alpha by animateFloatAsState(
        targetValue = if (nudge != null) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "nudge",
    )
    if (holder.nudge != null && (nudge != null || alpha > 0f)) {
        Box(
            modifier
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .graphicsLayer { this.alpha = alpha }
                .clip(RoundedCornerShape(12.dp))
                .background(palette.pace, RoundedCornerShape(12.dp))
                .padding(horizontal = 18.dp, vertical = 10.dp),
        ) {
            BasicText(
                holder.text,
                style = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold, color = palette.onAccent),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 28.sp, stepSize = 1.sp),
            )
        }
    }
}

private fun trackDescription(state: GuideState): String {
    val parts = mutableListOf(stepName(state))
    state.streak.takeIf { it > 2 && state.step.kind == StepKind.WORK }?.let { parts += "$it strokes in a row" }
    state.score?.let { parts += "${(it * 100).toInt()}% in the channel" }
    return parts.joinToString(", ")
}

private fun DrawScope.drawTrack(
    scene: TrackScene,
    nowSec: Double,
    guideBy: GuideBy,
    measurer: TextMeasurer,
    palette: Palette,
) {
    val sx = size.width / TRACK_WIDTH
    val sy = size.height / TRACK_HEIGHT
    val u = minOf(sx, sy)
    val state = scene.state
    val axis = scene.axis
    val steps = scene.steps
    val goalSec = scene.goalSec

    fun textStyle(
        px: Float,
        color: Color,
        weight: FontWeight = FontWeight.Medium,
    ) = TextStyle(fontSize = (px * u).toSp(), color = color, fontWeight = weight)

    for (tick in axisTicks(axis.min, axis.max, listOf(5, 10, 20, 25, 50, 100))) {
        val y = trackY(tick, axis) * sy
        drawLine(palette.track, Offset(0f, y), Offset(size.width, y), 1.5f * u)
    }

    for (trackStep in steps) {
        val startDesign = trackX(trackStep.startSec, nowSec)
        val endDesign = trackX(trackStep.endSec, nowSec)
        val x0 = startDesign * sx
        val x1 = endDesign * sx
        if (x1 < 0f || x0 > size.width) continue
        val band = trackBand(trackStep.step, axis)
        val yHigh = trackY(band.endInclusive, axis)
        val yLow = trackY(band.start, axis)
        val color = stepColor(trackStep.step, palette)
        drawRoundRect(
            color.copy(alpha = 0.26f),
            Offset(x0, yHigh * sy),
            Size(x1 - x0, (yLow - yHigh) * sy),
            CornerRadius(6f * u),
        )
        val inset = 4f * sx
        val bx0 = x0 + inset
        val bx1 = x1 - inset
        if (bx1 > bx0) {
            drawLine(color, Offset(bx0, yHigh * sy), Offset(bx1, yHigh * sy), 3f * u)
            drawLine(color, Offset(bx0, yLow * sy), Offset(bx1, yLow * sy), 3f * u)
        }
        if (trackStep.step.kind == StepKind.WORK) {
            drawLine(palette.power, Offset(x0, yHigh * sy), Offset(x0, size.height), 3f * u)
        }
        val labelStart = max(startDesign + 12f, TRACK_NOW_X + 34f)
        if (endDesign - labelStart > 120f) {
            label(
                measurer,
                channelLabel(trackStep.step, guideBy),
                textStyle(25f, palette.ink),
                Offset(labelStart * sx, (yHigh - 14f) * sy),
                align = 0f,
            )
        }
    }

    val goalDesign = trackX(goalSec, nowSec)
    if (goalDesign > 0f && goalDesign < TRACK_WIDTH) {
        val cell = 10f
        for (row in 0 until 26) {
            for (col in 0 until 2) {
                val x = goalDesign + col * cell
                val y = row * cell * 2 + if (col == 1) cell else 0f
                drawRect(palette.ink, Offset(x * sx, y * sy), Size(cell * sx, cell * sy))
            }
        }
    }

    val nowX = TRACK_NOW_X * sx
    drawLine(palette.trackMajor, Offset(nowX, 74f * sy), Offset(nowX, size.height), 2f * u)

    val strokes = state.strokes
    val points =
        strokes.map { stroke ->
            val x = trackX(stroke.timeSec, nowSec) * sx
            val value = if (axis.rate) stroke.spm else stroke.watts
            Offset(x, trackY(value.coerceIn(axis.min, axis.max), axis) * sy)
        }
    if (points.size > 1) {
        drawPath(linePath(points), palette.muted, alpha = 0.5f, style = Stroke(2f * u))
    }
    points.forEachIndexed { index, point ->
        val stroke = strokes[index]
        val last = index == strokes.lastIndex
        // The newest stroke isn't scored yet, so it shows how the last few went.
        val zone = if (last && stroke.zone == Zone.NONE && !state.finished) state.zone else stroke.zone
        val color =
            when (zone) {
                Zone.NONE -> palette.muted
                Zone.IN -> stepColor(state.workout.steps[stroke.stepIndex], palette)
                Zone.LOW -> palette.rate
                Zone.HIGH -> palette.alert
            }
        val radius = (if (last) 15f else 8f) * u
        drawCircle(color, radius, point)
        if (last) drawCircle(palette.ink, radius, point, style = Stroke(4f * u))
    }

    if (!state.finished && state.step.kind == StepKind.WORK && state.streak > 2) {
        val numberText = state.streak.toString()
        val numberStyle =
            NumberStyle.copy(fontSize = (56f * u).toSp(), color = palette.power, fontWeight = FontWeight.Bold)
        val numberWidth =
            measurer
                .measure(
                    numberText,
                    numberStyle,
                    softWrap = false,
                    maxLines = 1,
                    constraints = Constraints(),
                ).size.width / sx
        label(measurer, numberText, numberStyle, Offset(24f * sx, 58f * sy), align = 0f)
        label(
            measurer,
            "strokes in a row",
            textStyle(23f, palette.muted),
            Offset((24f + numberWidth + 10f) * sx, 56f * sy),
            align = 0f,
        )
    } else if (!state.finished && state.step.kind == StepKind.WARM_UP) {
        label(
            measurer,
            "Every stroke is a dot. Keep it in the channel.",
            textStyle(23f, palette.muted),
            Offset(24f * sx, 44f * sy),
            align = 0f,
        )
    }
}
