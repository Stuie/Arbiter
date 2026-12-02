package ie.stu.arbiter.watch

import ie.stu.arbiter.ingest.WatchTarget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Deterministic watcher tests: snapshots run on the test dispatcher, so polling and debouncing happen on virtual
 * time. Real files in a temporary directory, no sleeping, no flakiness.
 */
@OptIn(ExperimentalCoroutinesApi::class) // runCurrent, advanceTimeBy
class PollingFileWatcherTest {

    @TempDir
    lateinit var tmp: Path

    private lateinit var root: Path
    private val files = FileWriter()

    @BeforeTest
    fun setUp() {
        root = tmp.resolve("book").norm()
        Files.createDirectories(root)
    }

    private val interval = 100.milliseconds
    private val debounce = 500.milliseconds

    /** Starts collecting [targets]; returns the list batches are appended to. */
    private fun TestScope.watch(
        vararg targets: WatchTarget,
        initialRescan: Boolean = false,
        maxWait: Duration = Duration.INFINITE,
    ): Pair<MutableList<FileChanges>, Job> {
        val io = StandardTestDispatcher(testScheduler)
        val watcher = PollingFileWatcher(targets.toList(), debounce, interval, maxWait, io)
        val batches = mutableListOf<FileChanges>()
        val job = backgroundScope.launch { watcher.changes(initialRescan).toList(batches) }
        runCurrent() // baseline snapshot taken
        return batches to job
    }

    private fun TestScope.advance(duration: Duration) {
        advanceTimeBy(duration)
        runCurrent()
    }

    @Test
    fun `nothing is emitted for files that already exist or when nothing changes`() = runTest {
        files.write(root.resolve("a.md"))
        val (batches, _) = watch(WatchTarget(root, recursive = true))
        advance(10.seconds)
        assertEquals(emptyList(), batches)
    }

    @Test
    fun `the initial rescan comes first when asked for`() = runTest {
        val target = WatchTarget(root, recursive = true)
        val (batches, _) = watch(target, initialRescan = true)
        assertEquals(listOf(FileChanges.rescanOf(listOf(target))), batches)
    }

    @Test
    fun `a watcher with no targets emits nothing, not even an initial batch`() = runTest {
        val (batches, _) = watch(initialRescan = true)
        advance(10.seconds)
        assertEquals(emptyList(), batches)
    }

    @Test
    fun `create, modify and delete are reported after the quiet period`() = runTest {
        val existing = files.write(root.resolve("a.md"))
        val gone = files.write(root.resolve("b.md"))
        val (batches, _) = watch(WatchTarget(root, recursive = true))

        val created = files.write(root.resolve("c.md"))
        files.write(existing, "edited")
        Files.delete(gone)
        advance(interval) // seen by the next snapshot
        assertEquals(emptyList(), batches, "still debouncing")
        advance(debounce)

        assertEquals(listOf(FileChanges(setOf(created, existing, gone))), batches)
    }

    @Test
    fun `a burst spread over several snapshots is one batch`() = runTest {
        val (batches, _) = watch(WatchTarget(root, recursive = true))
        val one = files.write(root.resolve("one.md"))
        advance(interval * 2)
        val two = files.write(root.resolve("two.md"))
        advance(interval * 3)
        files.write(one, "again")
        advance(interval + debounce)

        assertEquals(listOf(FileChanges(setOf(one, two))), batches)
    }

    @Test
    fun `separate bursts are separate batches`() = runTest {
        val (batches, _) = watch(WatchTarget(root, recursive = true))
        val one = files.write(root.resolve("one.md"))
        advance(interval + debounce + 1.seconds)
        val two = files.write(root.resolve("two.md"))
        advance(interval + debounce + 1.seconds)

        assertEquals(listOf(FileChanges(setOf(one)), FileChanges(setOf(two))), batches)
    }

