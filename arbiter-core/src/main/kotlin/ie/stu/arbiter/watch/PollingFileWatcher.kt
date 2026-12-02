package ie.stu.arbiter.watch

import ie.stu.arbiter.ingest.WatchTarget
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.time.Duration

/**
 * A [FileWatcher] that takes a snapshot of every target (path, size and modification time of each matched file)
 * every [interval] and reports the differences.
 *
 * Use it where `WatchService` is unreliable (network drives, some virtual file systems) and in tests: with
 * [ioDispatcher] set to a test dispatcher, snapshots and timing run on virtual time and are fully deterministic.
 *
 * Semantics match [NativeFileWatcher] with these differences:
 * - changes are noticed at the next snapshot, so latency is up to [interval] plus [debounce];
 * - a file rewritten with the same size within the file system's timestamp resolution is not seen as modified;
 * - a file created and deleted between two snapshots is never seen;
 * - a target directory that exists but cannot be read (for example a disconnected network drive) keeps its
 *   previous snapshot, so a transient outage does not look like every file being deleted and re-created.
 *   A directory that no longer exists is genuinely empty: its files are reported as deleted.
 * - there is no event queue to overflow, so [FileChanges.rescan] is only set in the initial batch.
 *
 * @param targets what to watch.
 * @param debounce quiet period before a burst of changes is reported.
 * @param interval time between the end of one snapshot and the start of the next.
 * @param maxWait the longest a batch is held back while changes keep arriving; infinite by default.
 * @param ioDispatcher where snapshots (blocking file I/O) run.
 */
class PollingFileWatcher(
    override val targets: List<WatchTarget>,
    val debounce: Duration = FileWatcher.DEFAULT_DEBOUNCE,
    val interval: Duration = FileWatcher.DEFAULT_POLL_INTERVAL,
    val maxWait: Duration = Duration.INFINITE,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FileWatcher {

    init {
        require(!debounce.isNegative()) { "debounce must not be negative: $debounce" }
        require(interval.isPositive()) { "interval must be positive: $interval" }
        require(maxWait.isPositive()) { "maxWait must be positive: $maxWait" }
    }

    private val resolved = targets.map(::ResolvedTarget)

    override fun changes(initialRescan: Boolean): Flow<FileChanges> = channelFlow {
        val baseline = withContext(ioDispatcher) { snapshot(null) }
        val accumulator = ChangeAccumulator()
        val activity = Channel<Unit>(Channel.CONFLATED)
        launch {
            var previous = baseline
            while (true) {
                delay(interval)
                val current = withContext(ioDispatcher) { snapshot(previous) }
                if (accumulator.record(RawChanges(diff(previous.files, current.files)))) activity.trySend(Unit)
                previous = current
            }
        }
        if (initialRescan && targets.isNotEmpty()) send(FileChanges.rescanOf(targets))
        debounceLoop(accumulator, activity, debounce, maxWait) { send(it) }
    }.buffer(Channel.RENDEZVOUS)

    /** Size and modification time: what the snapshot compares. */
    private data class FileStamp(val size: Long, val modified: FileTime)

    /** One snapshot: per target (aligned with [resolved]), the matched files and their stamps. */
    private class Snapshot(val perTarget: List<Map<Path, FileStamp>>) {
        /** All targets merged; a file matched by several targets appears once. */
        val files: Map<Path, FileStamp> = perTarget.fold(HashMap()) { acc, map -> acc.apply { putAll(map) } }
    }

    private fun snapshot(previous: Snapshot?): Snapshot = Snapshot(
        resolved.mapIndexed { index, target ->
            val files = HashMap<Path, FileStamp>()
            when (target.walk { file, attrs -> files[file] = FileStamp(attrs.size(), attrs.lastModifiedTime()) }) {
                WalkOutcome.OK, WalkOutcome.MISSING -> files
                WalkOutcome.UNREADABLE -> previous?.perTarget?.get(index) ?: emptyMap()
            }
        },
    )

    private fun diff(before: Map<Path, FileStamp>, after: Map<Path, FileStamp>): List<RawChange> = buildList {
        for ((path, stamp) in after) {
            when (before[path]) {
                null -> add(RawChange(path, ChangeKind.CREATED))
                stamp -> Unit
                else -> add(RawChange(path, ChangeKind.MODIFIED))
            }
        }
        for (path in before.keys) {
            if (path !in after) add(RawChange(path, ChangeKind.DELETED))
        }
    }
}
