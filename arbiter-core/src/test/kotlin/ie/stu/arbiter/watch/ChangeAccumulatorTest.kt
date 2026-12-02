package ie.stu.arbiter.watch

import ie.stu.arbiter.ingest.WatchTarget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class) // runCurrent, advanceTimeBy
class ChangeAccumulatorTest {

    private val a = Path.of("/book/a.md").norm()
    private val b = Path.of("/book/b.md").norm()
    private val tmp = Path.of("/book/a.md.tmp").norm()
    private val target = WatchTarget(Path.of("/book"), recursive = true)

    private fun ChangeAccumulator.record(vararg changes: Pair<Path, ChangeKind>, rescan: Set<WatchTarget> = emptySet()) =
        record(RawChanges(changes.map { RawChange(it.first, it.second) }, rescan))

    @Test
    fun `each path is reported once however many events it had`() {
        val acc = ChangeAccumulator()
        acc.record(a to ChangeKind.MODIFIED, b to ChangeKind.CREATED, a to ChangeKind.MODIFIED)
        acc.record(b to ChangeKind.MODIFIED)
        assertEquals(FileChanges(setOf(a, b)), acc.drain())
    }

    @Test
    fun `a file created and deleted within the batch is dropped`() {
        val acc = ChangeAccumulator()
        acc.record(tmp to ChangeKind.CREATED, tmp to ChangeKind.MODIFIED, a to ChangeKind.DELETED)
        acc.record(tmp to ChangeKind.DELETED, a to ChangeKind.CREATED)
        assertEquals(FileChanges(setOf(a)), acc.drain())
    }

    @Test
    fun `deleted then re-created, and created then modified, are both kept`() {
        val acc = ChangeAccumulator()
        acc.record(a to ChangeKind.DELETED, a to ChangeKind.CREATED, b to ChangeKind.CREATED, b to ChangeKind.MODIFIED)
        assertEquals(FileChanges(setOf(a, b)), acc.drain())
    }

    @Test
    fun `an existing file modified then deleted is reported`() {
        val acc = ChangeAccumulator()
        acc.record(a to ChangeKind.MODIFIED, a to ChangeKind.DELETED)
        assertEquals(FileChanges(setOf(a)), acc.drain())
    }

    @Test
    fun `rescan targets are merged and draining clears everything`() {
        val acc = ChangeAccumulator()
        acc.record(a to ChangeKind.MODIFIED, rescan = setOf(target))
        acc.record(rescan = setOf(target))
        assertEquals(FileChanges(setOf(a), setOf(target)), acc.drain())
        assertEquals(FileChanges.NONE, acc.drain())
    }

    @Test
    fun `recording nothing reports false`() {
        val acc = ChangeAccumulator()
        assertFalse(acc.record(RawChanges.NONE))
        assertTrue(acc.record(a to ChangeKind.CREATED))
        // Only transient changes: something was recorded, but the batch is empty.
        acc.drain()
        acc.record(tmp to ChangeKind.CREATED, tmp to ChangeKind.DELETED)
        assertTrue(acc.drain().isEmpty())
    }

    // --- debounceLoop, on virtual time ---

    private class Harness(val debounce: Duration, val maxWait: Duration = Duration.INFINITE) {
        val accumulator = ChangeAccumulator()
        val activity = Channel<Unit>(Channel.CONFLATED)
        val emitted = mutableListOf<Pair<Long, FileChanges>>()

        fun change(path: Path) {
            accumulator.record(RawChanges(listOf(RawChange(path, ChangeKind.MODIFIED))))
            activity.trySend(Unit)
        }
    }

    @Test
    fun `a burst is emitted once, after the quiet period`() = runTest {
        val h = Harness(debounce = 500.milliseconds)
        backgroundScope.launch {
            debounceLoop(h.accumulator, h.activity, h.debounce, h.maxWait) { h.emitted += testScheduler.currentTime to it }
        }
        runCurrent()
        h.change(a)
        advanceTimeBy(300)
        h.change(b)
        advanceTimeBy(300)
        h.change(a)
        advanceTimeBy(499)
        runCurrent()
        assertTrue(h.emitted.isEmpty(), "still within the quiet period")
        advanceTimeBy(2)
        assertEquals(listOf(1100L to FileChanges(setOf(a, b))), h.emitted)
    }

    @Test
    fun `changes separated by more than the quiet period are emitted separately`() = runTest {
        val h = Harness(debounce = 200.milliseconds)
        backgroundScope.launch {
            debounceLoop(h.accumulator, h.activity, h.debounce, h.maxWait) { h.emitted += testScheduler.currentTime to it }
        }
        runCurrent()
        h.change(a)
        advanceTimeBy(1000)
        h.change(b)
        advanceTimeBy(1000)
        assertEquals(listOf(200L to FileChanges(setOf(a)), 1200L to FileChanges(setOf(b))), h.emitted)
    }

    @Test
    fun `maxWait bounds how long continuous changes are held back`() = runTest {
        val h = Harness(debounce = 500.milliseconds, maxWait = 2.seconds)
        backgroundScope.launch {
            debounceLoop(h.accumulator, h.activity, h.debounce, h.maxWait) { h.emitted += testScheduler.currentTime to it }
        }
        runCurrent()
        repeat(30) {
            h.change(if (it % 2 == 0) a else b)
            advanceTimeBy(100)
        }
        runCurrent()
        assertEquals(2000L, h.emitted.first().first)
        assertEquals(FileChanges(setOf(a, b)), h.emitted.first().second)
    }

    @Test
    fun `changes made while the collector is busy arrive merged in the next batch`() = runTest {
        val h = Harness(debounce = 100.milliseconds)
        val out = Channel<FileChanges>(Channel.RENDEZVOUS)
        backgroundScope.launch { debounceLoop(h.accumulator, h.activity, h.debounce, h.maxWait) { out.send(it) } }
        runCurrent()
        h.change(a)
        advanceTimeBy(1000) // the first batch is ready, but nobody is receiving yet
        h.change(b)
        advanceTimeBy(1000)
        h.change(tmp)
        advanceTimeBy(1000)
        assertEquals(FileChanges(setOf(a)), out.receive())
        advanceTimeBy(1000)
        assertEquals(FileChanges(setOf(b, tmp)), out.receive())
        assertTrue(out.tryReceive().isFailure)
    }
}
