package io.a6.rowingbridge.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.a6.rowingbridge.AntStatus
import io.a6.rowingbridge.BuildConfig
import io.a6.rowingbridge.KnownRower
import io.a6.rowingbridge.Phase
import io.a6.rowingbridge.R
import io.a6.rowingbridge.Settings
import io.a6.rowingbridge.Targets
import io.a6.rowingbridge.ThemeMode
import io.a6.rowingbridge.rower.BluetoothFinder
import io.a6.rowingbridge.rower.FoundRower
import io.a6.rowingbridge.session.formatPaceShort
import io.a6.rowingbridge.workout.Workout
import kotlinx.coroutines.flow.Flow
import kotlin.math.roundToInt

@Composable
fun SetupScreen(
    phase: Phase,
    settings: Settings,
    ant: AntStatus,
    bluetooth: BluetoothFinder,
    nearbyRowers: () -> Flow<List<FoundRower>>,
    onSettings: ((Settings) -> Settings) -> Unit,
    onAllowStick: () -> Unit,
    onStart: (FoundRower?, Workout?) -> Unit,
    onCancel: () -> Unit,
    onPlan: () -> Unit,
) {
    var editingAnt by rememberSaveable { mutableStateOf(false) }
    val starter = rememberStartAction(bluetooth, settings.rower, nearbyRowers, onStart = onStart)
    val connecting = phase as? Phase.Connecting

    val connect = @Composable { modifier: Modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                Text("Version ${BuildConfig.VERSION_NAME}", color = palette.muted)
            }
            RowerCard(settings, enabled = connecting == null, onChoose = starter.choose)
            AntCard(ant, settings.ant.hasNetworkKey, onAllowStick, onSettings = { editingAnt = true })
            if (connecting != null) {
                ConnectingCard(connecting, onCancel)
            } else {
                val error = (phase as? Phase.Setup)?.error
                if (error != null) Text(error, color = palette.alert)
                Button(
                    onClick = starter.start,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
                    shape = MaterialTheme.shapes.large,
                ) { Text("Start rowing", style = MaterialTheme.typography.titleLarge) }
                OutlinedButton(
                    onClick = onPlan,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
                    shape = MaterialTheme.shapes.large,
                ) { Text("Guided workout", style = MaterialTheme.typography.titleLarge) }
            }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
            if (maxWidth >= 600.dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    val scrolling = Modifier.weight(1f).fillMaxHeight()
                    connect(scrolling.verticalScroll(rememberScrollState()).padding(vertical = 16.dp))
                    SessionSettings(
                        settings,
                        onSettings,
                        scrolling.verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                    )
                }
            } else {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    connect(Modifier)
                    SessionSettings(settings, onSettings)
                }
            }
        }
    }

    BackHandler(enabled = connecting != null, onBack = onCancel)
    if (editingAnt) {
        AntSettings(
            settings.ant,
            onSave = { ant -> onSettings { it.copy(ant = ant) } },
            onDismiss = { editingAnt = false },
        )
    }
}

@Composable
private fun DeviceCard(
    icon: Int,
    tint: Color,
    title: String,
    text: String,
    action: @Composable () -> Unit,
) = Card(colors = CardDefaults.cardColors(containerColor = palette.panel)) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(text) },
        leadingContent = { Icon(painterResource(icon), null, tint = tint) },
        trailingContent = action,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun RowerCard(
    settings: Settings,
    enabled: Boolean,
    onChoose: () -> Unit,
) {
    val rower = settings.rower
    DeviceCard(
        icon = R.drawable.ic_bluetooth,
        tint = if (rower != null) palette.rate else palette.muted,
        title = rower?.name ?: "Rower",
        text = if (rower != null) "Connects when you start" else "Choose it once, then it connects by itself",
    ) {
        TextButton(onChoose, enabled = enabled) { Text(if (rower != null) "Change" else "Choose") }
    }
}

@Composable
private fun AntCard(
    status: AntStatus,
    hasNetworkKey: Boolean,
    onAllow: () -> Unit,
    onSettings: () -> Unit,
) {
    val needsKey = !hasNetworkKey && status != AntStatus.NO_STICK && status != AntStatus.NEEDS_PERMISSION
    val (title, text) =
        when {
            status == AntStatus.NO_STICK -> "ANT+ for your watch" to "Plug in the USB stick. Optional."
            status == AntStatus.NEEDS_PERMISSION -> "ANT+ stick found" to "Tick \"Always open\" to allow it for good"
            needsKey -> "Network key missing" to "Your watch can't find the rower without it"
            status == AntStatus.ERROR -> "ANT+ stick has a problem" to "Unplug it and plug it back in"
            status == AntStatus.ON_AIR -> "ANT+ on air" to "Add an indoor rower on your watch"
            else -> "ANT+ ready" to "Your watch finds the rower once you start"
        }
    val tint =
        when {
            status == AntStatus.ERROR -> palette.alert
            needsKey || status == AntStatus.NEEDS_PERMISSION -> palette.distance
            status == AntStatus.NO_STICK -> palette.muted
            else -> palette.power
        }
    DeviceCard(R.drawable.ic_usb, tint, title, text) {
        when {
            status == AntStatus.NEEDS_PERMISSION -> {
                Button(onAllow) { Text("Allow") }
            }

            needsKey -> {
                Button(onSettings) { Text("Get key") }
            }

            else -> {
                IconButton(onSettings) { Icon(painterResource(R.drawable.ic_settings), "ANT+ settings") }
            }
        }
    }
}

