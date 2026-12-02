package ie.stu.arbiter.watch

import ie.stu.arbiter.ingest.WatchTarget
import java.nio.file.Path

/**
 * One debounced batch of changes reported by a [FileWatcher].
 *
 * A batch says *which* files changed, not how: a created, modified or deleted file is simply in [paths]. Callers
 * re-read whatever they need (sources re-read files on every call).
 *
 * @property paths absolute, normalized paths of files that were created, modified or deleted during the burst.
 *   Only files matched by one of the watcher's targets ([WatchTarget.matches]) are included, never directories:
 *   a directory that is created, moved in, deleted or moved out is reported as the matching files inside it.
 *   A file created and deleted again within the same burst (the temporary file of an atomic save) is omitted.
 * @property rescan targets whose state the watcher lost track of: anything under them may have changed, whether
 *   or not it is in [paths]. Non-empty after the operating system's event queue overflowed, when a watched
 *   directory became inaccessible, and in the initial batch requested with `changes(initialRescan = true)`.
 */
data class FileChanges(
    val paths: Set<Path>,
    val rescan: Set<WatchTarget> = emptySet(),
) {
    /** True when [rescan] is non-empty: individual [paths] are not the whole story. */
    val requiresRescan: Boolean get() = rescan.isNotEmpty()

    /** True when nothing changed. Watchers never emit an empty batch. */
    fun isEmpty(): Boolean = paths.isEmpty() && rescan.isEmpty()

    /** Both batches merged (union of paths and of rescan targets). */
    operator fun plus(other: FileChanges): FileChanges = FileChanges(paths + other.paths, rescan + other.rescan)

    companion object {
        /** A batch with no changes. */
        val NONE: FileChanges = FileChanges(emptySet(), emptySet())

        /** A batch that says "anything under [targets] may have changed". */
        fun rescanOf(targets: Collection<WatchTarget>): FileChanges = FileChanges(emptySet(), targets.toSet())
    }
}
