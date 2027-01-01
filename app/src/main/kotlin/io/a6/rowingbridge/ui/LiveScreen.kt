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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.a6.rowingbridge.AntStatus
import io.a6.rowingbridge.Settings
import io.a6.rowingbridge.Targets
import io.a6.rowingbridge.session.LiveView
import io.a6.rowingbridge.session.Metric
import io.a6.rowingbridge.session.SessionTracker
import io.a6.rowingbridge.session.formatDecimal
import io.a6.rowingbridge.session.formatInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Heights the tablet layouts are designed for, scaled to the actual screen. */
private val LANDSCAPE_HEIGHT = 640.dp
private val PORTRAIT_HEIGHT = 1280.dp

internal class ScreenFit(
    val landscape: Boolean,
    val tablet: Boolean,
    val scale: Float,
)

internal fun screenFit(
    maxWidth: Dp,
    maxHeight: Dp,
): ScreenFit {
    val landscape = maxWidth > maxHeight
    val tabletScale = maxHeight / if (landscape) LANDSCAPE_HEIGHT else PORTRAIT_HEIGHT
    val tablet =
        minOf(maxWidth, maxHeight) >= 500.dp && maxWidth / tabletScale >= if (landscape) 832.dp else 700.dp
    return ScreenFit(landscape, tablet, if (tablet) tabletScale else 1f)
}

/** Tablets of the same size report different densities, which must not change what fits. */
@Composable
internal fun ProvideTabletScale(
    fit: ScreenFit,
    content: @Composable () -> Unit,
) {
    val screenDensity = LocalDensity.current
    val density =
        if (fit.tablet) {
            Density(screenDensity.density * fit.scale, screenDensity.fontScale)
        } else {
            screenDensity
        }
    CompositionLocalProvider(LocalDensity provides density, content = content)
}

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
    val fit = screenFit(maxWidth, maxHeight)
    val landscape = fit.landscape
    val tablet = fit.tablet
    // Never more than about half the height, so the panels keep their space.
    val gaugeSize = minOf(maxWidth, maxHeight * if (tablet) 0.45f else 0.52f) / fit.scale

    val lights = @Composable {
        StatusLights(rowerConnected, ant, settings.record, onAllowStick, view.heartRate, view.heartRateSeen && !tablet)
    }
    val gauge = @Composable { modifier: Modifier ->
        LiveGauge(view, settings.targets, settings.lapMeters, modifier.padding(4.dp))
    }
    ProvideTabletScale(fit) {
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        gauge(Modifier.fillMaxSize())
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { lights() }
                        HoldToStop(onStop, Modifier.align(Alignment.BottomStart).padding(10.dp))
                    }
                    if (tablet) StatTiles(view, Modifier.height(100.dp).padding(8.dp))
                }
                val panels = Modifier.weight(1f).padding(top = 8.dp, bottom = 8.dp, end = 8.dp)
                if (tablet) TabletPanels(view, settings.targets, panels) else Panels(view, settings.targets, panels)
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                gauge(Modifier.align(Alignment.CenterHorizontally).size(gaugeSize))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    lights()
                    Box(Modifier.weight(1f))
                    HoldToStop(onStop)
                }
                val panels = Modifier.weight(1f).padding(8.dp)
                if (tablet) {
                    StatTiles(view, Modifier.height(76.dp).padding(start = 8.dp, top = 8.dp, end = 8.dp))
                    TabletPanels(view, settings.targets, panels)
                } else {
                    Panels(view, settings.targets, panels)
                }
            }
        }
    }
}

@Composable
private fun Panels(
    view: LiveView,
    targets: Targets,
    modifier: Modifier,
) = Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    StrokesPanel(view, targets, Modifier.fillMaxWidth().weight(1.1f))
    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ForcePanel(view.forceCurve, view.previousForceCurve, Modifier.weight(1.6f).fillMaxHeight())
        PacePanel(view, targets, Modifier.weight(1f).fillMaxHeight())
    }
}

@Composable
private fun TabletPanels(
    view: LiveView,
    targets: Targets,
    modifier: Modifier,
) = Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    StrokesPanel(view, targets, Modifier.fillMaxWidth().weight(1f))
    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ForcePanel(view.forceCurve, view.previousForceCurve, Modifier.weight(1.6f).fillMaxHeight())
        CurrentSplitPanel(view, targets, Modifier.weight(1f).fillMaxHeight())
    }
    Row(Modifier.fillMaxWidth().weight(1.3f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Panel("Last 5 min", Modifier.weight(1.6f).fillMaxHeight()) {
            Timeline(
                view.recentSamples,
                mapOf(Metric.PACE to view.avgPaceSec, secondCurve(view)),
                windowSec = SessionTracker.RECENT_SECONDS,
            )
        }
        Panel("Splits", Modifier.weight(1f).fillMaxHeight()) { CompactSplits(view.splits) }
    }
}

/** Heart rate says more than the stroke rate, which mostly follows the pace and is on the gauge. */
internal fun secondCurve(view: LiveView): Pair<Metric, Double> =
    view.avgHeartRate
        ?.takeIf { view.recentSamples.any { it.heartRate != null } }
        ?.let { Metric.HEART_RATE to it }
        ?: (Metric.SPM to view.avgSpm)

@Composable
private fun StatTiles(
    view: LiveView,
    modifier: Modifier,
) = Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    val tile = Modifier.weight(1f).fillMaxHeight()
    if (view.heartRateSeen) StatTile("Heart", view.heartRate?.toString() ?: "–", tile, "bpm", palette.alert)
    StatTile("Strokes", "${view.strokes}", tile)
    StatTile("Avg SPM", formatDecimal(view.avgSpm), tile, color = palette.rate)
    StatTile("Length", formatDecimal(view.strokeLengthM, digits = 2), tile, "m")
    // A sixth tile would cut off the titles.
    if (!view.heartRateSeen) StatTile("Energy", formatInt(view.kcal), tile, "kcal")
    StatTile("Peak", formatInt(view.maxWatts), tile, "W", palette.power)
}

@Composable
internal fun StatusLights(
    rowerConnected: Boolean,
    ant: AntStatus,
    recording: Boolean,
    onAllowStick: () -> Unit,
    heartRate: Int? = null,
    heartRateSeen: Boolean = false,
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
    if (heartRateSeen) {
        Text(
            "♥\uFE0E ${heartRate ?: "–"}", // FE0E: not as an emoji
            color = palette.alert,
            style = NumberStyle.copy(fontSize = 20.sp),
            maxLines = 1,
        )
    }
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
internal fun HoldToStop(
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
