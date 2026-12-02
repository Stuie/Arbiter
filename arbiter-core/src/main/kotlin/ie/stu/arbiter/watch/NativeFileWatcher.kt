package ie.stu.arbiter.watch

import ie.stu.arbiter.ingest.WatchTarget
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.nio.file.ClosedWatchServiceException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * A [FileWatcher] on `java.nio.file.WatchService` (plan F29).
 *
 * - **Recursive targets** are watched at every depth, including directories created (or moved in) later. On
 *   Windows one `FILE_TREE` registration covers the whole tree; elsewhere every directory is registered, and a
 *   new directory is registered and scanned when it appears. Subtrees that an exclude glob ending in a slash
 *   and a double star rules out entirely are not walked or registered.
 * - **Filtering:** only files matched by a target ([WatchTarget.matches]) are reported; directories never are.
 *   A directory that is deleted or moved away is reported as the matched files that were inside it, and one that
 *   is moved in as the matched files it contains.
 * - **Debouncing:** a burst is reported as one [FileChanges] once no relevant event has arrived for [debounce]
 *   (or after [maxWait]). Irrelevant events (unmatched or excluded files, such as Neo's `.bak` copies when the
 *   source excludes them) do not delay a batch. A file created and deleted within the burst (an atomic save's
 *   temporary file) is dropped.
 * - **Overflow:** when the OS event queue overflows, the affected targets are reported in [FileChanges.rescan]
 *   and their registrations and file index are rebuilt.
 * - **Missing directories:** a target directory that does not exist yet is retried every [retryInterval]; when
 *   it appears, its files are reported as created. One that becomes invalid while watched is reported as a
 *   rescan and retried the same way.
 * - **Cancellation** closes the `WatchService` (and with it every directory handle) before the flow completes.
 *
 * On macOS the JDK's `WatchService` itself polls (every few seconds); [PollingFileWatcher] gives more control.
 *
 * @param targets what to watch.
 * @param debounce quiet period before a burst of changes is reported.
 * @param maxWait the longest a batch is held back while changes keep arriving; infinite by default.
 * @param ioDispatcher where registration, directory walks and the blocking event loop run.
 */
class NativeFileWatcher internal constructor(
    override val targets: List<WatchTarget>,
    val debounce: Duration,
    val maxWait: Duration,
    private val ioDispatcher: CoroutineDispatcher,
    private val retryInterval: Duration,
    private val backendFactory: () -> WatchBackend,
) : FileWatcher {

    /**
     * @param targets what to watch.
     * @param debounce quiet period before a burst of changes is reported.
     * @param maxWait the longest a batch is held back while changes keep arriving; infinite by default.
     * @param ioDispatcher where registration, directory walks and the blocking event loop run.
     */
    constructor(
        targets: List<WatchTarget>,
        debounce: Duration = FileWatcher.DEFAULT_DEBOUNCE,
        maxWait: Duration = Duration.INFINITE,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(targets, debounce, maxWait, ioDispatcher, DEFAULT_RETRY_INTERVAL, { NioWatchBackend() })

    init {
        require(!debounce.isNegative()) { "debounce must not be negative: $debounce" }
        require(maxWait.isPositive()) { "maxWait must be positive: $maxWait" }
        require(retryInterval.isPositive()) { "retryInterval must be positive: $retryInterval" }
    }

    override fun changes(initialRescan: Boolean): Flow<FileChanges> = channelFlow {
        val backend = runInterruptible(ioDispatcher) { backendFactory() }
        try {
            val state = NativeWatchState(targets, backend)
            runInterruptible(ioDispatcher) { state.start() }
            val accumulator = ChangeAccumulator()
            val activity = Channel<Unit>(Channel.CONFLATED)
            launch(ioDispatcher) {
                runInterruptible {
                    pump(state, backend) { changes -> if (accumulator.record(changes)) activity.trySend(Unit) }
                }
            }
            if (initialRescan && targets.isNotEmpty()) send(FileChanges.rescanOf(targets))
            debounceLoop(accumulator, activity, debounce, maxWait) { send(it) }
        } finally {
            backend.close() // wakes the pump if it is waiting in poll()
        }
    }.buffer(Channel.RENDEZVOUS)

    /** The blocking event loop. Returns when the backend is closed; ends with an exception on interruption. */
    private fun pump(state: NativeWatchState, backend: WatchBackend, sink: (RawChanges) -> Unit) {
        var nextRetry = TimeSource.Monotonic.markNow() + retryInterval
        while (true) {
            val key = try {
                backend.poll(if (state.hasPendingRoots) minOf(POLL_TIMEOUT, retryInterval) else POLL_TIMEOUT)
            } catch (e: ClosedWatchServiceException) {
                return
            }
            if (key != null) sink(state.onKey(key))
            if (state.hasPendingRoots && nextRetry.hasPassedNow()) {
                sink(state.retryPendingRoots())
                nextRetry = TimeSource.Monotonic.markNow() + retryInterval
            }
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
        }
    }

    internal companion object {
        /** How often a missing target directory is looked for again. */
        val DEFAULT_RETRY_INTERVAL: Duration = 2.seconds

        /** Upper bound on one blocking wait; cancellation does not depend on it (closing wakes the wait). */
        private val POLL_TIMEOUT: Duration = 500.milliseconds
    }
}
