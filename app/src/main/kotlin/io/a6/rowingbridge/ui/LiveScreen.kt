package io.a6.rowingbridge.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.a6.rowingbridge.AntStatus
import io.a6.rowingbridge.Settings
import io.a6.rowingbridge.session.LiveView
import io.a6.rowingbridge.session.Metric
import io.a6.rowingbridge.session.SessionTracker
import io.a6.rowingbridge.session.formatDecimal
import io.a6.rowingbridge.session.formatInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Made to be read from the rowing seat and never touched; tablets get the extra panels. */
@Composable
fun LiveScreen(
    view: LiveView,
    settings: Settings,
    rowerConnected: Boolean,
    ant: AntStatus,
    onAllowStick: () -> Unit,
    onStop: () -> Unit,
) = BoxWithConstraints(
    Modifier
        .fillMaxSize()
        .background(palette.background)
        .windowInsetsPadding(WindowInsets.displayCutout),
) {
    val width = maxWidth
    val height = maxHeight
    val gauge = @Composable { modifier: Modifier -> LiveGauge(view, settings.targets, settings.lapMeters, modifier) }
    if (width > height) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                gauge(Modifier.fillMaxSize().padding(4.dp))
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusLights(rowerConnected, ant, settings.record, onAllowStick)
                }
                HoldToStop(onStop, Modifier.align(Alignment.BottomStart).padding(10.dp))
            }
            val large = width >= 1000.dp && height >= 640.dp
            Panels(view, settings, large, Modifier.weight(1f).padding(top = 8.dp, bottom = 8.dp, end = 8.dp))
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            // Never more than about half the height, so the panels keep their space.
            val gaugeSize = minOf(width, height * 0.52f)
            gauge(Modifier.align(Alignment.CenterHorizontally).size(gaugeSize).padding(4.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusLights(rowerConnected, ant, settings.record, onAllowStick)
                Box(Modifier.weight(1f))
                HoldToStop(onStop)
            }
            val large = width >= 600.dp && height >= 1000.dp
            Panels(view, settings, large, Modifier.weight(1f).padding(8.dp))
        }
    }
}

@Composable
private fun Panels(
    view: LiveView,
    settings: Settings,
    large: Boolean,
    modifier: Modifier,
) = Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    StrokesPanel(view, settings.targets, Modifier.fillMaxWidth().weight(1.1f))
    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ForcePanel(view.forceCurve, view.previousForceCurve, Modifier.weight(1.6f).fillMaxHeight())
        PacePanel(view, settings.targets, Modifier.weight(1f).fillMaxHeight())
    }
    if (!large) return@Column
    Row(Modifier.fillMaxWidth().weight(0.5f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val tile = Modifier.weight(1f).fillMaxHeight()
        StatTile("Strokes", "${view.strokes}", tile)
        StatTile("Average rate", formatDecimal(view.avgSpm), tile, "spm", palette.rate)
        StatTile("Stroke length", "%.2f".format(view.strokeLengthM), tile, "m")
        StatTile("Energy", formatInt(view.kcal), tile, "kcal")
        StatTile("Max power", formatInt(view.maxWatts), tile, "W", palette.power)
    }
    Row(Modifier.fillMaxWidth().weight(1.3f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Panel("Last 5 min", Modifier.weight(2.5f).fillMaxHeight()) {
            Timeline(
                view.recentSamples,
                mapOf(Metric.PACE to view.avgPaceSec, Metric.WATTS to view.avgWatts),
                windowSec = SessionTracker.RECENT_SECONDS,
            )
        }
        Panel("Splits", Modifier.weight(1f).fillMaxHeight()) { CompactSplits(view.splits) }
    }
}

@Composable
private fun StatusLights(
    rowerConnected: Boolean,
    ant: AntStatus,
    recording: Boolean,
    onAllowStick: () -> Unit,
) {
    Light(if (rowerConnected) palette.power else palette.alert, if (rowerConnected) "Rower" else "Pull to reconnect")
    when (ant) {
        AntStatus.ON_AIR -> Light(palette.power, "ANT+")
        AntStatus.READY -> Light(palette.distance, "ANT+")
        AntStatus.ERROR -> Light(palette.alert, "ANT+")
        AntStatus.NO_STICK -> Light(palette.trackMajor, "No ANT+")
        AntStatus.NEEDS_PERMISSION -> Light(palette.distance, "Allow ANT+", Modifier.clickable(onClick = onAllowStick))
    }
    if (recording) Light(palette.alert, "Rec")
}

@Composable
private fun Light(
    color: Color,
    text: String,
    modifier: Modifier = Modifier,
) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(9.dp).background(color, CircleShape))
    Caption(text)
}

private const val HOLD_MS = 1500L

/** Has to be held, so a stray touch can't end the session. */
@Composable
private fun HoldToStop(
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val currentOnStop by rememberUpdatedState(onStop)

    Column(
        modifier
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = "Stop session"
                onClick {
                    currentOnStop()
                    true
                }
            }.pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        val hold =
                            scope.launch {
                                // Not timed by the animation: those can be turned off in the system settings.
                                launch { progress.animateTo(1f, tween(HOLD_MS.toInt(), easing = LinearEasing)) }
                                delay(HOLD_MS)
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                currentOnStop()
                            }
                        tryAwaitRelease()
                        hold.cancel()
                        scope.launch { progress.animateTo(0f, tween(250)) }
                    },
                )
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Canvas(Modifier.size(56.dp).aspectRatio(1f)) {
            val width = 4.dp.toPx()
            val radius = size.minDimension / 2 - width / 2
            drawCircle(palette.panel, radius)
            ring(palette.raised, radius, 0f, 360f, width)
            ring(palette.alert, radius, 0f, 360 * progress.value, width)
            val stop = 16.dp.toPx()
            drawRoundRect(
                palette.alert,
                center - Offset(stop / 2, stop / 2),
                Size(stop, stop),
                CornerRadius(2.5.dp.toPx()),
            )
        }
        Caption("Hold")
    }
}
