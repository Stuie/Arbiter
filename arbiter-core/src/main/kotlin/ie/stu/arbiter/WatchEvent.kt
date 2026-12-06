package ie.stu.arbiter

import ie.stu.arbiter.book.BookReport
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.WatchTarget
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.verifier.VerificationEvent
import ie.stu.arbiter.watch.FileWatcher
import ie.stu.arbiter.watch.PollingFileWatcher
import java.nio.file.Path
import kotlin.time.Duration

/**
 * How [Arbiter.watch] watches files.
 *
 * @property debounce how long the files must stay quiet before a batch of changes triggers a run (CLI
 *   `--debounce`).
 * @property polling use [ie.stu.arbiter.watch.PollingFileWatcher] (compares file sizes and modification times
 *   every [pollInterval]) instead of the operating system's file notifications. Slower, but works on network
 *   drives and where native watching fails.
 * @property pollInterval how often the polling watcher looks, when [polling].
 * @property watcher builds the watcher for the given targets instead of the two above (a GUI with its own change
 *   notifications, or a test); null for the default.
 */
data class WatchSettings(
    val debounce: Duration = FileWatcher.DEFAULT_DEBOUNCE,
    val polling: Boolean = false,
    val pollInterval: Duration = FileWatcher.DEFAULT_POLL_INTERVAL,
    val watcher: ((List<WatchTarget>) -> FileWatcher)? = null,
) {
    init {
        require(!debounce.isNegative()) { "debounce must not be negative: $debounce" }
        require(pollInterval.isPositive()) { "pollInterval must be positive: $pollInterval" }
    }

    /** The watcher these settings describe, over [targets]. */
    fun createWatcher(targets: List<WatchTarget>): FileWatcher =
        watcher?.invoke(targets)
            ?: if (polling) PollingFileWatcher(targets, debounce, pollInterval) else FileWatcher(targets, debounce)
}

/**
 * Progress of [Arbiter.watch] (decision 0805). In order:
 * 1. one [Watching] once the files to watch are known;
 * 2. for each run, starting with the initial run of every selected chapter: [RunStarted], the verifier's events
 *    wrapped in [Verification], then [RunFinished];
 * 3. a [Problem] whenever the chapter list cannot be read for a batch of changes; watching continues;
 * 4. [Stopped] only when there is nothing to watch (after the initial run). Otherwise the flow runs until it is
 *    cancelled, or fails (for example with a `SourceException` when a folder cannot be watched natively; the
 *    polling watcher may work instead).
 */
sealed interface WatchEvent {

    /** Watching [targets] (empty when there is nothing to watch), with the polling watcher when [polling]. */
    data class Watching(val targets: List<WatchTarget>, val polling: Boolean) : WatchEvent

    /**
     * Run [run] (1 = the initial run) starts verifying [chapters], in reading order.
     *
     * @property changedFiles the changed files that triggered it (empty for the initial run).
     * @property rescan true when the watcher could not say exactly what changed (the initial run, lost events).
     */
    data class RunStarted(
        val run: Int,
        val chapters: List<ChapterRef>,
        val changedFiles: Set<Path>,
        val rescan: Boolean,
    ) : WatchEvent

    /** An event of run [run], exactly as [Arbiter.verify] would emit it. */
    data class Verification(val run: Int, val event: VerificationEvent) : WatchEvent

    /**
     * Run [run] is over.
     *
     * @property reports the reports of the chapters that completed, in reading order.
     * @property failures the chapters that ended in `Failed` (backend unavailable, unreadable chapter, contract
     *   errors). After a backend failure the remaining chapters of the run are [skipped].
     * @property skipped chapters of the run that were not verified because the backend became unavailable.
     * @property changes contracts whose status differs from the last completed run of the same chapter, in
     *   report order; on a chapter's first completed run every contract is listed with `before == null`.
     * @property book the book section after this run (decision 1006), or null without book files.
     */
    data class RunFinished(
        val run: Int,
        val reports: List<ChapterVerificationReport>,
        val failures: List<VerificationEvent.Failed>,
        val skipped: List<ChapterRef>,
        val changes: List<StatusChange>,
        val book: BookReport? = null,
    ) : WatchEvent

    /** Something went wrong outside a chapter run (the chapter list could not be read); watching continues. */
    data class Problem(val error: ArbiterException) : WatchEvent

    /** Watching ended on its own: [reason] (there was nothing to watch). */
    data class Stopped(val reason: String) : WatchEvent
}

/**
 * A contract whose status changed between two completed runs of [chapter].
 *
 * @property before the previous status; null when the contract was not in the previous report (new contract,
 *   or the chapter's first run).
 * @property after the new status; null when the contract is no longer in the chapter's contract set.
 */
data class StatusChange(
    val chapter: ChapterRef,
    val path: ContractPath,
    val before: VerificationStatus?,
    val after: VerificationStatus?,
) {
    companion object {
        /** The status changes from [previous] (null: no earlier report) to [current], in [current]'s order. */
        fun between(previous: ChapterVerificationReport?, current: ChapterVerificationReport): List<StatusChange> {
            val before = previous?.results?.associate { it.contract.path to it.status }.orEmpty()
            val after = current.results.associate { it.contract.path to it.status }
            val changed = current.results.map { it.contract.path }.filter { before[it] != after[it] }
            val removed = previous?.results?.map { it.contract.path }?.filter { it !in after }.orEmpty()
            return (changed + removed).map { StatusChange(current.chapter, it, before[it], after[it]) }
        }
    }
}
