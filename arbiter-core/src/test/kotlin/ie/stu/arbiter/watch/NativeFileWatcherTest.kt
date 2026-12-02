package ie.stu.arbiter.watch

import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.WatchTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * End-to-end tests of [NativeFileWatcher]. These run on real time (the event loop blocks a real thread), so they
 * wait for conditions with generous timeouts instead of sleeping for fixed periods, and assert only what cannot
 * race: the timing-sensitive coalescing rules are covered deterministically elsewhere.
 */
class NativeFileWatcherTest {

    @TempDir
    lateinit var tmp: Path

    private lateinit var root: Path
    private val files = FileWriter()

    @BeforeTest
    fun setUp() {
        root = tmp.resolve("book").norm()
        Files.createDirectories(root)
    }

    /** A collector running in the background, with its batches in a channel. */
    private class Collector(val batches: Channel<FileChanges>, val job: Job) {
        val seen = mutableSetOf<Path>()

        /** Receives batches until [predicate] holds for the union of all paths seen so far. */
        suspend fun awaitPaths(predicate: (Set<Path>) -> Boolean): Set<Path> {
            while (!predicate(seen)) seen.addAll(batches.receive().paths)
            return seen
        }

        suspend fun awaitPath(path: Path): Set<Path> = awaitPaths { path in it }
    }

    private fun CoroutineScope.collect(watcher: FileWatcher, initialRescan: Boolean = true): Collector {
        val batches = Channel<FileChanges>(Channel.UNLIMITED)
        val job = launch(Dispatchers.Default) { watcher.changes(initialRescan).collect { batches.send(it) } }
        return Collector(batches, job)
    }

    private fun realTime(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(TIMEOUT) { block() } }

    // --- with the real WatchService ---

    @Test
    fun `reports created and modified files once watching has started`() = realTime {
        val existing = files.write(root.resolve("a.md"))
        val target = WatchTarget(root, recursive = true)
        val c = collect(NativeFileWatcher(listOf(target), debounce = DEBOUNCE))
        assertEquals(FileChanges.rescanOf(listOf(target)), c.batches.receive(), "the initial batch marks the start")

        val created = files.write(root.resolve("b.md"))
        c.awaitPath(created)
        files.write(existing, "edited")
        c.awaitPath(existing)
        c.job.cancelAndJoin()
    }

    @Test
    fun `watches directories created after it started`() = realTime {
        val c = collect(NativeFileWatcher(listOf(WatchTarget(root, recursive = true)), debounce = DEBOUNCE))
        c.batches.receive()

        val deep = files.write(root.resolve("part-2/chapters/ch-1.html"))
        c.awaitPath(deep)
        // A file written into the new directory later must be seen too (it is registered or tree-covered).
        val later = files.write(root.resolve("part-2/chapters/ch-2.html"))
        c.awaitPath(later)
        c.job.cancelAndJoin()
    }

    @Test
    fun `excluded files are never reported`() = realTime {
        val target = WatchTarget(root, recursive = true, exclude = listOf("*.bak", "**/*.bak", "snapshots/**"))
        val c = collect(NativeFileWatcher(listOf(target), debounce = DEBOUNCE))
        c.batches.receive()

        files.write(root.resolve("book.json.bak"))
        files.write(root.resolve("snapshots/s1/chapters/ch-1.html"))
        val chapter = files.write(root.resolve("chapters/ch-1.html"))
        val seen = c.awaitPath(chapter)

        assertEquals(setOf(chapter), seen)
        c.job.cancelAndJoin()
    }

