package io.a6.rowingbridge

import io.a6.rowingbridge.ant.AntLink
import io.a6.rowingbridge.ant.AntMessage
import io.a6.rowingbridge.ant.Pages
import io.a6.rowingbridge.ant.StickState
import io.a6.rowingbridge.rower.FoundRower
import io.a6.rowingbridge.rower.RowerLink
import io.a6.rowingbridge.rower.SmartRow
import io.a6.rowingbridge.session.SessionResult
import io.a6.rowingbridge.workout.Abilities
import io.a6.rowingbridge.workout.Goal
import io.a6.rowingbridge.workout.Step
import io.a6.rowingbridge.workout.StepEnd
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.Target
import io.a6.rowingbridge.workout.Workout
import io.a6.rowingbridge.workout.WorkoutRecord
import io.a6.rowingbridge.workout.WorkoutType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.UUID

/** Whole sessions against a pretend rower and stick, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class BridgeTest {
    private class FakeRower : RowerLink {
        private val incoming = Channel<RowerLink.Packet>(Channel.UNLIMITED)
        val written = mutableListOf<Byte>()
        var closed = false

        override val packets = incoming.receiveAsFlow()

        override fun has(characteristic: UUID) = characteristic == SmartRow.DATA

        override suspend fun subscribe(characteristic: UUID) = Unit

        override suspend fun write(
            characteristic: UUID,
            bytes: ByteArray,
        ) {
            written += bytes.toList()
        }

        override fun close() {
            closed = true
        }

        fun send(
            timeMs: Long,
            vararg frames: String,
        ) = frames.forEach { incoming.trySend(RowerLink.Packet(SmartRow.DATA, it.toByteArray(), timeMs)) }

        fun loseConnection() = incoming.close(IOException("lost"))
    }

    private class FakeStick : AntLink {
        val pages = mutableListOf<List<Int>>()
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        var closed = false
        var failing = false

        override suspend fun send(frame: ByteArray) {
            if (failing) throw IOException("hiccup")
            AntMessage.Decoder().feed(frame) { id, payload ->
                if (id == AntMessage.BROADCAST_DATA) pages += payload.drop(1)
            }
        }

        val finished get() = pages.any { it[0] == Pages.GENERAL && it[7] shr 4 == 4 }

        override suspend fun receive(): ByteArray = incoming.receive()

        fun heartRate(bpm: Int) =
            incoming.trySend(AntMessage.encode(AntMessage.BROADCAST_DATA, 1, 0, 0, 0, 0, 0, 0, 0, bpm))

        override fun close() {
            closed = true
        }
    }

    private val rowers = mutableListOf<FakeRower>()
    private val sticks = mutableListOf<FakeStick>()
    private val saved = mutableListOf<Pair<SessionResult, WorkoutRecord?>>()
    private val stickState = MutableStateFlow(StickState.READY)
    private val settings = MutableStateFlow(Settings(rower = KnownRower("address", "SmartRow 1")))
    private var connectError: IOException? = null
    private var keptAlive = false

    private fun TestScope.bridge() =
        Bridge(
            scope = backgroundScope,
            settings = settings,
            rememberRower = { rower -> settings.value = settings.value.copy(rower = rower) },
            finder = {
                flow {
                    delay(1000)
                    emit(rower("other", "SmartRow 2"))
                    emit(rower("address", "SmartRow 1"))
                    awaitCancellation()
                }
            },
            stick = stickState,
            openStick = { FakeStick().also(sticks::add) },
            keepAlive = { keptAlive = it },
            saveSession = { result, workout -> saved += result to workout },
            background = StandardTestDispatcher(testScheduler),
        )

    private fun rower(
        address: String,
        name: String,
    ) = FoundRower(address, name, "SmartRow") {
        connectError?.let { throw it }
        FakeRower().also(rowers::add)
    }

    private fun FakeRower.rowTo(
        meters: Int,
        strokes: Int,
    ) = send(meters * 250L, "f000000 392", "d%05d22 %04d".format(meters, strokes))

    private fun testWorkout() =
        Workout(
            WorkoutType.REPEATS_500,
            Goal.Distance(300),
            listOf(
                Step(StepKind.WARM_UP, StepEnd.Distance(50.0), Target(100.0, 20)),
                Step(StepKind.WORK, StepEnd.Distance(100.0), Target(150.0, 24)),
                Step(StepKind.COOLDOWN, StepEnd.Distance(150.0), Target(80.0, 18)),
            ),
            Abilities(150.0, 220.0),
        )

    @Test
    fun `finds the known rower, survives a lost connection and finishes`() =
        runTest {
            val bridge = bridge()
            bridge.start()
            runCurrent()
            assertEquals(Phase.Connecting("SmartRow 1"), bridge.phase.value)
            assertTrue(keptAlive)

            advanceTimeBy(1001)
            assertEquals(Phase.Live, bridge.phase.value)
            assertEquals(AntStatus.ON_AIR, bridge.ant.value)
            rowers.single().rowTo(0, 0)
            rowers.single().rowTo(4, 1)
            rowers.single().rowTo(100, 10)
            advanceTimeBy(5000)
            assertTrue("resets the rower at the start", rowers.single().written.containsAll(listOf<Byte>(86, 64)))
            assertEquals(100.0, bridge.live.value.distanceM, 0.0)

            rowers.single().loseConnection()
            advanceTimeBy(100)
            assertFalse(bridge.rowerConnected.value)
            assertTrue(rowers.single().closed)
            advanceTimeBy(6000)
            assertTrue(bridge.rowerConnected.value)
            rowers.last().rowTo(104, 11)
            advanceTimeBy(2500)
            assertEquals(104.0, bridge.live.value.distanceM, 0.0)
            assertFalse("must not reset the rower mid-session", rowers.last().written.contains(86))
            val watchDistance = sticks.single().pages.last { it[0] == Pages.GENERAL }[3]
            assertEquals(104, watchDistance)

            bridge.stop()
            assertEquals(104.0, (bridge.phase.value as Phase.Finished).result.distanceM, 0.0)
            advanceTimeBy(1500)
            assertTrue(sticks.single().closed)
            assertFalse(keptAlive)
            assertEquals(
                4,
                sticks
                    .single()
                    .pages
                    .last()
                    .last() shr 4,
            )
        }

    @Test
    fun `shows heart rate and clears it after five seconds of silence`() =
        runTest {
            val bridge = bridge()
            bridge.start()
            advanceTimeBy(1001)
            assertEquals(Phase.Live, bridge.phase.value)

            sticks.single().heartRate(142)
            advanceTimeBy(500)
            assertEquals(142, bridge.live.value.heartRate)
            assertTrue(bridge.live.value.heartRateSeen)
            advanceTimeBy(4000)
            assertEquals(142, bridge.live.value.heartRate)
            advanceTimeBy(1000)
            assertNull(bridge.live.value.heartRate)
            assertTrue(bridge.live.value.heartRateSeen)

            stickState.value = StickState.MISSING
            advanceTimeBy(3000)
            stickState.value = StickState.READY
            advanceTimeBy(3000)
            assertEquals(2, sticks.size)
            sticks.last().heartRate(155)
            advanceTimeBy(500)
            assertEquals(155, bridge.live.value.heartRate)
        }

    @Test
    fun `hands a finished session over for saving`() =
        runTest {
            val bridge = bridge()
            bridge.start()
            advanceTimeBy(1001)
            rowers.single().rowTo(0, 0)
            rowers.single().rowTo(4, 1)
            rowers.single().rowTo(100, 10)
            advanceTimeBy(1000)

            bridge.stop()

            val finished = bridge.phase.value as Phase.Finished
            assertEquals(listOf(finished.result), saved.map { it.first })
            assertEquals(100.0, saved.single().first.distanceM, 0.0)
            assertNull(saved.single().second)
            assertNull(finished.workout)
        }

    @Test
    fun `hands a guided workout record to the finish screen and the store`() =
        runTest {
            val bridge = bridge()
            val workout = testWorkout()
            bridge.start(workout = workout)
            advanceTimeBy(1001)
            rowers.single().rowTo(0, 0)
            rowers.single().rowTo(4, 1)
            rowers.single().rowTo(60, 7)
            advanceTimeBy(250)

            bridge.stop()

            val finished = bridge.phase.value as Phase.Finished
            val record = finished.workout
            assertNotNull(record)
            assertEquals(workout.type, record!!.type)
            assertEquals(workout.goal, record.goal)
            assertEquals(workout.abilities, record.abilities)
            assertEquals(1, record.plannedWorkSteps)
            assertTrue(record.steps.isNotEmpty())
            assertFalse(record.steps.all { it.complete })
            assertEquals(finished.result, saved.single().first)
            assertEquals(record, saved.single().second)
        }

    @Test
    fun `a guided workout with nothing rowed has no record`() =
        runTest {
            val bridge = bridge()
            bridge.start(workout = testWorkout())
            advanceTimeBy(1001)
            assertEquals(Phase.Live, bridge.phase.value)

            bridge.stop()

            val finished = bridge.phase.value as Phase.Finished
            assertNull(finished.workout)
            assertNull(saved.single().second)
        }

    @Test
    fun `does not save a session stopped while connecting`() =
        runTest {
            val bridge = bridge()
            bridge.start()
            advanceTimeBy(500)
            assertEquals(Phase.Connecting("SmartRow 1"), bridge.phase.value)

            bridge.stop()
            advanceTimeBy(1000)

            assertEquals(Phase.Setup(), bridge.phase.value)
            assertTrue(saved.isEmpty())
        }

    @Test
    fun `goes back on air when the stick is plugged in again`() =
        runTest {
            stickState.value = StickState.MISSING
            val bridge = bridge()
            bridge.start()
            advanceTimeBy(3000)
            assertEquals(Phase.Live, bridge.phase.value)
            assertEquals(AntStatus.NO_STICK, bridge.ant.value)
            for (round in 1..2) {
                stickState.value = StickState.READY
                advanceTimeBy(3000)
                assertEquals(AntStatus.ON_AIR, bridge.ant.value)
                assertEquals(round, sticks.size)
                stickState.value = StickState.MISSING
                advanceTimeBy(3000)
                assertEquals(AntStatus.NO_STICK, bridge.ant.value)
                assertTrue(sticks.last().closed)
            }
        }

    @Test
    fun `does not end the workout on the watch when the stick has a hiccup`() =
        runTest {
            val bridge = bridge()
            bridge.start()
            advanceTimeBy(3000)
            sticks.single().failing = true
            advanceTimeBy(500)
            sticks.single().failing = false
            advanceTimeBy(5000)
            assertEquals(2, sticks.size)
            assertEquals(AntStatus.ON_AIR, bridge.ant.value)
            assertFalse(sticks.any { it.finished })
            bridge.stop()
            advanceTimeBy(2000)
            assertTrue(sticks.last().finished)
        }

    @Test
    fun `keeps trying to reconnect and looks for the rower again`() =
        runTest {
            val bridge = bridge()
            bridge.start()
            advanceTimeBy(3000)
            connectError = IOException("Bluetooth is off")
            rowers.single().loseConnection()
            advanceTimeBy(120_000)
            assertEquals(Phase.Live, bridge.phase.value)
            assertFalse(bridge.rowerConnected.value)
            connectError = null
            advanceTimeBy(5000)
            assertTrue(bridge.rowerConnected.value)
        }

    @Test
    fun `starting again quickly keeps the new session alive`() =
        runTest {
            val bridge = bridge()
            bridge.start()
            advanceTimeBy(5000)
            bridge.stop()
            bridge.newSession()
            bridge.start()
            advanceTimeBy(100)
            bridge.stop()
            bridge.start()
            advanceTimeBy(10_000)
            assertEquals(Phase.Live, bridge.phase.value)
            assertTrue(keptAlive)
            assertEquals(1, sticks.count { !it.closed })
        }

    @Test
    fun `reports a rower that can't be connected`() =
        runTest {
            connectError = IOException("no answer")
            val bridge = bridge()
            bridge.start()
            advanceTimeBy(10_000)
            assertEquals(Phase.Setup(error = "no answer"), bridge.phase.value)
            assertFalse(keptAlive)

            connectError = null
            bridge.start()
            advanceTimeBy(3000)
            assertEquals(Phase.Live, bridge.phase.value)
        }

    @Test
    fun `can be cancelled while searching`() =
        runTest {
            val bridge = bridge()
            bridge.start()
            advanceTimeBy(500)
            bridge.stop()
            advanceTimeBy(5000)
            assertEquals(Phase.Setup(), bridge.phase.value)
            assertTrue(rowers.isEmpty())
            assertFalse(keptAlive)
        }

    @Test
    fun `remembers the rower that was picked`() =
        runTest {
            val bridge = bridge()
            bridge.start(rower("new", "FTMS"))
            advanceTimeBy(100)
            assertEquals(KnownRower("new", "FTMS"), settings.value.rower)
            assertEquals(Phase.Live, bridge.phase.value)
        }

    @Test
    fun `a workout publishes guide states that advance and does not end at the goal`() =
        runTest {
            val bridge = bridge()
            bridge.start(workout = testWorkout())
            advanceTimeBy(1001)
            assertEquals(Phase.Live, bridge.phase.value)
            val initial = bridge.guide.value
            assertNotNull(initial)
            assertEquals(0, initial!!.stepIndex)
            assertEquals(0.0, initial.timeSec, 0.0)

            rowers.single().rowTo(0, 0)
            rowers.single().rowTo(4, 1)
            rowers.single().rowTo(60, 7)
            advanceTimeBy(250)
            val first = bridge.guide.value!!
            assertTrue(first.timeSec > 0.0)
            assertEquals(1, first.stepIndex)

            rowers.single().rowTo(160, 20)
            advanceTimeBy(250)
            val second = bridge.guide.value!!
            assertTrue(second.timeSec > first.timeSec)
            assertTrue(second.stepIndex >= 2)

            rowers.single().rowTo(500, 60)
            advanceTimeBy(250)
            val finished = bridge.guide.value!!
            assertTrue(finished.finished)
            assertEquals(Phase.Live, bridge.phase.value)
            assertEquals(AntStatus.ON_AIR, bridge.ant.value)
            assertFalse("the stick must stay on air", sticks.single().finished)
            assertFalse(sticks.single().closed)
            assertEquals(500.0, bridge.live.value.distanceM, 0.0)
            advanceTimeBy(2000)
            assertEquals(Phase.Live, bridge.phase.value)
            assertEquals(AntStatus.ON_AIR, bridge.ant.value)
            assertFalse(sticks.single().finished)
            assertTrue(bridge.guide.value!!.finished)

            bridge.stop()
            advanceTimeBy(1500)
            assertTrue(sticks.single().finished)
        }

    @Test
    fun `losing the connection keeps the same workout engine`() =
        runTest {
            val bridge = bridge()
            bridge.start(workout = testWorkout())
            advanceTimeBy(1001)
            rowers.single().rowTo(0, 0)
            rowers.single().rowTo(4, 1)
            rowers.single().rowTo(60, 7)
            advanceTimeBy(250)
            val before = bridge.guide.value!!
            rowers.single().loseConnection()
            advanceTimeBy(6500)
            assertTrue(bridge.rowerConnected.value)
            rowers.last().rowTo(160, 20)
            advanceTimeBy(250)
            val after = bridge.guide.value!!
            assertTrue(after.timeSec > before.timeSec)
            assertTrue(after.stepIndex >= before.stepIndex)
        }

    @Test
    fun `a session without a workout has no guide`() =
        runTest {
            val bridge = bridge()
            bridge.start()
            advanceTimeBy(1001)
            assertNull(bridge.guide.value)
            rowers.single().rowTo(0, 0)
            rowers.single().rowTo(4, 1)
            rowers.single().rowTo(100, 10)
            advanceTimeBy(500)
            assertEquals(Phase.Live, bridge.phase.value)
            assertNull(bridge.guide.value)
        }
}