internal class StartAction(
    val start: () -> Unit,
    val choose: () -> Unit,
)

@Composable
internal fun rememberStartAction(
    bluetooth: BluetoothFinder,
    rower: KnownRower?,
    nearbyRowers: () -> Flow<List<FoundRower>>,
    workout: Workout? = null,
    onStart: (FoundRower?, Workout?) -> Unit,
): StartAction {
    var picking by rememberSaveable { mutableStateOf(false) }
    val withBluetooth = rememberBluetoothAccess(bluetooth)
    if (picking) {
        RowerPicker(
            nearbyRowers,
            onPick = {
                picking = false
                onStart(it, workout)
            },
            onDismiss = { picking = false },
        )
    }
    return StartAction(
        start = { withBluetooth { if (rower == null) picking = true else onStart(null, workout) } },
        choose = { withBluetooth { picking = true } },
    )
}

@Composable
internal fun ConnectingCard(
    connecting: Phase.Connecting,
    onCancel: () -> Unit,
) = Card(colors = CardDefaults.cardColors(containerColor = palette.panel)) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            if (connecting.found) "Connecting to ${connecting.rowerName}" else "Looking for ${connecting.rowerName}",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            if (connecting.found) "Almost there" else "Pull the handle once to wake it up",
            color = palette.muted,
        )
        LinearProgressIndicator(Modifier.fillMaxWidth())
        OutlinedButton(onCancel, Modifier.align(Alignment.End)) { Text("Cancel") }
    }
}

@Composable
private fun SessionSettings(
    settings: Settings,
    onChange: ((Settings) -> Settings) -> Unit,
    modifier: Modifier = Modifier,
) = Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
    val targets = settings.targets

    fun changeTargets(change: (Targets) -> Targets) = onChange { it.copy(targets = change(it.targets)) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SwitchRow(
            "Target stroke rate",
            if (targets.spmEnabled) "${targets.spmMin}–${targets.spmMax} strokes per minute" else "Off",
            targets.spmEnabled,
        ) { on -> changeTargets { it.copy(spmEnabled = on) } }
        if (targets.spmEnabled) SpmSlider(targets) { min, max -> changeTargets { it.copy(spmMin = min, spmMax = max) } }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SwitchRow(
            "Target pace",
            if (targets.paceEnabled) "${formatPaceShort(targets.paceSec.toDouble())} per 500 m" else "Off",
            targets.paceEnabled,
        ) { on -> changeTargets { it.copy(paceEnabled = on) } }
        if (targets.paceEnabled) {
            Slider(
                value = targets.paceSec.toFloat(),
                onValueChange = { value -> changeTargets { it.copy(paceSec = value.roundToInt()) } },
                valueRange = Targets.PACE_RANGE.run { first.toFloat()..last.toFloat() },
            )
        }
    }
    SwitchRow("Record raw data", "To save as a file after the session", settings.record) { on ->
        onChange { it.copy(record = on) }
    }
    Choice(
        "Lap ring",
        Settings.LAP_CHOICES,
        settings.lapMeters,
        { if (it >= 1000) "${it / 1000}k" else "$it" },
    ) { lap -> onChange { it.copy(lapMeters = lap) } }
    Choice(
        "Appearance",
        ThemeMode.entries,
        settings.theme,
        { it.name.lowercase().replaceFirstChar(Char::uppercase) },
    ) { theme -> onChange { it.copy(theme = theme) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpmSlider(
    targets: Targets,
    onChange: (min: Int, max: Int) -> Unit,
) = RangeSlider(
    value = targets.spmMin.toFloat()..targets.spmMax.toFloat(),
    onValueChange = { onChange(it.start.roundToInt(), it.endInclusive.roundToInt()) },
    valueRange = Targets.SPM_RANGE.run { first.toFloat()..last.toFloat() },
)

@Composable
internal fun SwitchRow(
    title: String,
    text: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
    }
    Switch(checked, onCheckedChange = null)
}

@Composable
private fun <T> Choice(
    title: String,
    options: List<T>,
    selected: T,
    name: (T) -> String,
    onSelect: (T) -> Unit,
) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(title, style = MaterialTheme.typography.bodyLarge)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                icon = {},
            ) { Text(name(option), maxLines = 1) }
        }
    }
}
