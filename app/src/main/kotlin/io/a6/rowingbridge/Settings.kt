package io.a6.rowingbridge

import android.content.SharedPreferences
import androidx.core.content.edit
import io.a6.rowingbridge.ant.AntConfig
import io.a6.rowingbridge.session.SessionStore
import io.a6.rowingbridge.workout.WorkoutRecord
import io.a6.rowingbridge.workout.WorkoutType
import io.a6.rowingbridge.workout.benchmark
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class GoalKind { DISTANCE, TIME }

enum class GuideBy { PACE, POWER }

enum class GuideView { TRACK, BOAT }

data class Planning(
    val goalKind: GoalKind = GoalKind.DISTANCE,
    val distanceM: Int = DEFAULT_DISTANCE_M,
    val timeMin: Int = DEFAULT_TIME_MIN,
    val type: WorkoutType = WorkoutType.STEADY,
    val adjustments: Map<WorkoutType, Int> = emptyMap(),
) {
    fun adjustment(type: WorkoutType): Int = (adjustments[type] ?: 0).coerceIn(MIN_ADJUST, MAX_ADJUST)

    companion object {
        const val DEFAULT_DISTANCE_M = 5_000
        const val DEFAULT_TIME_MIN = 20
        const val DISTANCE_STEP_M = 500
        const val TIME_STEP_MIN = 5
        const val MIN_ADJUST = -30
        const val MAX_ADJUST = 30
        const val ADJUST_STEP = 3
    }
}

/** The next targets start from the ones that were rowed, which already include the adjustment. */
fun Planning.afterWorkoutSaved(
    record: WorkoutRecord?,
    timeSec: Double,
): Planning =
    if (record != null && timeSec >= SessionStore.MIN_SESSION_SEC) {
        copy(adjustments = adjustments - record.type)
    } else {
        this
    }

/** The rower that is connected to without asking. */
data class KnownRower(
    val address: String,
    val name: String,
)

data class Targets(
    val spmEnabled: Boolean = true,
    val spmMin: Int = 20,
    val spmMax: Int = 24,
    val paceEnabled: Boolean = true,
    val paceSec: Int = 135,
) {
    fun zone(spm: Double): Zone =
        when {
            !spmEnabled || spm <= 0 -> Zone.NONE
            spm < spmMin -> Zone.LOW
            spm > spmMax -> Zone.HIGH
            else -> Zone.IN
        }

    companion object {
        val SPM_RANGE = 10..50
        val PACE_RANGE = 60..300
    }
}

enum class Zone { NONE, LOW, IN, HIGH }

data class Settings(
    val rower: KnownRower? = null,
    val lapMeters: Int = 500,
    val record: Boolean = false,
    val targets: Targets = Targets(),
    val ant: AntConfig = AntConfig(),
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val planning: Planning = Planning(),
    val guideBy: GuideBy = GuideBy.PACE,
    val guideView: GuideView = GuideView.TRACK,
    val beeps: Boolean = true,
    val adjustWhileRowing: Boolean = false,
) {
    companion object {
        val LAP_CHOICES = listOf(250, 500, 1000, 2000, 5000)
    }
}

