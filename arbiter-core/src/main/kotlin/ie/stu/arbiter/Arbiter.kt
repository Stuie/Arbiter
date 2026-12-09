package ie.stu.arbiter

import ie.stu.arbiter.book.BookAggregator
import ie.stu.arbiter.book.BookContract
import ie.stu.arbiter.book.BookContractSet
import ie.stu.arbiter.book.BookMetrics
import ie.stu.arbiter.book.BookPart
import ie.stu.arbiter.book.BookPlanner
import ie.stu.arbiter.book.BookReport
import ie.stu.arbiter.book.BookResult
import ie.stu.arbiter.cache.CacheStore
import ie.stu.arbiter.cache.JsonDirectoryCacheStore
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.contracts.ContractSource
import ie.stu.arbiter.contracts.ContractSources
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.ManuscriptSource
import ie.stu.arbiter.ingest.ManuscriptSources
import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.llm.LlmClients
import ie.stu.arbiter.llm.LlmDescriptor
import ie.stu.arbiter.llm.LlmHealth
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationSummary
import ie.stu.arbiter.project.LlmConfig
import ie.stu.arbiter.project.Project
import ie.stu.arbiter.project.ProjectLoader
import ie.stu.arbiter.steps.InMemoryStepCache
import ie.stu.arbiter.steps.JsonStepCache
import ie.stu.arbiter.steps.Requirement
import ie.stu.arbiter.steps.Requirements
import ie.stu.arbiter.steps.StepCache
import ie.stu.arbiter.steps.StepOutcome
import ie.stu.arbiter.steps.StepProgress
import ie.stu.arbiter.steps.StepRunner
import ie.stu.arbiter.text.TolerantQuoteLocator
import ie.stu.arbiter.text.TypographicNormalizer
import ie.stu.arbiter.verifier.ChapterVerifier
import ie.stu.arbiter.verifier.DefaultChapterVerifier
import ie.stu.arbiter.verifier.VerificationEvent
import ie.stu.arbiter.verifier.VerifyOptions
import ie.stu.arbiter.watch.AffectedChapters
import ie.stu.arbiter.watch.ChangeRouter
import ie.stu.arbiter.watch.FileChanges
import ie.stu.arbiter.watch.routeWith
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * The one entry point the CLI uses now and a GUI will use later (plan §4 INT, findings F13, F29, F32; decisions
 * 0804–0806). It ties a manuscript source, a contract source, an LLM client, the verifier and the cache together.
 *
 * Open a project with [open] (after [ProjectLoader]; legacy layouts are projects too, see
 * [ProjectLoader.legacy] and [ProjectLoader.legacyFolder]). Every
 * configuration value reaches its component: `source`/`ingest` build the manuscript source, `contracts` the
 * contract source (outline cards included), `llm` the client (backend, model, URL, key variable, timeout) and the
 * request options (temperature, seed, context window, reasoning), `verify` the strategy and batch size, and
 * `cache` the cache store. `verify.fail_on` is the front end's (see `project.config.verify.failOn`).
 *
 * Threading: suspend functions run their blocking file I/O on the I/O dispatcher, never on the caller's thread.
 * Flows are cold and cancellation-safe: cancelling a collection stops at the next suspension point, results
 * verified so far stay in the cache, and no terminal event is emitted. Two runs never verify the same chapter at
 * the same time through one facade (the second waits), so their cache writes cannot interleave.
 *
 * The LLM client is created on first use, so commands that need no model (chapters, contracts, lint, most of
 * doctor) work even when the backend is misconfigured.
 *
 * @property project the project this facade was opened on; null when it was wired directly.
 * @property manuscript where chapters come from.
 * @property contractSource where contracts come from.
 * @property defaultOptions verification options used when none are given: the project's
 *   `ProjectConfig.toVerifyOptions()` when opened from a project.
 */
