package io.a6.rowingbridge.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import io.a6.rowingbridge.GuideBy
import io.a6.rowingbridge.Zone
import io.a6.rowingbridge.session.LiveView
import io.a6.rowingbridge.session.formatElapsed
import io.a6.rowingbridge.session.formatInt
import io.a6.rowingbridge.session.formatMeters
import io.a6.rowingbridge.workout.GuideState
import io.a6.rowingbridge.workout.Measure
import io.a6.rowingbridge.workout.Remaining
import io.a6.rowingbridge.workout.Step
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.tolerance

private const val MOCKUP_UNITS = 1.5f
private const val ROW_START_SEC = 1.6
private const val DIAL_LOOKAHEAD_SEC = 8.0
private const val DIAL_DEGREES = 64f
private const val SPM_DIAL_CENTRE = 22f
private const val SPM_DIAL_HALF = 8f
private const val POWER_DIAL_HALF = 0.45

/** The main instrument of a guided workout: what to do now and how it is going. */
@Composable
fun GuidedGauge(
    state: GuideState,
    view: LiveView,
    guideBy: GuideBy,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val measurer = rememberTextMeasurer()
    val finished = state.finished
    val countdown = state.countdown
    val rateJudged = state.step.judgedBy == Measure.RATE
    val dialStep: Step =
        state.next?.takeIf { it.kind == StepKind.WORK && state.secondsToNext < DIAL_LOOKAHEAD_SEC }
            ?: state.step
    val stepStart = state.steps.getOrNull(state.stepIndex)?.startSec ?: state.timeSec
    val elapsedInStep = state.timeSec - stepStart
    val rowStart =
        !finished &&
            countdown == null &&
            state.step.kind == StepKind.WORK &&
            elapsedInStep in 0.0..<ROW_START_SEC
    val avgWatts = averageWatts(state.strokes, state.stepIndex)
    val baseColor =
        when {
            countdown != null -> palette.pace
            finished -> palette.distance
            else -> stepColor(state.step, palette)
        }
    val ringColor = guideRingColor(state, palette)
    val rateColor =
        when {
            finished || countdown != null -> {
                palette.ink
            }

            rateJudged -> {
                zoneColor(state.zone, state.step, palette)
            }

            else -> {
                val zone = rateBandZone(view.spm, state.step.target.spm)
                // A lower rate than asked is fine while it is meant to be easy.
                val allowed = if (zone == Zone.LOW && state.step.kind != StepKind.WORK) Zone.IN else zone
                zoneColor(allowed, state.step, palette)
            }
        }
    val powerColor =
        when {
            finished || countdown != null || rateJudged -> palette.ink
            state.zone == Zone.NONE -> palette.ink
            else -> zoneColor(state.zone, state.step, palette)
        }
    val description = gaugeDescription(state, view, guideBy)

    Canvas(modifier.semantics { contentDescription = description }) {
        val unit = size.minDimension / 412f

        fun px(value: Float) = unit * (value / MOCKUP_UNITS)

        fun font(value: Float) = px(value).toSp()

        fun anchor(yPx: Float) = center + Offset(0f, px(yPx))

        val progressCut = state.progress.toFloat() * 100f
        for (tick in 0 until 100) {
            val major = tick % 10 == 0
            val degrees = 180f + tick * 3.6f
            val color =
                when {
                    finished || tick >= progressCut -> baseColor
                    major -> palette.trackMajor
                    else -> palette.track
                }
            drawLine(
                color,
                polar(unit * if (major) 169f else 175f, degrees),
                polar(unit * 201f, degrees),
                strokeWidth = px(5f),
            )
        }

        ring(palette.raised, unit * 164f, 0f, 360f, px(14f))
        ring(ringColor, unit * 164f, 0f, 360f, px(14f))

        val dialRadius = unit * 145f
        val dialWidth = px(10f)
        ring(palette.raised, dialRadius, -DIAL_DEGREES, DIAL_DEGREES * 2, dialWidth, StrokeCap.Round)
        ring(palette.raised, dialRadius, 116f, DIAL_DEGREES * 2, dialWidth, StrokeCap.Round)
        if (!finished) {
            val rateFrom = spmDegrees(dialStep.target.spm - 1f)
            val rateTo = spmDegrees(dialStep.target.spm + 1f)
            ring(palette.power, dialRadius, rateFrom, rateTo - rateFrom, dialWidth)
            val powerTolerance = tolerance(dialStep, Measure.POWER)
            val targetW = dialStep.target.watts
            val powerHigh = powerDegrees(targetW + powerTolerance, targetW)
            val powerLow = powerDegrees(targetW - powerTolerance, targetW)
            ring(palette.power, dialRadius, powerHigh, powerLow - powerHigh, dialWidth)
        }

        val spmAngle = spmDegrees(view.spm.toFloat())
        drawLine(
            palette.ink,
            polar(unit * 133f, spmAngle),
            polar(unit * 155f, spmAngle),
            px(8f),
            StrokeCap.Round,
        )
        val powerAngle = powerDegrees(avgWatts, dialStep.target.watts)
        drawLine(
            palette.ink,
            polar(unit * 133f, powerAngle),
            polar(unit * 155f, powerAngle),
            px(8f),
            StrokeCap.Round,
        )

        fun number(
            text: String,
            yPx: Float,
            sizePx: Float,
            color: Color,
        ) = label(
            measurer,
            text,
            NumberStyle.copy(fontSize = font(sizePx), color = color),
            anchor(yPx),
        )

        fun caption(
            text: String,
            yPx: Float,
            sizePx: Float,
            color: Color = palette.muted,
        ) = label(
            measurer,
            text,
            TextStyle(fontSize = font(sizePx), color = color, fontWeight = FontWeight.SemiBold),
            anchor(yPx),
        )

        if (finished) {
            number(formatInt(view.spm), -104f, 88f, palette.ink)
            caption("SPM", -76f, 22f)
            number(formatMeters(view.distanceM), 56f, 160f, palette.distance)
            caption("m in total", 84f, 24f)
            number(bottomNumber(view, guideBy), 164f, 96f, palette.ink)
            caption(bottomCaption(guideBy), 188f, 20f)
        } else if (countdown != null) {
            if (countdown <= 3) {
                number(countdown.toString(), 118f, 330f, palette.pace)
            } else {
                number(formatInt(view.spm), -104f, 88f, palette.ink)
                caption("SPM", -76f, 22f)
                number(countdown.toString(), 56f, 160f, palette.pace)
                caption("seconds to go", 84f, 24f)
                number(bottomNumber(view, guideBy), 164f, 96f, palette.ink)
                caption(bottomCaption(guideBy), 188f, 20f)
            }
        } else if (rowStart) {
            number("ROW", 62f, 180f, palette.power)
        } else {
            number(formatInt(view.spm), -104f, 88f, rateColor)
            caption("SPM", -76f, 22f)
            number(remainingNumber(state.remaining), 56f, 160f, palette.ink)
            caption(remainingCaption(state.remaining), 84f, 24f)
            number(bottomNumber(view, guideBy), 164f, 96f, powerColor)
            caption(bottomCaption(guideBy), 188f, 20f)
        }
    }
}

