package io.a6.rowingbridge

import android.app.Application
import android.util.Log
import io.a6.rowingbridge.ant.AntUsb
import io.a6.rowingbridge.rower.BluetoothFinder
import io.a6.rowingbridge.rower.withSimulation
import io.a6.rowingbridge.session.SavedSession
import io.a6.rowingbridge.session.SessionResult
import io.a6.rowingbridge.session.SessionStore
import io.a6.rowingbridge.workout.Benchmarks
import io.a6.rowingbridge.workout.Coach
import io.a6.rowingbridge.workout.WorkoutRecord
import io.a6.rowingbridge.workout.attemptOf
import io.a6.rowingbridge.workout.learnBenchmarks
import io.a6.rowingbridge.workout.learnCoach
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import io.a6.rowingbridge.workout.maxHeartRate as knownMaxHeartRate

class App : Application() {
    val settings by lazy { SettingsStore(getSharedPreferences("settings", MODE_PRIVATE)) }
    val usb by lazy { AntUsb(this) }
    val bluetooth by lazy { BluetoothFinder(this) }
    private val store by lazy { SessionStore(File(filesDir, "sessions")) }
    private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val coachState = MutableStateFlow(Coach())
    val coach: StateFlow<Coach> = coachState.asStateFlow()
    private val benchmarksState = MutableStateFlow(Benchmarks())
    val benchmarks: StateFlow<Benchmarks> = benchmarksState.asStateFlow()

    val bridge by lazy {
        Bridge(
            scope = MainScope(),
            settings = settings.settings,
            rememberRower = { rower -> settings.update { it.copy(rower = rower) } },
            finder = bluetooth.withSimulation(this),
            stick = usb.stick,
            openStick = usb::open,
            keepAlive = { BridgeService.setRunning(this, it) },
            saveSession = ::saveSession,
            maxHeartRate = { knownMaxHeartRate(coach.value, benchmarks.value) },
        )
    }

    override fun onCreate() {
        super.onCreate()
        storeScope.launch {
            updateCoach()
            updateBenchmarks()
        }
    }

    fun setEffort(
        startedAtMs: Long,
        effort: Int?,
    ) {
        storeScope.launch {
            try {
                store.setEffort(startedAtMs, effort)
                updateCoach()
            } catch (e: IOException) {
                Log.w(TAG, "Could not save effort", e)
            }
        }
    }

    private fun saveSession(
        result: SessionResult,
        workout: WorkoutRecord?,
    ) {
        storeScope.launch {
            try {
                val saved = SavedSession(result, workout = workout)
                val benchmark = attemptOf(saved) != null
                store.save(saved)
                withContext(Dispatchers.Main) {
                    settings.update { it.copy(planning = it.planning.afterWorkoutSaved(workout, result.timeSec)) }
                }
                updateCoach()
                if (benchmark) updateBenchmarks()
            } catch (e: IOException) {
                Log.w(TAG, "Could not save session", e)
            }
        }
    }

    private fun updateCoach() {
        coachState.value = store.read(::learnCoach)
    }

    private fun updateBenchmarks() {
        benchmarksState.value = store.readPermanent(::learnBenchmarks)
    }

    private companion object {
        const val TAG = "RowingBridge"
    }
}
