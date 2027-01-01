package io.a6.rowingbridge.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.a6.rowingbridge.GuideBy
import io.a6.rowingbridge.Zone
import io.a6.rowingbridge.session.LiveView
import io.a6.rowingbridge.session.formatDecimal
import io.a6.rowingbridge.session.formatElapsed
import io.a6.rowingbridge.session.formatMeters
import io.a6.rowingbridge.session.formatPace
import io.a6.rowingbridge.workout.GuideState
import io.a6.rowingbridge.workout.StepKind

/** The step and what to do now, in the colour of its tone. */
@Composable
fun GuidedHead(
    state: GuideState,
    guideBy: GuideBy,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val content = headContent(state, guideBy)
    val shape = RoundedCornerShape(if (compact) 10.dp else 11.dp)
    val background =
        when (content.tone) {
            HeadTone.NORMAL -> palette.panel
            HeadTone.COUNTDOWN -> palette.pace
            HeadTone.FINISHED -> palette.distance
        }
    val titleColor = if (content.tone == HeadTone.NORMAL) palette.muted else palette.onAccent
    val bigColor =
        when {
            content.tone != HeadTone.NORMAL -> palette.onAccent
            state.zone == Zone.LOW -> palette.rate
            state.zone == Zone.HIGH -> palette.alert
            state.step.kind == StepKind.WORK -> palette.power
            else -> palette.ink
        }
    val smallColor = if (content.tone == HeadTone.NORMAL) palette.muted else palette.onAccent.copy(alpha = 0.8f)
    val rightColor = if (content.tone == HeadTone.NORMAL) palette.ink else palette.onAccent
    val titleSp = if (compact) 13f else 21f
    val bigSp = if (compact) 26f else 46f
    val horizontal = if (compact) 12.dp else 19.dp
    val vertical = if (compact) 5.dp else 6.dp
    val text =
        buildAnnotatedString {
            append(content.instruction)
            content.small?.let { small ->
                withStyle(SpanStyle(color = smallColor, fontSize = 0.42.em, fontWeight = FontWeight.Medium)) {
                    append("  ")
                    append(small)
                }
            }
        }
    Column(
        modifier
            .clip(shape)
            .background(background)
            .border(1.5.dp, palette.raised, shape)
            .padding(PaddingValues(horizontal = horizontal, vertical = vertical)),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        BasicText(
            content.title,
            Modifier.fillMaxWidth(),
            style =
                TextStyle(
                    fontSize = titleSp.sp,
                    color = titleColor,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 1.05.em,
                ),
            maxLines = 1,
            autoSize =
                TextAutoSize
                    .StepBased(minFontSize = (titleSp * 0.6f).sp, maxFontSize = titleSp.sp, stepSize = 1.sp),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            BasicText(
                text,
                Modifier.weight(1f),
                style = NumberStyle.copy(color = bigColor, lineHeight = 1.05.em),
                maxLines = 1,
                autoSize =
                    TextAutoSize
                        .StepBased(minFontSize = (bigSp * 0.55f).sp, maxFontSize = bigSp.sp, stepSize = 1.sp),
            )
            content.right?.let { right ->
                BasicText(
                    right,
                    Modifier.padding(start = 8.dp),
                    style = NumberStyle.copy(fontSize = bigSp.sp, color = rightColor, lineHeight = 1.05.em),
                    maxLines = 1,
                )
            }
        }
    }
}

/** The four totals for the session so far. */
@Composable
fun GuidedStatTiles(
    view: LiveView,
    modifier: Modifier = Modifier,
) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    val tile = Modifier.weight(1f).fillMaxHeight()
    if (view.heartRateSeen) StatTile("Heart", view.heartRate?.toString() ?: "–", tile, "bpm", palette.alert)
    StatTile("Time", formatElapsed(view.elapsedSec), tile)
    StatTile("Distance", formatMeters(view.distanceM), tile, "m")
    StatTile("Avg pace", formatPace(view.avgPaceSec), tile)
    StatTile("Avg SPM", formatDecimal(view.avgSpm), tile)
}

/** The plan at a glance: a bar per step, filled as the session advances. */
@Composable
fun GuidedStrip(
    state: GuideState,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val measurer = rememberTextMeasurer()
    val shape = RoundedCornerShape(12.dp)
    val layout = stripLayout(state)
    val left = stripLeftText(state)
    val right = stripRightText(state)
    Box(
        modifier
            .clip(shape)
            .background(palette.panel)
            .border(1.5.dp, palette.raised, shape),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val sx = size.width / STRIP_WIDTH
            val sy = size.height / STRIP_HEIGHT
            val u = minOf(sx, sy)

            fun style(
                px: Float,
                color: Color,
                weight: FontWeight = FontWeight.Medium,
            ) = TextStyle(fontSize = (px * u).toSp(), color = color, fontWeight = weight)

            val caption = style(23f, palette.ink)
            label(measurer, left, caption, Offset(STRIP_MARGIN * sx, 34f * sy), align = 0f)
            if (right != null) {
                label(
                    measurer,
                    right,
                    style(23f, palette.power),
                    Offset((STRIP_WIDTH - STRIP_MARGIN) * sx, 34f * sy),
                    align = 1f,
                )
            }
            val innerWidth = STRIP_WIDTH - 2 * STRIP_MARGIN
            val baseline = STRIP_HEIGHT - STRIP_BOTTOM
            for (bar in layout.bars) {
                val x = (STRIP_MARGIN + bar.startFraction * innerWidth + 1.5f) * sx
                val width = ((bar.endFraction - bar.startFraction) * innerWidth - 3f) * sx
                if (width <= 0f) continue
                val height = bar.heightFraction * STRIP_HEIGHT * sy
                val top = baseline * sy - height
                val corner = CornerRadius(4f * u)
                drawRoundRect(palette.track, Offset(x, top), Size(width, height), corner)
                if (bar.fill > 0f) {
                    val fillColor = stepColor(bar.step, palette)
                    clipRect(x, top, x + width * bar.fill, top + height) {
                        drawRoundRect(fillColor, Offset(x, top), Size(width, height), corner)
                    }
                }
                val text = stripBarLabel(state, bar) ?: continue
                val filled = stripBarFilled(state, bar)
                val fontSize = if (filled) 19f else 26f
                val lift = (bar.heightFraction * STRIP_HEIGHT / 2 - fontSize * 0.36f).coerceAtLeast(4f)
                val textStyle =
                    NumberStyle.copy(
                        fontSize = (fontSize * u).toSp(),
                        color = if (filled) palette.onAccent else palette.ink,
                    )
                val textWidth =
                    measurer
                        .measure(
                            text,
                            textStyle,
                            softWrap = false,
                            maxLines = 1,
                            constraints = Constraints(),
                        ).size.width
                        .toFloat()
                if (fitsBar(width, textWidth, 1f * u)) {
                    label(measurer, text, textStyle, Offset(x + width / 2f, (baseline - lift) * sy), align = 0.5f)
                }
            }
            layout.markerFraction?.let { marker ->
                val mx = STRIP_MARGIN + marker * innerWidth
                drawRoundRect(
                    palette.ink,
                    Offset(mx * sx - 2.5f * u, 42f * sy),
                    Size(5f * u, 96f * sy),
                    CornerRadius(2f * u),
                )
            }
        }
    }
}
