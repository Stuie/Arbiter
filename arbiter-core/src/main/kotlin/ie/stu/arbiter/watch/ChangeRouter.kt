package ie.stu.arbiter.watch

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.contracts.ContractSource
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptSource
import ie.stu.arbiter.ingest.WatchTarget
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.Path

/**
 * Maps changed files to the chapters they affect (plan F29), for watch mode.
 *
 * Every changed path is offered to [ManuscriptSource.affectedChapters], and to
 * [ContractSource.affectedChapters] of each contract source whose [ContractSource.watchTargets] cover it (so a
 * contract file change re-verifies the chapters that file declares). Answers are unioned; any "cannot tell"
 * (null) makes the result [AffectedChapters.All].
 *
 * The result is also [AffectedChapters.All] when:
 * - the batch [FileChanges.requiresRescan] (events were lost, or it is the initial batch);
 * - a source throws an [ArbiterException] or an I/O exception while answering, including
 *   [ManuscriptSource.chapters] failing on a half-written index: verifying everything again surfaces the real
 *   error through the normal verification path instead of losing the change.
 *
 * Methods do blocking file I/O (sources may read files to answer); call them from `Dispatchers.IO`, or use
 * [routeWith].
 *
 * @param manuscript the manuscript source being watched.
 * @param contractSources the contract sources in use.
 */
class ChangeRouter(
    private val manuscript: ManuscriptSource,
    private val contractSources: List<ContractSource>,
) {
    /** A router for one manuscript source and one contract source. */
    constructor(manuscript: ManuscriptSource, contracts: ContractSource) : this(manuscript, listOf(contracts))

    /** Everything to watch: the manuscript's and every contract source's targets, without duplicates. */
    fun watchTargets(): List<WatchTarget> =
        (manuscript.watchTargets() + contractSources.flatMap { it.watchTargets() }).distinct()

    /**
     * The chapters affected by [changes]. [ManuscriptSource.chapters] is listed (at most once) only if a contract
     * source needs it to resolve chapter references.
     */
    fun route(changes: FileChanges): AffectedChapters = route(changes) { manuscript.chapters() }

    /** The chapters affected by [changes], resolving contract `chapter:` references against [chapters]. */
    fun route(changes: FileChanges, chapters: List<ChapterRef>): AffectedChapters = route(changes) { chapters }

    private fun route(changes: FileChanges, listChapters: () -> List<ChapterRef>): AffectedChapters {
        if (changes.requiresRescan) return AffectedChapters.All
        if (changes.paths.isEmpty()) return AffectedChapters.NONE
        return try {
            val chapters by lazy(LazyThreadSafetyMode.NONE, listChapters)
            val contractTargets = contractSources.map { it to it.watchTargets() }
            var affected = AffectedChapters.NONE
            for (path in changes.paths) {
                affected += forPath(path, contractTargets) { chapters }
                if (affected == AffectedChapters.All) break
            }
            affected
        } catch (e: ArbiterException) {
            AffectedChapters.All
        } catch (e: IOException) {
            AffectedChapters.All
        } catch (e: UncheckedIOException) {
            AffectedChapters.All
        }
    }

    private fun forPath(
        path: Path,
        contractTargets: List<Pair<ContractSource, List<WatchTarget>>>,
        chapters: () -> List<ChapterRef>,
    ): AffectedChapters {
        var affected = AffectedChapters.of(manuscript.affectedChapters(path))
        for ((source, targets) in contractTargets) {
            if (affected == AffectedChapters.All) break
            if (targets.none { it.matches(path) }) continue
            affected += AffectedChapters.of(source.affectedChapters(path, chapters()))
        }
        return affected
    }
}

/**
 * A batch of file changes together with the chapters it affects.
 *
 * @property changes what the watcher reported.
 * @property affected the chapters to re-verify; never empty when produced by [routeWith].
 */
data class RoutedChanges(val changes: FileChanges, val affected: AffectedChapters)

/**
 * Routes each batch through [router] on [ioDispatcher] and drops batches that affect no chapter.
 *
 * Typical watch loop (the facade's job):
 * ```
 * val router = ChangeRouter(manuscript, contracts)
 * FileWatcher(router.watchTargets()).changes(initialRescan = true)
 *     .routeWith(router)
 *     .collect { routed -> routed.affected.select(manuscript.chapters()).forEach { verify(it) } }
 * ```
 */
fun Flow<FileChanges>.routeWith(
    router: ChangeRouter,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
): Flow<RoutedChanges> =
    map { changes -> RoutedChanges(changes, withContext(ioDispatcher) { router.route(changes) }) }
        .filterNot { it.affected.isEmpty() }
