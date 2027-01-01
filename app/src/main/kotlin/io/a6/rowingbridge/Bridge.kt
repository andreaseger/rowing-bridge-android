package io.a6.rowingbridge

import io.a6.rowingbridge.ant.AntBroadcaster
import io.a6.rowingbridge.ant.AntLink
import io.a6.rowingbridge.ant.EquipmentData
import io.a6.rowingbridge.ant.EquipmentState
import io.a6.rowingbridge.ant.StickState
import io.a6.rowingbridge.rower.FoundRower
import io.a6.rowingbridge.rower.RowerEvent
import io.a6.rowingbridge.rower.RowerFinder
import io.a6.rowingbridge.rower.RowerLink
import io.a6.rowingbridge.rower.RowerProtocol
import io.a6.rowingbridge.rower.Telemetry
import io.a6.rowingbridge.rower.UnsupportedRowerException
import io.a6.rowingbridge.session.LiveView
import io.a6.rowingbridge.session.Recorder
import io.a6.rowingbridge.session.Recording
import io.a6.rowingbridge.session.SessionResult
import io.a6.rowingbridge.session.SessionTracker
import io.a6.rowingbridge.workout.GuideState
import io.a6.rowingbridge.workout.MaxHeartRate
import io.a6.rowingbridge.workout.Reading
import io.a6.rowingbridge.workout.Workout
import io.a6.rowingbridge.workout.WorkoutEngine
import io.a6.rowingbridge.workout.WorkoutRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

sealed interface Phase {
    data class Setup(
        val error: String? = null,
    ) : Phase

    data class Connecting(
        val rowerName: String,
        val found: Boolean = false,
    ) : Phase

    data object Live : Phase

    class Finished(
        val result: SessionResult,
        val recording: Recording?,
        val workout: WorkoutRecord? = null,
    ) : Phase
}

enum class AntStatus { NO_STICK, NEEDS_PERMISSION, READY, ON_AIR, ERROR }

/**
 * Runs one session at a time: finds the rower, tracks what it sends and passes
 * it on over ANT+. Lost connections on either side are picked up again on their own.
 *
 * Lives as long as the process; [scope] has to be single-threaded.
 */