class Arbiter internal constructor(
    val project: Project?,
    val manuscript: ManuscriptSource,
    val contractSource: ContractSource,
    private val backend: LlmHandle,
    private val cacheStore: CacheStore?,
    val defaultOptions: VerifyOptions,
    private val ioDispatcher: CoroutineDispatcher,
) {
    /**
     * Wires a facade directly from its parts (tests, embedding). [verifier] should use [llm]; no cache pruning
     * happens unless the verifier's own cache is also given to it, which this constructor does not know about.
     */
    constructor(
        manuscript: ManuscriptSource,
        contractSource: ContractSource,
        llm: LlmClient,
        verifier: ChapterVerifier = DefaultChapterVerifier(llm),
        defaultOptions: VerifyOptions = VerifyOptions(),
    ) : this(null, manuscript, contractSource, LlmHandle.of(llm, verifier), null, defaultOptions, Dispatchers.IO)

    private val chapterLocks = ConcurrentHashMap<String, Mutex>()

    /**
     * The results of each chapter's derived book contracts from its latest run through this facade, by chapter id
     * and then path (decision 1006). [book] combines them; chapters not run use the cache.
     */
    private val latestParts = ConcurrentHashMap<String, Map<String, VerificationResult>>()

    /** The latest outcome of each `across` comparison checked through this facade, by requirement key (decision 1011). */
    private val latestAcross = ConcurrentHashMap<String, StepOutcome>()

    /** Where the comparison steps cache their answers: `<cache>/steps`, or memory without a project cache. */
    private val stepCache: StepCache =
        project?.cacheDir?.takeIf { cacheStore != null }?.let { JsonStepCache(it.resolve("steps"), ioDispatcher) } ?: InMemoryStepCache()

    /** Where results are cached, or null when caching is off or unknown. */
    val cacheDir: Path? get() = project?.cacheDir

    /**
     * The backend and model in use.
     *
     * @throws ArbiterException if the LLM client cannot be created (see [LlmClients.create]).
     */
    val llmDescriptor: LlmDescriptor get() = backend.client().descriptor

    /** The manuscript's chapters in reading order. */
    suspend fun chapters(): List<ChapterRef> = io { manuscript.chapters() }

    /**
     * The chapters [selectors] name (chapter id, order number or title; see [ChapterSelectors]), in reading
     * order; every chapter when [selectors] is empty.
     *
     * @throws ConfigException when a selector matches no chapter or several.
     */
    suspend fun selectChapters(selectors: List<String>): List<ChapterRef> = ChapterSelectors.select(chapters(), selectors)

    /** Loads one chapter: the cleaned text Arbiter sends to the model, its sections and notes. */
    suspend fun load(chapterId: String): ManuscriptChapter = io { manuscript.load(chapterId) }

    /** The contracts for [chapter], with every warning (INFO lint included). */
    suspend fun contracts(chapter: ManuscriptChapter): ContractSet = io { contractSource.contractsFor(chapter) }

    /**
     * Contract problems not tied to one chapter: contract files naming unknown or ambiguous chapters, files with
     * no chapter, unreadable or malformed files, a missing contracts directory (INFO). Per-chapter problems are in
     * each [contracts] set; an unreadable file may be reported in both.
     */
    suspend fun lint(): List<ContractWarning> = io { contractSource.lint(manuscript.chapters()) }

    /**
     * What the book files in the contracts directory declare (decision 1001): book contracts with their placements,
     * targets and groups; empty when there are none. Their problems are in [lint].
     */
    suspend fun bookContracts(): BookContractSet = io { contractSource.book() }

    /**
     * The book section (decisions 1000, 1004 and 1006): the draft's progress, the results of the book files'
     * targets, and each book contract combined from its chapters' results. Null when there are no book files and
     * [final] is false.
     *
     * Counting needs no model. A book contract's share in a chapter is that chapter's result from its latest run
     * through this facade ([verify], [watch]) or, failing that, a cached result still valid for the chapter's
     * current text; with neither it is "not checked in this run". With [chapterIds] (a subset run), only the book
     * contracts involving those chapters are listed; targets are always about the whole book.
     *
     * With [final] (`verify --final`), minimums are requirements and the finishing checks (no placeholders left,
     * every chapter written) are results. A chapter that cannot be read is left out, with a warning.
     *
     * @param options the run's options; the cache is consulted only when they allow it.
     * @throws ArbiterException when the chapter list cannot be read.
     */
    suspend fun book(final: Boolean = false, chapterIds: List<String>? = null, options: VerifyOptions = defaultOptions): BookReport? {
        val set = io { contractSource.book() }
        if (set.isEmpty && !final) return null
        val refs = chapters()
        val plan = planOf(set, refs)
        val verifier = if (plan != null) runCatching { backend.verifier() }.getOrNull() else null
        val phrases = BookMetrics.phrases(set)
        val warnings = ArrayList<String>()
        val counts = ArrayList<BookMetrics.ChapterCounts>()
        val parts = HashMap<String, BookAggregator.ChapterParts>()
        var previousStateAfter = emptyList<Contract>()
        for (ref in refs) {
            val chapter = try {
                io { manuscript.load(ref.id) }
            } catch (e: ArbiterException) {
                warnings += "${ref.order}. ${ref.displayName} could not be read, so it is not counted: ${e.message.orEmpty().trim()}"
                previousStateAfter = emptyList()
                continue
            }
            counts += BookMetrics.count(chapter, phrases)
            if (plan == null) continue
            val derived = plan.derived(ref, previousStateAfter)
            parts[ref.id] = BookAggregator.ChapterParts(ref, derived, partsOf(chapter, derived, verifier, options), chapter.text.isBlank())
            if (plan.continuity) previousStateAfter = stateAfterOf(chapter)
        }
        val (progress, counted) = BookMetrics.evaluate(set, counts, final)
        val placed = plan?.let { BookAggregator.combine(it, parts, chapterIds?.toSet()) }.orEmpty()
        val across = acrossResults(set, refs, chapterIds?.toSet(), options)
        return BookReport(placed + across + counted, progress, final, warnings, set.sources)
    }

    /**
     * Verifies an already loaded [chapter] against [contracts] exactly as given (no filtering).
     */
    fun verify(
        chapter: ManuscriptChapter,
        contracts: ContractSet,
        options: VerifyOptions = defaultOptions,
    ): Flow<VerificationEvent> = flow {
        val verifier = backend.verifier()
        lockFor(chapter.ref.id).withLock { emitAll(verifier.verify(chapter, contracts, options)) }
    }

    /**
     * Loads and verifies the chapters [chapterIds] (exact ids; every chapter when null) one after another in reading
     * order, emitting each chapter's events.
     *
     * For each chapter, either the verifier's events (one `Started`, …, one `Completed` or `Failed`, as documented
     * on [ChapterVerifier.verify]), or a single `Failed` with no partial report when the chapter cannot be loaded,
     * its contracts cannot be read, or its contract set has ERROR warnings and [allowContractErrors] is false (the
     * error is then a [ConfigException] listing them). INFO lint warnings are left out of the contract set the
     * verifier sees, so they do not clutter reports; [contracts] and [lint] still show them.
     *
     * The run stops after a `Failed` whose error is backend-unavailable (`isBackendUnavailable`); other failures
     * only end their chapter. When every chapter is verified (null [chapterIds]) and the cache is in use, cached
     * results of chapters that no longer exist are deleted first; a failure to do so becomes a `Warning` event in
     * the first chapter.
     *
     * The flow throws, before emitting anything, a [ConfigException] for an unknown chapter id, the source's
     * exception when the chapter list cannot be read, or the client's exception when the LLM client cannot be
     * created ([ConfigException], [LlmAuthException]).
     */
    fun verify(
        chapterIds: List<String>? = null,
        options: VerifyOptions = defaultOptions,
        allowContractErrors: Boolean = false,
    ): Flow<VerificationEvent> = flow {
        val all = chapters()
        val selected = if (chapterIds == null) all else byIds(all, chapterIds)
        if (selected.isEmpty()) return@flow
        backend.verifier() // fail before any event if the client cannot be created
        val notices = if (chapterIds == null) pruneCache(all, options) else mutableListOf()
        val context = runContext(all)
        for (ref in selected) {
            val outcome = runChapter(ref, options, allowContractErrors, notices, context) { emit(it) }
            if (outcome is ChapterOutcome.Failed && outcome.event.error.isBackendUnavailable) return@flow
        }
        compareAcross(context, if (chapterIds == null) null else selected.mapTo(HashSet()) { it.id }, options, selected.last()) { emit(it) }
    }

    /**
     * Watches the manuscript and contract files and re-verifies the chapters each change affects (finding F29,
     * decision 0805). Events are described on [WatchEvent].
     *
     * The first run verifies every selected chapter ([chapterIds], exact ids; every chapter when null). It starts
     * only once the watcher is registered, so no change made during it is missed: changes made while a run is in
     * progress arrive, merged, as the next batch. Each batch is routed to the chapters it affects (a manuscript
     * file to its chapter, a contracts file to the chapters it declares; anything unclear to every chapter), and
     * only the selected ones among them are verified. Chapters are verified exactly as by [verify] with
     * `allowContractErrors = false`; a backend failure ends that run (the rest of its chapters are skipped) but not
     * the watch. Cached results of chapters that no longer exist are deleted at the start when the cache is in use.
     *
     * The flow throws, before watching, the same setup errors as [verify]; while watching it fails only when the
     * watcher fails (for example a `SourceException` when a folder cannot be watched natively; try
     * [WatchSettings.polling]). Cancel the collection to stop: the watcher is closed and the run in progress stops.
     */
    fun watch(
        chapterIds: List<String>? = null,
        options: VerifyOptions = defaultOptions,
        settings: WatchSettings = WatchSettings(),
    ): Flow<WatchEvent> = flow {
        val initial = chapters()
        val selection = chapterIds?.let { ids -> byIds(initial, ids).mapTo(LinkedHashSet()) { it.id } }
        backend.verifier()
        val router = ChangeRouter(manuscript, contractSource)
        val targets = io { router.watchTargets() }
        emit(WatchEvent.Watching(targets, settings.polling && settings.watcher == null))
        val state = WatchRunState(selection, pruneCache(initial, options))
        if (targets.isEmpty()) {
            watchRun(state, AffectedChapters.All, null, options) { emit(it) }
            emit(WatchEvent.Stopped("There are no files to watch."))
            return@flow
        }
        settings.createWatcher(targets)
            .changes(initialRescan = true)
            .routeWith(router, ioDispatcher)
            .collect { routed -> watchRun(state, routed.affected, routed.changes, options) { emit(it) } }
    }

    /**
     * Checks the whole setup without verifying anything (finding F12, decision 0806): the configuration, the
     * source and every chapter, the contracts, the backend and model, the context window against the longest
     * chapter, and the cache directory. Never throws for problems it finds; each becomes a check.
     */
    suspend fun doctor(): DoctorReport =
        Doctor(project, manuscript, contractSource, backend, defaultOptions, ioDispatcher).run()

    /**
     * The LLM backend's health (never throws for backend problems).
     *
     * @throws ArbiterException if the LLM client cannot be created.
     */
    suspend fun health(): LlmHealth = backend.client().health()

    /** Releases the LLM client, if one was created. The facade cannot verify afterwards. */
    suspend fun close() {
        backend.close()?.close()
    }

    /**
     * Each chapter's results for its derived book contracts (`book.` and `continuity.` paths) from its latest run
     * through this facade, by chapter id and then path. For the eval, which scores a chapter's share of a book
     * contract on its own (decision 0707); [book] combines them.
     */
    internal fun latestDerived(): Map<String, Map<String, VerificationResult>> = HashMap(latestParts)

    /**
     * The latest result of each `across` comparison checked through this facade, by the comparison's path
     * (`across[0]`). For the eval (decision 0707): unlike the Book section, it keeps the decision's confidence,
     * evidence and note.
     */
    internal fun latestAcrossResults(): Map<String, VerificationResult> =
        latestAcross.values.associate { it.requirement.contract.path.value to it.result }

    // --- internals -------------------------------------------------------------------------------------------

    private suspend fun <T> io(block: () -> T): T = withContext(ioDispatcher) { block() }

    private fun lockFor(chapterId: String): Mutex = chapterLocks.computeIfAbsent(chapterId) { Mutex() }

    private fun byIds(all: List<ChapterRef>, ids: List<String>): List<ChapterRef> {
        val known = all.mapTo(HashSet()) { it.id }
        val unknown = ids.filter { it !in known }.distinct()
        if (unknown.isNotEmpty()) {
            throw ConfigException(
                "No chapter with id ${unknown.joinToString(", ") { "'$it'" }}. " +
                    if (all.isEmpty()) "The manuscript has no chapters." else "Chapters: ${ChapterSelectors.list(all)}",
            )
        }
        val wanted = ids.toSet()
        return all.filter { it.id in wanted }
    }

    /**
     * Deletes the cached results of chapters not in [all], when the cache is in use; returns notices to show as
     * warnings. Skipped when [all] is empty: a source that momentarily lists nothing must not wipe the cache.
     */
    private suspend fun pruneCache(all: List<ChapterRef>, options: VerifyOptions): MutableList<String> {
        val store = cacheStore ?: return mutableListOf()
        if (!options.useCache || all.isEmpty()) return mutableListOf()
        return try {
            store.retainChapters(all.mapTo(HashSet()) { it.id })
            mutableListOf()
        } catch (e: IOException) {
            mutableListOf("Could not remove the cached results of deleted chapters: ${e.message ?: e::class.simpleName}")
        }
    }

    /**
     * What a run needs to know about the whole book: the chapters, the book files (empty when they cannot be read) and
     * the plan of placed book contracts (null when there is nothing to place).
     */
    private class RunContext(val all: List<ChapterRef>, val book: BookContractSet, val plan: BookPlanner.BookPlan?)

    private suspend fun runContext(all: List<ChapterRef>): RunContext {
        val set = try {
            io { contractSource.book() }
        } catch (e: ArbiterException) {
            BookContractSet.EMPTY
        }
        return RunContext(all, set, planOf(set, all))
    }

    /** A step runner for [options], reading chapters read-only through the manuscript source. */
    private fun steps(options: VerifyOptions, progress: suspend (StepProgress) -> Unit = {}): StepRunner = StepRunner(
        llm = backend.client(),
        cache = stepCache.takeIf { options.useCache },
        options = options,
        load = { ref ->
            try {
                io { manuscript.load(ref.id) }
            } catch (e: ArbiterException) {
                null
            }
        },
        progress = progress,
    )

    /** The `across` comparisons of [context], those involving [involving] when given (a subset run). */
    private fun acrossRequirements(context: RunContext, involving: Set<String>?): List<Requirement> =
        context.book.contracts
            .filter { it.contract.category == ContractCategory.ACROSS }
            .mapNotNull { Requirements.across(it, context.all, context.book.groupMap) }
            .filter { r -> involving == null || r.scope.any { it.id in involving } }

    /**
     * Runs the `across` comparisons involving [involving] (every one when null) after a run's chapters, emitting
     * progress as `Comparing` events on [anchor] (decision 1011). Their outcomes are kept for [book]. A backend that
     * becomes unavailable makes them ERROR results, with a warning.
     */
    private suspend fun compareAcross(
        context: RunContext,
        involving: Set<String>?,
        options: VerifyOptions,
        anchor: ChapterRef,
        emit: suspend (VerificationEvent) -> Unit,
    ) {
        val requirements = acrossRequirements(context, involving)
        if (requirements.isEmpty()) return
        val runner = steps(options) { p ->
            emit(VerificationEvent.Comparing(p.chapter ?: anchor, p.step, p.index, p.total, noting = p.chapter, across = true))
        }
        val outcomes = try {
            runner.run(requirements)
        } catch (e: ArbiterException) {
            if (!e.isBackendUnavailable) throw e
            val message = e.message?.trim() ?: "The model became unavailable."
            emit(VerificationEvent.Warning(anchor, "The comparisons across chapters were not finished: $message"))
            requirements.associate { it.key to StepOutcome(it, VerificationResult.error(it.contract, message)) }
        }
        latestAcross.putAll(outcomes)
    }

    /**
     * The Book section's `across` results: each from its latest run through this facade, else from the cache for the
     * chapters' current text, else SKIPPED "not checked in this run". With [involving], only those involving it.
     */
    private suspend fun acrossResults(set: BookContractSet, refs: List<ChapterRef>, involving: Set<String>?, options: VerifyOptions): List<BookResult> {
        val across = set.contracts.filter { it.contract.category == ContractCategory.ACROSS }
        if (across.isEmpty()) return emptyList()
        val built = across.map { it to Requirements.across(it, refs, set.groupMap) }
            .filter { (_, r) -> if (r == null) involving == null else involving == null || r.scope.any { it.id in involving } }
        val latest = built.mapNotNull { (_, r) -> r?.let { latestAcross[it.key]?.takeIf { o -> o.requirement == it } } }.associateBy { it.requirement.key }
        val toPeek = built.mapNotNull { it.second }.filter { it.key !in latest }
        val peeked = if (toPeek.isEmpty() || !options.useCache) {
            emptyMap()
        } else {
            try {
                steps(options).peek(toPeek)
            } catch (e: ArbiterException) {
                emptyMap()
            }
        }
        return built.map { (bc, r) ->
            val outcome = r?.let { latest[it.key] ?: peeked[it.key] }
            when {
                r == null -> acrossResult(bc, VerificationStatus.SKIPPED, "selects no chapter, so it is not checked")
                outcome == null -> acrossResult(bc, VerificationStatus.SKIPPED, BookAggregator.NOT_CHECKED)
                else -> acrossResult(bc, outcome)
            }
        }
    }

    private fun acrossResult(bc: BookContract, status: VerificationStatus, note: String) = BookResult(
        path = bc.contract.path.value,
        description = bc.contract.description,
        status = status,
        note = note,
        placement = Requirements.scopeLabel(bc.placement),
        origin = bc.contract.origin,
        category = ContractCategory.ACROSS,
    )

    /** An `across` result from its [outcome]: the parts are the chapters whose notes the decision cites, with quotes. */
    private fun acrossResult(bc: BookContract, outcome: StepOutcome): BookResult {
        val result = outcome.result
        val parts = outcome.requirement.scope.mapNotNull { c ->
            val cited = outcome.cited[c.id]
            when {
                outcome.unwritten.any { it.id == c.id } -> BookPart(c, VerificationStatus.SKIPPED, BookAggregator.NOT_WRITTEN)
                cited != null -> BookPart(
                    c,
                    result.status,
                    if (cited.size == 1) "1 note" else "${cited.size} notes",
                    result.copy(evidence = result.evidence.filter { it.chapter?.id == c.id }.map { it.copy(chapter = null) }),
                )
                else -> null
            }
        }
        val note = when {
            result.status != VerificationStatus.SATISFIED -> result.note ?: result.error
            else -> {
                val cited = outcome.cited.values.sumOf { it.size }
                val from = "from ${outcome.cited.size} chapter${if (outcome.cited.size == 1) "" else "s"}"
                (if (cited == 0) "nothing contradicts it" else "$cited note${if (cited == 1) "" else "s"} $from") +
                    if (result.confidence == ie.stu.arbiter.model.Confidence.LOW) "; low confidence" else ""
            }
        }
        return acrossResult(bc, result.status, note.orEmpty()).copy(parts = parts)
    }

    /**
     * The `see` contracts of [chapter] compared in steps (decision 1010), in [compared] order, emitting progress as
     * `Comparing` events. Returns the results and, when the backend became unavailable, the error.
     */
    private suspend fun compareChapter(
        chapter: ManuscriptChapter,
        compared: List<Contract>,
        context: RunContext,
        options: VerifyOptions,
        emit: suspend (VerificationEvent) -> Unit,
    ): Pair<List<VerificationResult>, ArbiterException?> {
        if (chapter.text.isBlank()) return compared.map { VerificationResult.skipped(it) } to null
        val results = HashMap<String, VerificationResult>()
        val requirements = ArrayList<Requirement>()
        for (contract in compared) {
            val built = Requirements.see(contract, chapter.ref, context.all, context.book.groupMap)
            built.warnings.forEach { emit(VerificationEvent.Warning(chapter.ref, it)) }
            val requirement = built.requirement
            if (requirement == null) results[contract.path.value] = VerificationResult.error(contract, built.problem ?: "Not compared.")
            else requirements += requirement
        }
        var failure: ArbiterException? = null
        if (requirements.isNotEmpty()) {
            val runner = steps(options) { p -> emit(VerificationEvent.Comparing(chapter.ref, p.step, p.index, p.total, noting = p.chapter)) }
            try {
                val outcomes = runner.run(requirements)
                requirements.forEach { r -> outcomes[r.key]?.let { results[r.contract.path.value] = it.result } }
            } catch (e: ArbiterException) {
                if (!e.isBackendUnavailable) throw e
                failure = e
            }
        }
        val message = failure?.message?.trim() ?: "Not compared."
        return compared.map { results[it.path.value] ?: VerificationResult.error(it, message) } to failure
    }

    /** The chapters whose `see` contracts refer to one of [changed], among [all] (for watch, decision 1010). */
    private suspend fun seeDependents(all: List<ChapterRef>, changed: Set<String>, context: RunContext): Set<String> {
        val out = HashSet<String>()
        for (ref in all) {
            if (ref.id in changed) continue
            val contracts = try {
                io { contractSource.contractsFor(manuscript.load(ref.id)) }.contracts
            } catch (e: ArbiterException) {
                continue
            }
            val refers = contracts.filter { Requirements.isCompared(it) }.any { c ->
                Requirements.see(c, ref, all, context.book.groupMap).requirement?.sources.orEmpty().any { it.id in changed }
            }
            if (refers) out += ref.id
        }
        return out
    }

    private fun planOf(set: BookContractSet, all: List<ChapterRef>): BookPlanner.BookPlan? =
        if (set.contracts.isEmpty() && !set.continuity) null else BookPlanner.plan(set, all).takeIf { !it.isEmpty }

    /** [chapter]'s chapter-wide `state_after` contracts, for continuity; empty when they cannot be read. */
    private suspend fun stateAfterOf(chapter: ManuscriptChapter): List<Contract> = try {
        io { contractSource.contractsFor(chapter) }.contracts.filter { it.category == ContractCategory.STATE_AFTER }
    } catch (e: ArbiterException) {
        emptyList()
    }

    /** The derived contracts of [chapter] under [plan]; with continuity, reads the previous chapter's contracts. */
    private suspend fun derivedFor(plan: BookPlanner.BookPlan?, chapter: ChapterRef): List<Contract> {
        if (plan == null) return emptyList()
        val previous = if (plan.continuity) plan.previous(chapter) else null
        val stateAfter = previous?.let { ref ->
            try {
                stateAfterOf(io { manuscript.load(ref.id) })
            } catch (e: ArbiterException) {
                emptyList()
            }
        }.orEmpty()
        return plan.derived(chapter, stateAfter)
    }

    /**
     * The results of [derived] in [chapter] for the book section: from the chapter's latest run when they were
     * checked with the same text of contract, else from the cache; SKIPPED for an unwritten chapter.
     */
    private suspend fun partsOf(
        chapter: ManuscriptChapter,
        derived: List<Contract>,
        verifier: ChapterVerifier?,
        options: VerifyOptions,
    ): Map<String, VerificationResult> {
        if (derived.isEmpty()) return emptyMap()
        if (chapter.text.isBlank()) return derived.associate { it.path.value to VerificationResult.skipped(it) }
        val latest = latestParts[chapter.ref.id].orEmpty()
        val out = LinkedHashMap<String, VerificationResult>()
        val missing = ArrayList<Contract>()
        for (c in derived) {
            val r = latest[c.path.value]
            if (r != null && r.contract.description == c.description && r.contract.category == c.category) {
                out[c.path.value] = r.copy(contract = c)
            } else {
                missing += c
            }
        }
        if (missing.isNotEmpty() && verifier != null) out += verifier.cached(chapter, missing, options)
        return out
    }

    /**
     * [report] without the derived book results, which are remembered for [book] (decision 1006). The summary is
     * recounted over the chapter's own results; the stats still cover the whole run.
     */
    private fun ownPart(report: ChapterVerificationReport, derived: Boolean): ChapterVerificationReport {
        if (!derived) return report
        val (book, own) = report.results.partition { BookPlanner.isDerived(it.contract.path) }
        latestParts[report.chapter.id] = latestParts[report.chapter.id].orEmpty() + book.associateBy { it.contract.path.value }
        return report.copy(results = own, summary = VerificationSummary.fromResults(own))
    }

    private sealed interface ChapterOutcome {
        data class Completed(val report: ChapterVerificationReport) : ChapterOutcome
        data class Failed(val event: VerificationEvent.Failed) : ChapterOutcome
    }

    /**
     * Loads, checks and verifies one chapter, emitting its events; [notices] are emitted as warnings right after
     * the first `Started` and then cleared. Returns null only if the verifier ended without a terminal event.
     */
    private suspend fun runChapter(
        ref: ChapterRef,
        options: VerifyOptions,
        allowContractErrors: Boolean,
        notices: MutableList<String>,
        context: RunContext,
        emit: suspend (VerificationEvent) -> Unit,
    ): ChapterOutcome? = lockFor(ref.id).withLock {
        suspend fun fail(chapter: ChapterRef, error: ArbiterException): ChapterOutcome {
            val event = VerificationEvent.Failed(chapter, error, partialReport = null)
            emit(event)
            return ChapterOutcome.Failed(event)
        }

        val chapter = try {
            io { manuscript.load(ref.id) }
        } catch (e: ArbiterException) {
            return@withLock fail(ref, e)
        }
        val contracts = try {
            io { contractSource.contractsFor(chapter) }
        } catch (e: ArbiterException) {
            return@withLock fail(chapter.ref, e)
        }
        if (contracts.hasErrors && !allowContractErrors) return@withLock fail(chapter.ref, contractErrors(chapter, contracts))

        var outcome: ChapterOutcome? = null
        // The chapter's book contracts ride in its own batches (decision 1006); their results are split off below.
        val derived = derivedFor(context.plan, chapter.ref)
        // Contracts with `see` are compared in steps after the chapter's own batches (decision 1010).
        val compared = contracts.contracts.filter { Requirements.isCompared(it) }
        val quiet = contracts.copy(
            contracts = contracts.contracts.filter { !Requirements.isCompared(it) } + derived,
            warnings = contracts.warnings.filter { it.severity != Severity.INFO },
        )
        val hasDerived = derived.isNotEmpty()
        if (hasDerived) latestParts.remove(chapter.ref.id)
        backend.verifier().verify(chapter, quiet, options).collect { raw ->
            val event = when (raw) {
                is VerificationEvent.Started -> raw.copy(contractCount = raw.contractCount + compared.size, bookContracts = derived.size)
                is VerificationEvent.ContractVerified -> raw.copy(total = raw.total + compared.size)
                is VerificationEvent.Completed -> {
                    val own = ownPart(raw.report, hasDerived)
                    if (compared.isEmpty()) {
                        raw.copy(report = own)
                    } else {
                        val (results, failure) = compareChapter(chapter, compared, context, options, emit)
                        val total = own.results.size + results.size
                        results.forEachIndexed { i, r -> emit(VerificationEvent.ContractVerified(chapter.ref, r, own.results.size + i + 1, total)) }
                        val all = own.results + results
                        val report = own.copy(results = all, summary = VerificationSummary.fromResults(all))
                        if (failure != null) VerificationEvent.Failed(chapter.ref, failure, report) else raw.copy(report = report)
                    }
                }
                is VerificationEvent.Failed -> raw.copy(partialReport = raw.partialReport?.let { ownPart(it, hasDerived) })
                else -> raw
            }
            emit(event)
            if (event is VerificationEvent.Started && notices.isNotEmpty()) {
                notices.forEach { emit(VerificationEvent.Warning(event.chapter, it)) }
                notices.clear()
            }
            when (event) {
                is VerificationEvent.Completed -> outcome = ChapterOutcome.Completed(event.report)
                is VerificationEvent.Failed -> outcome = ChapterOutcome.Failed(event)
                else -> Unit
            }
        }
        outcome
    }

    private fun contractErrors(chapter: ManuscriptChapter, contracts: ContractSet): ConfigException {
        val errors = contracts.warnings.filter { it.severity == Severity.ERROR }
        val first = errors.first()
        return ConfigException(
            "The contracts for ${chapter.ref.displayName} have ${errors.size} error${if (errors.size == 1) "" else "s"}, " +
                "so it was not verified:\n" + errors.joinToString("\n") { "  " + it.render() },
            first.file,
            first.line,
        )
    }

    /** What a watch remembers between runs. */
    private class WatchRunState(val selection: Set<String>?, val notices: MutableList<String>) {
        var runs = 0
        val latest = HashMap<String, ChapterVerificationReport>()
    }

    private suspend fun watchRun(
        state: WatchRunState,
        affected: AffectedChapters,
        changes: FileChanges?,
        options: VerifyOptions,
        emit: suspend (WatchEvent) -> Unit,
    ) {
        val chapters = try {
            chapters()
        } catch (e: ArbiterException) {
            emit(WatchEvent.Problem(e))
            return
        }
        val ids = chapters.mapTo(HashSet()) { it.id }
        state.latest.keys.retainAll(ids)
        val context = runContext(chapters)
        val affectedIds = affected.select(chapters).mapTo(HashSet()) { it.id }
        // A chapter whose `see` contracts refer to a changed chapter is checked again too (decision 1010).
        val dependents = if (affectedIds.size < chapters.size) seeDependents(chapters, affectedIds, context) else emptySet()
        val toVerify = chapters.filter { (it.id in affectedIds || it.id in dependents) && (state.selection == null || it.id in state.selection) }
        if (toVerify.isEmpty()) return

        val run = ++state.runs
        emit(WatchEvent.RunStarted(run, toVerify, changes?.paths.orEmpty(), changes?.requiresRescan ?: true))
        val reports = mutableListOf<ChapterVerificationReport>()
        val failures = mutableListOf<VerificationEvent.Failed>()
        val statusChanges = mutableListOf<StatusChange>()
        var skipped = emptyList<ChapterRef>()
        for ((index, ref) in toVerify.withIndex()) {
            when (val outcome = runChapter(ref, options, false, state.notices, context) { emit(WatchEvent.Verification(run, it)) }) {
                is ChapterOutcome.Completed -> {
                    val report = outcome.report
                    reports += report
                    statusChanges += StatusChange.between(state.latest[report.chapter.id], report)
                    state.latest[report.chapter.id] = report
                }
                is ChapterOutcome.Failed -> {
                    failures += outcome.event
                    if (outcome.event.error.isBackendUnavailable) {
                        skipped = toVerify.drop(index + 1)
                        break
                    }
                }
                null -> Unit
            }
        }
        if (skipped.isEmpty()) {
            try {
                compareAcross(context, toVerify.mapTo(HashSet()) { it.id }, options, toVerify.last()) { emit(WatchEvent.Verification(run, it)) }
            } catch (e: ArbiterException) {
                emit(WatchEvent.Problem(e))
            }
        }
        val book = try {
            book(final = false, chapterIds = state.selection?.toList(), options = options)
        } catch (e: ArbiterException) {
            null
        }
        emit(WatchEvent.RunFinished(run, reports, failures, skipped, statusChanges, book))
    }

    companion object {
        /**
         * Opens [project]: builds its manuscript source ([ManuscriptSources.create] with `source` and `ingest`),
         * its contract source ([ContractSources.create] with `contracts`, the legacy contracts file and `source`),
         * its cache store (a [JsonDirectoryCacheStore] in [Project.cacheDir], none when caching is off) and, on
         * first use, its LLM client ([llmFactory] with `llm`) and a [DefaultChapterVerifier] using the
         * [TypographicNormalizer] and [TolerantQuoteLocator]. Does no I/O.
         *
         * @param defaultOptions options for runs that give none; the project's `toVerifyOptions()` by default.
         * @param llmFactory creates the LLM client; [LlmClients.create] by default (tests pass a fake).
         * @param ioDispatcher where blocking file I/O runs.
         * @throws ConfigException if the source, ingest or contracts configuration is unusable.
         */
        fun open(
            project: Project,
            defaultOptions: VerifyOptions = project.config.toVerifyOptions(),
            llmFactory: (LlmConfig) -> LlmClient = LlmClients::create,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        ): Arbiter {
            val config = project.config
            val manuscript = ManuscriptSources.create(config.source, config.ingest, project.dir)
            val contracts = ContractSources.create(
                config.contracts,
                project.dir,
                legacyFile = project.legacyContractsFile,
                source = config.source,
            )
            val cache = project.cacheDir?.let { JsonDirectoryCacheStore(it, ioDispatcher) }
            val backend = LlmHandle.lazy {
                val llm = llmFactory(config.llm)
                val normalizer = TypographicNormalizer()
                llm to DefaultChapterVerifier(llm, cache, normalizer, TolerantQuoteLocator(normalizer))
            }
            return Arbiter(project, manuscript, contracts, backend, cache, defaultOptions, ioDispatcher)
        }
    }
}