class SettingsStore(
    private val preferences: SharedPreferences,
) {
    private val state = MutableStateFlow(load())
    val settings: StateFlow<Settings> = state.asStateFlow()

    init {
        // Keeps the device number drawn on the first start.
        if (!preferences.contains("ant.device")) save(state.value)
    }

    fun update(change: (Settings) -> Settings) {
        val new = change(state.value)
        state.value = new
        save(new)
    }

    private fun load(): Settings =
        with(preferences) {
            val default = Settings()
            Settings(
                rower = getString("rower.address", null)?.let { KnownRower(it, getString("rower.name", "")!!) },
                lapMeters = getInt("lap", default.lapMeters),
                record = getBoolean("record", default.record),
                targets =
                    Targets(
                        spmEnabled = getBoolean("spm.enabled", default.targets.spmEnabled),
                        spmMin = getInt("spm.min", default.targets.spmMin),
                        spmMax = getInt("spm.max", default.targets.spmMax),
                        paceEnabled = getBoolean("pace.enabled", default.targets.paceEnabled),
                        paceSec = getInt("pace.seconds", default.targets.paceSec),
                    ),
                ant =
                    AntConfig(
                        deviceNumber = getInt("ant.device", AntConfig.randomDeviceNumber()),
                        manufacturerId = getInt("ant.manufacturerId", oldManufacturerId(default.ant.manufacturerId)),
                        productId = getInt("ant.product", default.ant.productId),
                        hwRevision = getInt("ant.hw", default.ant.hwRevision),
                        swMain = getInt("ant.sw", default.ant.swMain),
                        swSupplemental = getInt("ant.swSupplemental", default.ant.swSupplemental),
                        networkKey = getString("ant.key", null) ?: default.ant.networkKey,
                    ),
                theme = getString("theme", null)?.let(ThemeMode::valueOf) ?: default.theme,
                planning =
                    Planning(
                        goalKind =
                            getString("planning.goal", null)?.let(GoalKind::valueOf)
                                ?: default.planning.goalKind,
                        distanceM = getInt("planning.distance", default.planning.distanceM),
                        timeMin = getInt("planning.time", default.planning.timeMin),
                        type =
                            getString("planning.type", null)
                                ?.let(WorkoutType::valueOf)
                                ?.takeUnless { it.benchmark }
                                ?: default.planning.type,
                        adjustments =
                            WorkoutType.entries
                                .associateWith { type ->
                                    getInt("planning.adjust.${type.name}", 0)
                                        .coerceIn(Planning.MIN_ADJUST, Planning.MAX_ADJUST)
                                }.filterValues { it != 0 },
                    ),
                guideBy = getString("guideBy", null)?.let(GuideBy::valueOf) ?: default.guideBy,
                guideView = getString("guideView", null)?.let(GuideView::valueOf) ?: default.guideView,
                beeps = getBoolean("beeps", default.beeps),
                adjustWhileRowing = getBoolean("adjustWhileRowing", default.adjustWhileRowing),
            )
        }

    /** Until 2027.01.1 the default was 1, which is Garmin, and got saved along with any other setting. */
    private fun oldManufacturerId(default: Int): Int =
        preferences.getInt("ant.manufacturer", 1).takeIf { it != 1 } ?: default

    private fun save(settings: Settings) =
        preferences.edit {
            putString("rower.address", settings.rower?.address)
            putString("rower.name", settings.rower?.name)
            putInt("lap", settings.lapMeters)
            putBoolean("record", settings.record)
            putBoolean("spm.enabled", settings.targets.spmEnabled)
            putInt("spm.min", settings.targets.spmMin)
            putInt("spm.max", settings.targets.spmMax)
            putBoolean("pace.enabled", settings.targets.paceEnabled)
            putInt("pace.seconds", settings.targets.paceSec)
            putInt("ant.device", settings.ant.deviceNumber)
            putInt("ant.manufacturerId", settings.ant.manufacturerId)
            putInt("ant.product", settings.ant.productId)
            putInt("ant.hw", settings.ant.hwRevision)
            putInt("ant.sw", settings.ant.swMain)
            putInt("ant.swSupplemental", settings.ant.swSupplemental)
            putString("ant.key", settings.ant.networkKey.takeIf { it != AntConfig.PUBLIC_KEY })
            putString("theme", settings.theme.name)
            putString("planning.goal", settings.planning.goalKind.name)
            putInt("planning.distance", settings.planning.distanceM)
            putInt("planning.time", settings.planning.timeMin)
            putString("planning.type", settings.planning.type.name)
            WorkoutType.entries.forEach { type ->
                putInt("planning.adjust.${type.name}", settings.planning.adjustment(type))
            }
            putString("guideBy", settings.guideBy.name)
            putString("guideView", settings.guideView.name)
            putBoolean("beeps", settings.beeps)
            putBoolean("adjustWhileRowing", settings.adjustWhileRowing)
        }
}