    @Test
    fun `an atomic save through a temporary file reports only the real file`() = runTest {
        val draft = files.write(root.resolve("draft.md"))
        val (batches, _) = watch(WatchTarget(root, recursive = true))

        // The temporary file lives across one snapshot, then replaces the draft.
        val temp = files.write(root.resolve("draft.md.tmp-123"), "new text, longer than before")
        advance(interval)
        Files.move(temp, draft, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        advance(interval + debounce)

        assertEquals(listOf(FileChanges(setOf(draft))), batches)
    }

    @Test
    fun `excluded files, such as Neo backups and snapshots, are never reported and do not delay a batch`() = runTest {
        val target = WatchTarget(root, recursive = true, exclude = listOf("*.bak", "**/*.bak", "snapshots/**"))
        val (batches, _) = watch(target)

        val chapter = files.write(root.resolve("chapters/ch-1.html"))
        files.write(root.resolve("book.json.bak"))
        advance(interval + debounce)
        // Backups and snapshots keep being written; they must not hold the next batch back or appear in it.
        repeat(20) {
            files.write(root.resolve("chapters/ch-1.html.bak"), "backup $it")
            files.write(root.resolve("snapshots/s$it/chapters/ch-1.html"))
            advance(interval)
        }
        assertEquals(listOf(FileChanges(setOf(chapter))), batches)
    }

    @Test
    fun `include globs select files and non-recursive targets ignore subdirectories`() = runTest {
        val flat = WatchTarget(root, recursive = false, include = listOf("*.json"))
        val (batches, _) = watch(flat)

        val book = files.write(root.resolve("book.json"))
        files.write(root.resolve("notes.html"))
        files.write(root.resolve("sub/other.json"))
        advance(interval + debounce)

        assertEquals(listOf(FileChanges(setOf(book))), batches)
    }

    @Test
    fun `files in new subdirectories are reported, and so are files in a deleted directory`() = runTest {
        val (batches, _) = watch(WatchTarget(root, recursive = true))

        val deep = files.write(root.resolve("part-2/chapters/03/draft.md"))
        advance(interval + debounce)
        root.resolve("part-2").toFile().deleteRecursively()
        advance(interval + debounce)

        assertEquals(listOf(FileChanges(setOf(deep)), FileChanges(setOf(deep))), batches)
    }

    @Test
    fun `a target directory that appears later reports its files as created`() = runTest {
        val contracts = tmp.resolve("contracts").norm()
        val (batches, _) = watch(WatchTarget(contracts, recursive = true))
        advance(1.seconds)

        val file = files.write(contracts.resolve("ch-1.yaml"))
        advance(interval + debounce)

        assertEquals(listOf(FileChanges(setOf(file))), batches)
    }

    @Test
    fun `files matched by two targets are reported once`() = runTest {
        val (batches, _) = watch(
            WatchTarget(root, recursive = true),
            WatchTarget(root.resolve("chapters"), recursive = false),
        )
        val chapter = files.write(root.resolve("chapters/ch-1.html"))
        advance(interval + debounce)

        assertEquals(listOf(FileChanges(setOf(chapter))), batches)
    }

    @Test
    fun `maxWait emits during a long burst`() = runTest {
        val (batches, _) = watch(WatchTarget(root, recursive = true), maxWait = 1.seconds)
        repeat(30) {
            files.write(root.resolve("draft.md"), "autosave $it")
            advance(interval)
        }
        assertTrue(batches.size >= 2, "a continuous burst of 3s with maxWait 1s gives several batches: $batches")
        assertTrue(batches.all { it == FileChanges(setOf(root.resolve("draft.md"))) })
    }

    @Test
    fun `cancelling the collector stops polling`() = runTest {
        val (batches, job) = watch(WatchTarget(root, recursive = true))
        job.cancel()
        runCurrent()
        files.write(root.resolve("late.md"))
        advance(10.seconds)
        assertTrue(job.isCancelled)
        assertEquals(emptyList(), batches)
    }
}
