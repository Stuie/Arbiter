package ie.stu.arbiter.watch

import ie.stu.arbiter.ingest.WatchTarget
import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Watches a set of [WatchTarget]s and reports debounced batches of changed files (plan F29).
 *
 * Two implementations share this API:
 * - [NativeFileWatcher], built on `java.nio.file.WatchService` (the default; see the `FileWatcher(...)` factory);
 * - [PollingFileWatcher], which compares directory snapshots on a timer (network drives, file systems without
 *   change notification, deterministic tests).
 *
 * Batches are debounced: a burst of events (an editor's temp-file-then-rename save, Neo writing `book.json`, its
 * `.bak` and a chapter file) produces one [FileChanges] once the targets have been quiet for the debounce period.
 *
 * Watchers are read-only: they never create, modify or lock files in the watched directories (plan F28).
 */
interface FileWatcher {
    /** What is watched. */
    val targets: List<WatchTarget>

    /**
     * A cold flow of change batches. Each collection starts its own watch: registration (or the baseline
     * snapshot) happens when collection starts, and cancelling the collector stops watching and releases every
     * resource, including the `WatchService`.
     *
     * The flow never completes normally and never emits an empty batch. It has no buffer: while the collector is
     * busy (for example re-verifying a chapter), new changes accumulate and arrive merged in the next batch.
     *
     * @param initialRescan when true, the first element is [FileChanges.rescanOf] all [targets], emitted as
     *   soon as watching has started. Use it to run an initial pass with no window in which a change could be
     *   missed between "read everything" and "start watching". Nothing is emitted when [targets] is empty.
     * @throws ie.stu.arbiter.SourceException (from collection) when a target directory exists but cannot be watched.
     */
    fun changes(initialRescan: Boolean = false): Flow<FileChanges>

    companion object {
        /** Default quiet period before a burst of changes is reported. */
        val DEFAULT_DEBOUNCE: Duration = 1500.milliseconds

        /** Default interval between snapshots for [PollingFileWatcher]. */
        val DEFAULT_POLL_INTERVAL: Duration = 1.seconds
    }
}

/**
 * The default [FileWatcher]: a [NativeFileWatcher] on `java.nio.file.WatchService`.
 *
 * @param targets what to watch.
 * @param debounce quiet period before a burst of changes is reported.
 */
fun FileWatcher(targets: List<WatchTarget>, debounce: Duration = FileWatcher.DEFAULT_DEBOUNCE): FileWatcher =
    NativeFileWatcher(targets, debounce)
