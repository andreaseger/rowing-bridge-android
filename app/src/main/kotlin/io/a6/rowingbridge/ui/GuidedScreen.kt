package io.a6.rowingbridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.a6.rowingbridge.AntStatus
import io.a6.rowingbridge.GuideBy
import io.a6.rowingbridge.GuideView
import io.a6.rowingbridge.Settings
import io.a6.rowingbridge.session.LiveView
import io.a6.rowingbridge.workout.GuideState

/** The live screen of a guided workout: what to do, how it is going and what is left. */
@Composable
fun GuidedScreen(
    state: GuideState,
    view: LiveView,
    settings: Settings,
    rowerConnected: Boolean,
    ant: AntStatus,
    onAllowStick: () -> Unit,
    onStop: () -> Unit,
    onSkip: () -> Unit,
) = BoxWithConstraints(
    Modifier
        .fillMaxSize()
        .background(palette.background)
        .windowInsetsPadding(WindowInsets.displayCutout),
) {
    val fit = screenFit(maxWidth, maxHeight)
    val guideBy = settings.guideBy
    val guideView = settings.guideView
    GuidedBeeps(state, settings.beeps)
    val gaugeSize = minOf(maxWidth, maxHeight * if (fit.tablet) 0.45f else 0.40f) / fit.scale
    val lights = @Composable {
        StatusLights(
            rowerConnected,
            ant,
            settings.record,
            onAllowStick,
            view.heartRate,
            view.heartRateSeen && !fit.tablet,
        )
    }
    val gauge = @Composable { modifier: Modifier ->
        GuidedGauge(state, view, guideBy, modifier.padding(4.dp))
    }
    val panel = @Composable { modifier: Modifier ->
        when (guideView) {
            GuideView.TRACK -> GuidedTrack(state, guideBy, onSkip, modifier)
            GuideView.BOAT -> GuidedBoats(state, onSkip, modifier)
        }
    }
    ProvideTabletScale(fit) {
        when {
            fit.landscape && fit.tablet -> {
                TabletLandscape(state, view, guideBy, lights, gauge, panel, onStop, onSkip)
            }

            fit.landscape -> {
                PhoneLandscape(state, view, guideBy, lights, gauge, panel, onStop, onSkip)
            }

            fit.tablet -> {
                TabletPortrait(state, view, guideBy, gaugeSize, lights, gauge, panel, onStop, onSkip)
            }

            else -> {
                PhonePortrait(state, view, guideBy, gaugeSize, lights, gauge, panel, onStop, onSkip)
            }
        }
    }
}

@Composable
private fun TabletLandscape(
    state: GuideState,
    view: LiveView,
    guideBy: GuideBy,
    lights: @Composable () -> Unit,
    gauge: @Composable (Modifier) -> Unit,
    panel: @Composable (Modifier) -> Unit,
    onStop: () -> Unit,
    onSkip: () -> Unit,
) = Row(Modifier.fillMaxSize()) {
    Column(Modifier.weight(1f).fillMaxHeight()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            gauge(Modifier.fillMaxSize())
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { lights() }
            HoldToStop(onStop, Modifier.align(Alignment.BottomStart).padding(10.dp))
        }
        GuidedStatTiles(view, Modifier.fillMaxWidth().height(80.dp).padding(start = 6.dp, end = 6.dp, bottom = 6.dp))
    }
    Column(
        Modifier.weight(1f).fillMaxHeight().padding(top = 6.dp, end = 6.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GuidedHead(state, guideBy, compact = false, Modifier.fillMaxWidth().height(93.dp))
        panel(Modifier.fillMaxWidth().weight(1f))
        GuidedStrip(state, Modifier.fillMaxWidth().height(120.dp))
    }
}

@Composable
private fun PhoneLandscape(
    state: GuideState,
    view: LiveView,
    guideBy: GuideBy,
    lights: @Composable () -> Unit,
    gauge: @Composable (Modifier) -> Unit,
    panel: @Composable (Modifier) -> Unit,
    onStop: () -> Unit,
    onSkip: () -> Unit,
) = Row(Modifier.fillMaxSize()) {
    Box(Modifier.weight(1f).fillMaxHeight()) {
        gauge(Modifier.fillMaxSize())
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { lights() }
        HoldToStop(onStop, Modifier.align(Alignment.BottomStart).padding(10.dp))
    }
    Column(
        Modifier.weight(1f).fillMaxHeight().padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GuidedHead(state, guideBy, compact = true, Modifier.fillMaxWidth().height(60.dp))
        panel(Modifier.fillMaxWidth().weight(1f))
    }
}

@Composable
private fun TabletPortrait(
    state: GuideState,
    view: LiveView,
    guideBy: GuideBy,
    gaugeSize: Dp,
    lights: @Composable () -> Unit,
    gauge: @Composable (Modifier) -> Unit,
    panel: @Composable (Modifier) -> Unit,
    onStop: () -> Unit,
    onSkip: () -> Unit,
) = Column(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxWidth().height(gaugeSize)) {
        gauge(Modifier.size(gaugeSize).align(Alignment.Center))
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { lights() }
        HoldToStop(onStop, Modifier.align(Alignment.BottomStart).padding(10.dp))
    }
    GuidedStatTiles(view, Modifier.fillMaxWidth().height(80.dp).padding(start = 6.dp, end = 6.dp, bottom = 6.dp))
    Column(
        Modifier.fillMaxWidth().weight(1f).padding(start = 6.dp, end = 6.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GuidedHead(state, guideBy, compact = false, Modifier.fillMaxWidth().height(93.dp))
        panel(Modifier.fillMaxWidth().weight(1f))
        GuidedStrip(state, Modifier.fillMaxWidth().height(120.dp))
    }
}

@Composable
private fun PhonePortrait(
    state: GuideState,
    view: LiveView,
    guideBy: GuideBy,
    gaugeSize: Dp,
    lights: @Composable () -> Unit,
    gauge: @Composable (Modifier) -> Unit,
    panel: @Composable (Modifier) -> Unit,
    onStop: () -> Unit,
    onSkip: () -> Unit,
) = Column(Modifier.fillMaxSize()) {
    GuidedHead(
        state,
        guideBy,
        compact = true,
        Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 6.dp).height(70.dp),
    )
    Box(Modifier.fillMaxWidth().height(gaugeSize)) { gauge(Modifier.fillMaxSize()) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        lights()
        Box(Modifier.weight(1f))
        HoldToStop(onStop)
    }
    panel(Modifier.fillMaxWidth().weight(1f).padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 6.dp))
}