/** Green for intervals, teal for everything that is meant to be easy. */
internal fun stepColor(
    step: Step,
    palette: Palette,
): Color = if (step.kind == StepKind.WORK) palette.power else palette.accent

/** The colour of the gauge ring, which also colours the rower's boat. */
internal fun guideRingColor(
    state: GuideState,
    palette: Palette,
): Color =
    when {
        state.countdown != null -> palette.pace
        state.finished -> palette.distance
        state.zone == Zone.LOW -> palette.rate
        state.zone == Zone.HIGH -> palette.alert
        else -> stepColor(state.step, palette)
    }

private fun zoneColor(
    zone: Zone,
    step: Step,
    palette: Palette,
): Color =
    when (zone) {
        Zone.IN -> stepColor(step, palette)
        Zone.LOW -> palette.rate
        Zone.HIGH -> palette.alert
        Zone.NONE -> palette.ink
    }

private fun clampDial(degrees: Float): Float = degrees.coerceIn(-DIAL_DEGREES, DIAL_DEGREES)

private fun spmDegrees(spm: Float): Float = clampDial((spm - SPM_DIAL_CENTRE) / SPM_DIAL_HALF * DIAL_DEGREES)

private fun powerDegrees(
    watts: Double,
    targetWatts: Double,
): Float {
    if (targetWatts <= 0.0) return 180f
    val relative = (watts / targetWatts - 1.0) / POWER_DIAL_HALF
    return 180f - clampDial((relative * DIAL_DEGREES).toFloat())
}

private fun gaugeDescription(
    state: GuideState,
    view: LiveView,
    guideBy: GuideBy,
): String =
    when {
        state.finished -> {
            "Finished, ${formatMeters(view.distanceM)} metres in total, ${formatElapsed(view.elapsedSec)}"
        }

        state.countdown != null -> {
            val next = state.next ?: state.step
            val target = targetTexts(next, guideBy).big
            "${stepName(state)}, ${nextIntervalName(state)}, $target, ${state.countdown} seconds to go"
        }

        else -> {
            val remaining =
                when (val value = state.remaining) {
                    is Remaining.Meters -> "${formatMeters(value.value)} metres left"
                    is Remaining.Seconds -> "${formatElapsed(value.value)} left"
                }
            val target = targetTexts(state.step, guideBy).big
            val instruction = "${cueVerb(state.cue, state.step)} $target"
            "$instruction, $remaining, ${formatInt(view.spm)} strokes per minute"
        }
    }