class Bridge(
    private val scope: CoroutineScope,
    private val settings: StateFlow<Settings>,
    private val rememberRower: (KnownRower) -> Unit,
    private val finder: RowerFinder,
    private val stick: StateFlow<StickState>,
    private val openStick: () -> AntLink,
    /** Keeps the process running while there is a session. */
    private val keepAlive: (Boolean) -> Unit,
    private val saveSession: (SessionResult, WorkoutRecord?) -> Unit,
    private val maxHeartRate: () -> MaxHeartRate? = { null },
    private val background: CoroutineDispatcher = Dispatchers.Default,
) {
    private enum class Broadcast { OFF, ON_AIR, FAILED }

    private val phaseState = MutableStateFlow<Phase>(Phase.Setup())
    val phase = phaseState.asStateFlow()

    private val liveState = MutableStateFlow(LiveView())
    val live = liveState.asStateFlow()

    private val guideState = MutableStateFlow<GuideState?>(null)
    val guide = guideState.asStateFlow()

    private val rowerConnectedState = MutableStateFlow(false)
    val rowerConnected = rowerConnectedState.asStateFlow()

    private val broadcast = MutableStateFlow(Broadcast.OFF)
    val ant: StateFlow<AntStatus> =
        combine(stick, broadcast, ::antStatus)
            .stateIn(scope, SharingStarted.Eagerly, antStatus(stick.value, broadcast.value))

    private val running = Mutex()
    private var job: Job? = null
    private var session: Session? = null

    private class Session(
        val recorder: Recorder?,
        workout: Workout?,
        adjust: Boolean = false,
        maxHeartRate: MaxHeartRate? = null,
    ) {
        val tracker = SessionTracker()
        val engine = workout?.let { WorkoutEngine(it, adjust, maxHeartRate) }
        var guide: GuideState? = engine?.update(Reading(0.0, 0.0, 0, 0.0, 0.0))
        var source = ""

        /** Read by the ANT+ broadcast on another thread. */
        @Volatile
        var equipment = EquipmentData()
    }

    /** Rowers in range, in the order they were found. */
    fun nearbyRowers(): Flow<List<FoundRower>> =
        finder.scan().runningFold(emptyList()) { known, rower ->
            if (known.any { it.address == rower.address }) known else known + rower
        }

    /** Starts with a rower that was just picked, or else searches for the last one. */
    fun start(
        picked: FoundRower? = null,
        workout: Workout? = null,
    ) {
        if (phase.value !is Phase.Setup) return
        if (picked != null) rememberRower(KnownRower(picked.address, picked.name))
        val rower = settings.value.rower ?: return

        val session =
            Session(
                recorder = if (settings.value.record) Recorder() else null,
                workout = workout,
                adjust = settings.value.adjustWhileRowing,
                maxHeartRate = maxHeartRate(),
            )
        this.session = session
        liveState.value = LiveView()
        guideState.value = session.guide
        phaseState.value = Phase.Connecting(rower.name, found = picked != null)
        job =
            scope.launch {
                // The last session may still be saying goodbye to the watch.
                running.withLock {
                    keepAlive(true)
                    try {
                        run(session, rower, picked)
                    } catch (e: IOException) {
                        phaseState.value = Phase.Setup(error = e.message)
                    } finally {
                        keepAlive(false)
                    }
                }
            }
    }

    /** Leaves the rest of a step test for its cooldown. */
    fun skipToCooldown() {
        val session = session ?: return
        val engine = session.engine ?: return
        scope.launch {
            if (this@Bridge.session !== session) return@launch
            val next = engine.skipToCooldown() ?: return@launch
            session.guide = next
            guideState.value = next
        }
    }

    /** Ends the session, or the attempt to start one. */
    fun stop() {
        val session = session ?: return
        this.session = null
        guideState.value = null
        phaseState.value =
            if (phase.value is Phase.Live) {
                val result = session.tracker.finish()
                val workout = if (session.tracker.started) session.engine?.record() else null
                saveSession(result, workout)
                Phase.Finished(result, session.recorder?.finish(session.source), workout)
            } else {
                Phase.Setup()
            }
        job?.cancel()
    }

    fun newSession() {
        if (phase.value is Phase.Finished) phaseState.value = Phase.Setup()
    }

    private suspend fun run(
        session: Session,
        rower: KnownRower,
        picked: FoundRower?,
    ): Nothing =
        coroutineScope {
            val heartRates = Channel<Int>(Channel.CONFLATED)
            launch(background) { broadcast(session, heartRates) }
            launch {
                heartRates.receiveAsFlow().collectLatest { rate ->
                    session.tracker.heartRate = rate
                    delay(HEART_RATE_TIMEOUT_MS)
                    session.tracker.heartRate = null
                }
            }
            launch { publishLive(session) }
            try {
                stream(session, picked ?: find(rower))
            } finally {
                rowerConnectedState.value = false
            }
        }

    private suspend fun publishLive(session: Session) {
        val tracker = session.tracker
        var published = tracker.version
        while (true) {
            if (tracker.version != published) {
                published = tracker.version
                liveState.value = tracker.live()
                guideState.value = session.guide
            }
            delay(LIVE_INTERVAL_MS)
        }
    }

    private suspend fun find(rower: KnownRower): FoundRower {
        val searching = TimeSource.Monotonic.markNow()
        // Some devices change their address, so the name will do unless the exact one shows up quickly.
        return finder.scan().first {
            it.address == rower.address || (it.name == rower.name && searching.elapsedNow() > 3.seconds)
        }
    }

    private suspend fun stream(
        session: Session,
        found: FoundRower,
    ): Nothing {
        var rower = found
        phaseState.value = Phase.Connecting(rower.name, found = true)
        var failures = 0
        var protocol: RowerProtocol? = null
        while (true) {
            try {
                // If it can't be reached at once, it may have to be found again.
                if (protocol != null && failures > 1) {
                    val known = KnownRower(rower.address, rower.name)
                    rower = withTimeoutOrNull(FIND_AGAIN_MS) { find(known) } ?: rower
                }
                val link = rower.connect()
                try {
                    val current = protocol ?: RowerProtocol.of(link).also { protocol = it }
                    session.source = current.source
                    phaseState.value = Phase.Live
                    rowerConnectedState.value = true
                    failures = 0
                    follow(session, current, link)
                } finally {
                    link.close()
                }
            } catch (e: UnsupportedRowerException) {
                throw e
            } catch (e: IOException) {
                rowerConnectedState.value = false
                session.equipment =
                    session.equipment.copy(state = EquipmentState.READY, paceSec = 0.0, strokeRate = 0.0, watts = 0.0)
                if (++failures == MAX_ATTEMPTS && protocol == null) throw e
            }
            delay(RETRY_DELAY_MS)
        }
    }

    private suspend fun follow(
        session: Session,
        protocol: RowerProtocol,
        link: RowerLink,
    ) = try {
        protocol.run(link) { event ->
            when (event) {
                is RowerEvent.Reading -> {
                    session.tracker.add(event.telemetry)
                    session.engine?.let { engine ->
                        val tracker = session.tracker
                        if (tracker.started) {
                            session.guide =
                                engine.update(
                                    Reading(
                                        timeSec = tracker.elapsedSec,
                                        distanceM = tracker.distanceM,
                                        strokes = tracker.strokes,
                                        watts = tracker.watts,
                                        spm = tracker.spm,
                                        heartRate = tracker.heartRate,
                                    ),
                                )
                        }
                    }
                    session.equipment = equipmentData(session.tracker, event.telemetry)
                }

                is RowerEvent.Force -> {
                    session.tracker.add(event.curve)
                }

                is RowerEvent.Raw -> {
                    session.recorder?.add(event.timeMs, event.frame)
                }
            }
        }
    } finally {
        withContext(NonCancellable) { protocol.stop(link) }
    }

    /** Distance, strokes and time come from the tracker, so the watch shows the same as the screen. */
    private fun equipmentData(
        tracker: SessionTracker,
        reading: Telemetry,
    ): EquipmentData {
        val watts = reading.watts ?: 0.0
        val rowing = tracker.started && (reading.strokeRate > 0 || watts > 10)
        return EquipmentData(
            state = if (rowing) EquipmentState.IN_USE else EquipmentState.READY,
            elapsedSec = tracker.elapsedSec,
            distanceM = tracker.distanceM,
            paceSec = reading.paceSec ?: 0.0,
            strokeRate = reading.strokeRate,
            strokes = tracker.strokes,
            watts = watts,
            strokeLengthM = reading.strokeLengthM ?: 0.0,
        )
    }

    /** Broadcasts whenever a stick is plugged in, until cancelled. */
    private suspend fun broadcast(
        session: Session,
        heartRates: Channel<Int>,
    ): Nothing =
        stick.collectLatest { state ->
            broadcast.value = Broadcast.OFF
            while (state == StickState.READY) {
                try {
                    val link = openStick()
                    val broadcaster =
                        AntBroadcaster(link, settings.value.ant, { heartRates.trySend(it) }) { session.equipment }
                    try {
                        broadcaster.run { broadcast.value = Broadcast.ON_AIR }
                    } catch (e: CancellationException) {
                        broadcast.value = Broadcast.OFF
                        broadcaster.finish()
                        throw e
                    } finally {
                        link.close()
                    }
                } catch (_: IOException) {
                    broadcast.value = Broadcast.FAILED
                }
                delay(RETRY_DELAY_MS)
            }
        }

    private companion object {
        const val LIVE_INTERVAL_MS = 250L
        const val RETRY_DELAY_MS = 1000L
        const val MAX_ATTEMPTS = 3
        const val FIND_AGAIN_MS = 15_000L
        const val HEART_RATE_TIMEOUT_MS = 5000L

        fun antStatus(
            stick: StickState,
            broadcast: Broadcast,
        ) = when (stick) {
            StickState.MISSING -> {
                AntStatus.NO_STICK
            }

            StickState.NEEDS_PERMISSION -> {
                AntStatus.NEEDS_PERMISSION
            }

            StickState.READY -> {
                when (broadcast) {
                    Broadcast.OFF -> AntStatus.READY
                    Broadcast.ON_AIR -> AntStatus.ON_AIR
                    Broadcast.FAILED -> AntStatus.ERROR
                }
            }
        }
    }
}
