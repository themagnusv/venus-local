package dev.magnusv.venuslocal.core.device.change

import dev.magnusv.venuslocal.core.device.Capabilities
import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.core.model.WorkMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceChangesTest {
    /** Each select waits until the test releases it, so the queue's state can be observed mid-change. */
    private class GatedModes : WorkModeControl {
        val applied = mutableListOf<WorkMode>()
        val gates = ArrayDeque<CompletableDeferred<Result<Unit>>>()
        override val supported = WorkMode.entries
        override val current: StateFlow<WorkMode?> = MutableStateFlow(null)

        override suspend fun select(mode: WorkMode): Result<Unit> {
            val gate = CompletableDeferred<Result<Unit>>().also { gates.addLast(it) }
            return gate.await().also { if (it.isSuccess) applied += mode }
        }

        fun release(result: Result<Unit> = Result.success(Unit)) = gates.removeFirst().complete(result)
    }

    private fun TestScope.queue(modes: GatedModes): DeviceChanges =
        DeviceChanges(MutableStateFlow(Capabilities(listOf(modes), emptyList())), backgroundScope)

    @Test
    fun `applies changes one at a time, in order`() = runTest(UnconfinedTestDispatcher()) {
        val modes = GatedModes()
        val changes = queue(modes)

        val ups = changes.submit(Change.SelectMode(WorkMode.Ups))
        changes.submit(Change.SetClock(LocalDateTime.MIN)) // no clock capability: fails, queue continues
        val manual = changes.submit(Change.SelectMode(WorkMode.Manual))

        assertEquals(1, modes.gates.size)
        assertEquals(listOf(true, false, false), changes.inFlight.value.map { it.running })
        modes.release()
        advanceUntilIdle()
        assertTrue(ups.await().isSuccess)
        modes.release()
        assertTrue(manual.await().isSuccess)
        assertEquals(listOf(WorkMode.Ups, WorkMode.Manual), modes.applied)
        assertEquals(emptyList<DeviceChanges.InFlight>(), changes.inFlight.value)
    }

    @Test
    fun `a newer change replaces a waiting one for the same subject, not the running one`() = runTest(UnconfinedTestDispatcher()) {
        val modes = GatedModes()
        val changes = queue(modes)

        val running = changes.submit(Change.SelectMode(WorkMode.Ups))
        val replaced = changes.submit(Change.SelectMode(WorkMode.Manual))
        val latest = changes.submit(Change.SelectMode(WorkMode.SelfConsumption))

        assertTrue(replaced.await().exceptionOrNull() is ChangeSupersededException)
        assertEquals(Change.SelectMode(WorkMode.SelfConsumption), changes.inFlight.value.latest(ChangeSubject.Mode))
        modes.release()
        advanceUntilIdle()
        modes.release()
        assertTrue(running.await().isSuccess && latest.await().isSuccess)
        assertEquals(listOf(WorkMode.Ups, WorkMode.SelfConsumption), modes.applied)
    }

    @Test
    fun `a change outlives the screen that started it`() = runTest(UnconfinedTestDispatcher()) {
        val modes = GatedModes()
        val changes = queue(modes)
        val screen = launch { changes.submit(Change.SelectMode(WorkMode.Ups)).await() }

        screen.cancelAndJoin()
        modes.release()
        advanceUntilIdle()

        assertEquals(listOf(WorkMode.Ups), modes.applied)
    }

    @Test
    fun `reports start and finish, including failures`() = runTest(UnconfinedTestDispatcher()) {
        val modes = GatedModes()
        val changes = queue(modes)
        val events = mutableListOf<DeviceChanges.Event>()
        backgroundScope.launch { changes.events.toList(events) }
        val failure = IllegalStateException("no acknowledgement")

        val outcome = changes.submit(Change.SelectMode(WorkMode.Ups))
        assertTrue(changes.inFlight.value.isBusy(ChangeSubject.Mode))
        modes.release(Result.failure(failure))

        assertEquals(failure, outcome.await().exceptionOrNull())
        assertEquals(
            listOf(
                DeviceChanges.Event.Started(Change.SelectMode(WorkMode.Ups)),
                DeviceChanges.Event.Finished(Change.SelectMode(WorkMode.Ups), Result.failure(failure)),
            ),
            events,
        )
    }

    @Test
    fun `closing the device fails what is still waiting`() = runTest(UnconfinedTestDispatcher()) {
        val modes = GatedModes()
        val deviceScope = CoroutineScope(coroutineContext + Job())
        val changes = DeviceChanges(MutableStateFlow(Capabilities(listOf(modes), emptyList())), deviceScope)

        val running = changes.submit(Change.SelectMode(WorkMode.Ups))
        val waiting = changes.submit(Change.SetClock(LocalDateTime.MIN))
        deviceScope.cancel()

        assertTrue(running.await().isFailure && waiting.await().isFailure)
        assertTrue(changes.submit(Change.SelectMode(WorkMode.Manual)).await().isFailure)
        assertEquals(emptyList<DeviceChanges.InFlight>(), changes.inFlight.value)
    }

    @Test
    fun `a forwarder takes the changes it can, the rest run here`() = runTest(UnconfinedTestDispatcher()) {
        val modes = GatedModes()
        val forwarded = mutableListOf<Change>()
        val changes = DeviceChanges(MutableStateFlow(Capabilities(listOf(modes), emptyList())), backgroundScope) { change ->
            if (change is Change.SelectMode && change.mode == WorkMode.Ups) Result.success(Unit).also { forwarded += change } else null
        }
        assertTrue(changes.submit(Change.SelectMode(WorkMode.Ups)).await().isSuccess)
        val manual = changes.submit(Change.SelectMode(WorkMode.Manual))
        modes.release()
        assertTrue(manual.await().isSuccess)
        assertEquals(listOf<Change>(Change.SelectMode(WorkMode.Ups)), forwarded)
        assertEquals(listOf(WorkMode.Manual), modes.applied)
    }
}
