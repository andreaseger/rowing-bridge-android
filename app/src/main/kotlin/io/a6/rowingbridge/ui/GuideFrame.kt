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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.a6.rowingbridge.workout.GuideState
import io.a6.rowingbridge.workout.Nudge
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private val SKIP_BUTTON_CLEARANCE = 68.dp

/** The panel moves about a pixel in this time, so more frames would only cost battery. */
private const val FRAME_PAUSE_MS = 60L

private class GuideAnimation {
    var state: GuideState? = null
    var arrivalState: GuideState? = null
    var arrivalNanos = 0L
}

/** The shared frame of the guided right-hand panel, with nudges and the skip button. */
@Composable
internal fun GuideFrame(
    state: GuideState,
    description: String,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
    draw: DrawScope.(GuideState, Double) -> Unit,
) {
    val palette = palette
    val shape = RoundedCornerShape(12.dp)
    val frameNanos = remember { mutableLongStateOf(0L) }
    val animation = remember { GuideAnimation() }
    animation.state = state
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
                .semantics { contentDescription = description },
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
            draw(current, offset)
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
