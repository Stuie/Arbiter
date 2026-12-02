package ie.stu.arbiter.watch

import ie.stu.arbiter.ingest.WatchTarget
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Path
import kotlin.time.Duration

/** What happened to one file, as far as a watcher could tell. */
internal enum class ChangeKind { CREATED, MODIFIED, DELETED }

/** One observed change to a matched file. */
internal data class RawChange(val path: Path, val kind: ChangeKind)

/** Changes observed in one step of a watcher (one key's events, one poll). */
internal data class RawChanges(
    val changes: List<RawChange> = emptyList(),
    val rescan: Set<WatchTarget> = emptySet(),
) {
    fun isEmpty(): Boolean = changes.isEmpty() && rescan.isEmpty()

    companion object {
        val NONE = RawChanges()
    }
}

/**
 * Collects raw changes between two flushes and coalesces them into one [FileChanges].
 *
 * Coalescing rules:
 * - every path is reported once, however many events it had;
 * - a path whose first event in the batch was a creation and whose last was a deletion is dropped: it did not
 *   exist before the burst and does not exist after it (the temporary file of an atomic save);
 * - rescan targets are unioned.
 *
 * Thread-safe: a watcher's producer thread [record]s while the debounce loop [drain]s.
 */
internal class ChangeAccumulator {
    private val lock = Any()
    private val first = LinkedHashMap<Path, ChangeKind>()
    private val last = HashMap<Path, ChangeKind>()
    private val rescan = LinkedHashSet<WatchTarget>()

    /** Adds [changes]; returns false when there was nothing to add. */
    fun record(changes: RawChanges): Boolean {
        if (changes.isEmpty()) return false
        synchronized(lock) {
            for (change in changes.changes) {
                first.putIfAbsent(change.path, change.kind)
                last[change.path] = change.kind
            }
            rescan += changes.rescan
        }
        return true
    }

    /** Everything recorded since the last drain, coalesced; [FileChanges.NONE] when nothing was. */
    fun drain(): FileChanges = synchronized(lock) {
        val paths = first.keys.filterTo(LinkedHashSet()) { path ->
            !(first[path] == ChangeKind.CREATED && last[path] == ChangeKind.DELETED)
        }
        val result = if (paths.isEmpty() && rescan.isEmpty()) {
            FileChanges.NONE
        } else {
            FileChanges(paths, LinkedHashSet(rescan))
        }
        first.clear()
        last.clear()
        rescan.clear()
        result
    }
}

/**
 * The debounce loop shared by both watchers. It never returns; it ends by cancellation.
 *
 * Producers [ChangeAccumulator.record] changes and then send `Unit` on [activity] (a conflated channel). The loop
 * waits for activity, then keeps waiting while more activity arrives within [debounce] of the previous one, but
 * no longer than [maxWait] in total; then it drains [accumulator] and passes a non-empty batch to [emit].
 *
 * The loop is lossless by construction: the data lives in [accumulator], recorded before its activity signal is
 * sent, so a signal lost to a timeout race only means the data is flushed by the current or the next drain.
 * Timing uses coroutine delays only, so it runs on virtual time under `kotlinx-coroutines-test`.
 */
internal suspend fun debounceLoop(
    accumulator: ChangeAccumulator,
    activity: ReceiveChannel<Unit>,
    debounce: Duration,
    maxWait: Duration,
    emit: suspend (FileChanges) -> Unit,
): Nothing {
    while (true) {
        activity.receive()
        withTimeoutOrNull(maxWait) {
            while (withTimeoutOrNull(debounce) { activity.receive() } != null) {
                // More activity within the quiet period: keep waiting.
            }
        }
        val batch = accumulator.drain()
        if (!batch.isEmpty()) emit(batch)
    }
}