    @Test
    fun `an atomic save reports the real file and not the temporary one`() = realTime {
        val draft = files.write(root.resolve("draft.md"))
        val c = collect(NativeFileWatcher(listOf(WatchTarget(root, recursive = true)), debounce = 1.seconds))
        c.batches.receive()

        val temp = files.write(root.resolve("draft.md.tmp"), "new text")
        Files.move(temp, draft, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        val seen = c.awaitPath(draft)

        assertEquals(setOf(draft), seen)
        c.job.cancelAndJoin()
    }

    @Test
    fun `deleting a directory reports the files that were in it`() = realTime {
        val one = files.write(root.resolve("chapters/03/draft.md"))
        val two = files.write(root.resolve("chapters/03/contracts.yaml"))
        val c = collect(NativeFileWatcher(listOf(WatchTarget(root, recursive = true)), debounce = DEBOUNCE))
        c.batches.receive()

        root.resolve("chapters/03").toFile().deleteRecursively()
        c.awaitPaths { it.containsAll(listOf(one, two)) }
        c.job.cancelAndJoin()
    }

    /** The real WatchService with one registration per directory: the mode used where FILE_TREE is unavailable. */
    private fun perDirectory(vararg targets: WatchTarget) = NativeFileWatcher(
        targets.toList(), DEBOUNCE, Duration.INFINITE, Dispatchers.IO, NativeFileWatcher.DEFAULT_RETRY_INTERVAL,
    ) { NioWatchBackend(allowTree = false) }

    @Test
    fun `per-directory mode watches new directories, nested ones included`() = realTime {
        val c = collect(perDirectory(WatchTarget(root, recursive = true)))
        c.batches.receive()

        val deep = files.write(root.resolve("part-2/chapters/ch-1.html"))
        c.awaitPath(deep)
        val later = files.write(root.resolve("part-2/chapters/ch-2.html"))
        c.awaitPath(later)
        c.job.cancelAndJoin()
    }

    @Test
    fun `per-directory mode reports the files of a deleted directory`() = realTime {
        val one = files.write(root.resolve("chapters/03/draft.md"))
        val two = files.write(root.resolve("chapters/03/contracts.yaml"))
        val c = collect(perDirectory(WatchTarget(root, recursive = true)))
        c.batches.receive()

        root.resolve("chapters/03").toFile().deleteRecursively()
        c.awaitPaths { it.containsAll(listOf(one, two)) }
        c.job.cancelAndJoin()
    }

    @Test
    fun `cancellation closes the WatchService`() = realTime {
        val backends = mutableListOf<NioWatchBackend>()
        val watcher = NativeFileWatcher(
            listOf(WatchTarget(root, recursive = true)), DEBOUNCE, Duration.INFINITE, Dispatchers.IO,
            NativeFileWatcher.DEFAULT_RETRY_INTERVAL,
        ) { NioWatchBackend().also { backends.add(it) } }

        watcher.changes(initialRescan = true).first() // collects, then cancels the flow

        assertFailsWith<ClosedWatchServiceException> { backends.single().poll(1.milliseconds) }
    }

    // --- with scripted events ---

    private fun scripted(
        backend: FakeWatchBackend,
        vararg targets: WatchTarget,
        retryInterval: Duration = 1.seconds,
    ) = NativeFileWatcher(targets.toList(), DEBOUNCE, Duration.INFINITE, Dispatchers.IO, retryInterval) { backend }

    @Test
    fun `an overflow is reported as a rescan of the target`() = realTime {
        val backend = FakeWatchBackend()
        val target = WatchTarget(root, recursive = true)
        val c = collect(scripted(backend, target))
        c.batches.receive()

        backend.overflow(root)
        assertEquals(FileChanges(emptySet(), setOf(target)), c.batches.receive())
        c.job.cancelAndJoin()
        assertTrue(backend.closed)
    }

    @Test
    fun `events are coalesced into one batch`() = realTime {
        val backend = FakeWatchBackend()
        val c = collect(scripted(backend, WatchTarget(root, recursive = true)))
        c.batches.receive()

        val a = files.write(root.resolve("a.md"))
        val b = files.write(root.resolve("b.md"))
        backend.signal(root, CREATE on "a.md", CREATE on "b.md", MODIFY on "a.md", CREATE on "gone.tmp")
        assertEquals(FileChanges(setOf(a, b)), c.batches.receive())
        c.job.cancelAndJoin()
    }

    @Test
    fun `cancellation closes the backend even while it waits for events`() = realTime {
        val backend = FakeWatchBackend()
        val c = collect(scripted(backend, WatchTarget(root, recursive = true)), initialRescan = false)
        // Wait until the watcher is running (it registered the root), then cancel.
        while (!backend.isRegistered(root)) delay(10)
        c.job.cancelAndJoin()
        assertTrue(backend.closed)
    }

    @Test
    fun `a missing target directory is picked up when it appears`() = realTime {
        val backend = FakeWatchBackend()
        val contracts = tmp.resolve("contracts").norm()
        val c = collect(scripted(backend, WatchTarget(contracts, recursive = true), retryInterval = 50.milliseconds))
        c.batches.receive()

        val file = files.write(contracts.resolve("ch-1.yaml"))
        c.awaitPath(file)
        assertTrue(backend.isRegistered(contracts))
        c.job.cancelAndJoin()
    }

    @Test
    fun `a directory that cannot be watched fails the flow with a SourceException and closes the backend`() = realTime {
        val backend = FakeWatchBackend().apply { failRegistration(root, IOException("access is denied")) }
        assertFailsWith<SourceException> { scripted(backend, WatchTarget(root, recursive = true)).changes().first() }
        assertTrue(backend.closed)
    }

    @Test
    fun `invalid settings are rejected`() {
        assertFailsWith<IllegalArgumentException> { NativeFileWatcher(emptyList(), debounce = (-1).milliseconds) }
        assertFailsWith<IllegalArgumentException> { NativeFileWatcher(emptyList(), maxWait = Duration.ZERO) }
        assertFailsWith<IllegalArgumentException> { PollingFileWatcher(emptyList(), interval = Duration.ZERO) }
        assertTrue(FileWatcher(emptyList()) is NativeFileWatcher, "the default watcher is the native one")
    }

    private companion object {
        val DEBOUNCE = 200.milliseconds

        /** Generous: native notification on a loaded Windows machine can take seconds. */
        val TIMEOUT = 30.seconds
    }
}
