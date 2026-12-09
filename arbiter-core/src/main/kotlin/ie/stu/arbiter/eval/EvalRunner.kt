package ie.stu.arbiter.eval

import ie.stu.arbiter.Arbiter
import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.ChapterSelectors
import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.book.BookReport
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.isBackendUnavailable
import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.llm.LlmHealth
import ie.stu.arbiter.llm.LlmRequest
import ie.stu.arbiter.llm.LlmResponse
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.verifier.ChapterVerifier
import ie.stu.arbiter.verifier.VerificationEvent
import ie.stu.arbiter.verifier.VerifyOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.TimeSource

/**
 * Options for an eval run.
 *
 * @property repeat how many times each case is verified (>= 1). With 2 or more the report measures agreement
 *   between repetitions (nondeterminism).
 * @property verifyOptions options passed to the verifier for every run. The default disables the cache, so
 *   every repetition asks the model: an eval measures the model and prompt, not the cache.
 * @property stopOnBackendFailure when the backend becomes unavailable (connection, auth, missing model), stop
 *   the whole eval instead of failing every remaining case the same way. Remaining trials are missing.
 * @property includeRawReports keep each run's full [ChapterVerificationReport] (evidence, spans, notes) in
 *   the [EvalReport]; the JSON gets larger but can be analysed afterwards.
 */
data class EvalOptions(
    val repeat: Int = 1,
    val verifyOptions: VerifyOptions = VerifyOptions(useCache = false),
    val stopOnBackendFailure: Boolean = true,
    val includeRawReports: Boolean = true,
) {
    init {
        require(repeat >= 1) { "repeat must be >= 1 but was $repeat" }
    }
}

/** Progress of an eval run (for the CLI now and a GUI later). See [EvalRunner.run] for the order. */
sealed interface EvalEvent {
    /** The run started with [cases] (names, in run order), each to be verified [repeat] times. */
    data class Started(val cases: List<String>, val repeat: Int) : EvalEvent

    /** A case could not be loaded (its sources, chapter or contracts); it will not run. */
    data class CaseFailed(val case: String, val message: String) : EvalEvent

    /**
     * Repetition [run] of [repeat] of [case] is starting on [chapter] with [contracts] contracts. For a book case
     * [chapter] is null and [chapters] lists every chapter; [contracts] then counts the chapters' contracts and the
     * book files' contracts and targets.
     */
    data class RunStarted(
        val case: String,
        val run: Int,
        val repeat: Int,
        val chapter: ChapterRef?,
        val contracts: Int,
        val chapters: List<ChapterRef> = listOfNotNull(chapter),
    ) : EvalEvent

    /** A verifier event of repetition [run] of [case], passed through unchanged. */
    data class Verification(val case: String, val run: Int, val event: VerificationEvent) : EvalEvent

    /** Repetition [run] of [case] finished, scored as [metrics]; [error] is set when it did not complete. */
    data class RunFinished(val case: String, val run: Int, val metrics: Metrics, val error: String?) : EvalEvent

    /** Terminal: the run is over (completed or aborted); [report] has everything. */
    data class Completed(val report: EvalReport) : EvalEvent
}

/**
 * Runs eval cases through a [ChapterVerifier] and scores the results against the cases' expected verdicts
 * (plan §4 EVL, §7; decisions 0700–0707).
 *
 * The runner works with any verifier and any LLM client behind it; it never calls a model itself.
 *
 * A **book case** ([CaseManifest.book], decision 0707) runs through an [Arbiter] facade over the case's sources, as
 * `arbiter verify` does in the case folder: every chapter with its share of the book contracts, the comparisons in
 * steps, then the Book section. The comparisons call [llm] directly; their calls are counted here, since no chapter
 * report includes them.
 *
 * @param verifier verifies each case's chapter, and each chapter of a book case.
 * @param sources builds each case's manuscript and contract sources; [CaseSourceFactory.PROJECT] by default.
 * @param timeSource measures the wall-clock time of the run (injectable for tests).
 * @param llm the client the comparison steps of book cases use (the one behind [verifier]); without it, a book case
 *   cannot be loaded.
 */
class EvalRunner(
    private val verifier: ChapterVerifier,
    private val sources: CaseSourceFactory = CaseSourceFactory.PROJECT,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val llm: LlmClient? = null,
) {

    /**
     * Runs [cases] and reports progress. The flow is cold: each collection is a new eval run.
     *
     * Order of events:
     * 1. [EvalEvent.Started];
     * 2. a [EvalEvent.CaseFailed] for each case that cannot be loaded. All cases are loaded (on
     *    `Dispatchers.IO`) before any verification, so loading problems show up before any model time is spent;
     * 3. for each loaded case, for each repetition: [EvalEvent.RunStarted], the verifier's events wrapped in
     *    [EvalEvent.Verification], then [EvalEvent.RunFinished];
     * 4. exactly one [EvalEvent.Completed] with the report.
     *
     * A case that fails to load, or whose run ends in `VerificationEvent.Failed` (or whose verifier throws instead
     * of emitting it), is reported and the eval goes on; with [EvalOptions.stopOnBackendFailure], a
     * backend-unavailable failure ends the eval early
     * ([EvalReport.aborted]). Loading failures of any kind (including unexpected exceptions from a source) are
     * recorded as case errors, so one broken case never loses the others' results. Cancellation propagates.
     *
     * @param corpus a description of where the cases came from, copied into [EvalReport.corpus].
     */
    fun run(cases: List<EvalCase>, options: EvalOptions = EvalOptions(), corpus: String? = null): Flow<EvalEvent> =
        flow {
            val start = timeSource.markNow()
            emit(EvalEvent.Started(cases.map { it.name }, options.repeat))

            val prepared = cases.map { case ->
                val result = prepare(case)
                if (result is Prepared.Failed) emit(EvalEvent.CaseFailed(case.name, result.message))
                case to result
            }

            val outcomes = mutableListOf<CaseOutcome>()
            var aborted: String? = null
            for ((case, prep) in prepared) {
                if (prep is Prepared.Failed) {
                    outcomes += CaseOutcome(
                        case, chapter = null, source = null, contracts = null,
                        runs = (1..options.repeat).map { RunOutcome(it, null, prep.message) },
                        error = prep.message,
                    )
                    continue
                }
                if (prep is Prepared.Book) {
                    val runs = mutableListOf<RunOutcome>()
                    for (run in 1..options.repeat) {
                        if (aborted != null) {
                            runs += RunOutcome(run, null, "not run: $aborted")
                            continue
                        }
                        emit(EvalEvent.RunStarted(case.name, run, options.repeat, null, prep.contracts, prep.chapters))
                        val (outcome, backendFailure) = runBook(case, prep, run, options) { emit(it) }
                        runs += outcome
                        val trials = EvalScoring.trials(case, null, outcome, scopes = prep.scopes)
                        emit(EvalEvent.RunFinished(case.name, run, Metrics.of(trials), outcome.error))
                        if (options.stopOnBackendFailure && backendFailure != null) {
                            aborted = "the LLM backend became unavailable during ${case.name} run $run: ${backendFailure.message}"
                        }
                    }
                    val runWarnings = runs.flatMap { r ->
                        r.reports.flatMap { report -> report.warnings.map { "${report.chapter.order}. ${report.chapter.displayName}: $it" } }
                            .filter { it !in prep.warnings }.distinct().map { "run ${r.run}: $it" } +
                            r.book?.book?.warnings.orEmpty().map { "run ${r.run}: Book: $it" }
                    }
                    outcomes += CaseOutcome(
                        case, chapter = null, source = prep.sources.manuscript.description, contracts = null, runs = runs,
                        warnings = prep.warnings + runWarnings, chapters = prep.chapters, scopes = prep.scopes,
                    )
                    continue
                }
                prep as Prepared.Ready
                val runs = mutableListOf<RunOutcome>()
                for (run in 1..options.repeat) {
                    if (aborted != null) {
                        runs += RunOutcome(run, null, "not run: $aborted")
                        continue
                    }
                    emit(EvalEvent.RunStarted(case.name, run, options.repeat, prep.chapter.ref, prep.contracts.contracts.size))
                    var report: ChapterVerificationReport? = null
                    var failure: ArbiterException? = null
                    var thrown: Throwable? = null
                    var terminal = false
                    verifier.verify(prep.chapter, prep.contracts, options.verifyOptions)
                        // only the verifier's own exceptions: `catch` never sees the downstream collector's
                        .catch { e ->
                            if (e is CancellationException) throw e
                            if (e is ArbiterException) failure = e else thrown = e
                        }
                        .collect { event ->
                        emit(EvalEvent.Verification(case.name, run, event))
                        when (event) {
                            is VerificationEvent.Completed -> {
                                report = event.report
                                terminal = true
                            }
                            is VerificationEvent.Failed -> {
                                report = event.partialReport
                                failure = event.error
                                terminal = true
                            }
                            else -> Unit
                        }
                    }
                    val error = when {
                        failure != null -> "verification failed: ${failure!!.message ?: failure!!::class.simpleName}"
                        thrown != null -> "the verifier threw ${thrown!!::class.simpleName}: ${thrown!!.message}"
                        !terminal -> "the verifier ended without a result"
                        else -> null
                    }
                    val outcome = RunOutcome(run, report, error)
                    runs += outcome
                    val trials = EvalScoring.trials(case, prep.contracts, outcome)
                    emit(EvalEvent.RunFinished(case.name, run, Metrics.of(trials), error))
                    if (options.stopOnBackendFailure && failure?.isBackendUnavailable == true) {
                        aborted = "the LLM backend became unavailable during ${case.name} run $run: ${failure!!.message}"
                    }
                }
                val loadWarnings = prep.chapter.warnings + prep.contracts.warnings.map { it.render() }
                // Warnings raised while verifying (a cut-off reply asked for again, a batch split into single
                // calls) are listed per run, so retries show in the eval report.
                val runWarnings = runs.flatMap { r ->
                    r.report?.warnings.orEmpty().filter { it !in loadWarnings }.map { "run ${r.run}: $it" }
                }
                outcomes += CaseOutcome(
                    case, prep.chapter.ref, prep.chapter.sourceDescription, prep.contracts, runs,
                    warnings = loadWarnings + runWarnings,
                )
            }

            val report = EvalScoring.report(
                outcomes = outcomes,
                repeat = options.repeat,
                wallMs = start.elapsedNow().inWholeMilliseconds,
                corpus = corpus,
                aborted = aborted,
                includeRawReports = options.includeRawReports,
            )
            emit(EvalEvent.Completed(report))
        }

    /** Runs [cases] to completion and returns the report (convenience over [run]). */
    suspend fun runToReport(cases: List<EvalCase>, options: EvalOptions = EvalOptions(), corpus: String? = null): EvalReport =
        run(cases, options, corpus).filterIsInstance<EvalEvent.Completed>().last().report

    private sealed interface Prepared {
        data class Ready(val chapter: ManuscriptChapter, val contracts: ContractSet) : Prepared

        /**
         * A book case ready to run: its sources, chapters, the chapter each scope of `expected.yaml` names, how many
         * contracts and targets it has, and the warnings found while reading them.
         */
        data class Book(
            val sources: CaseSources,
            val chapters: List<ChapterRef>,
            val scopes: Map<String, ChapterRef>,
            val contracts: Int,
            val warnings: List<String>,
        ) : Prepared

        data class Failed(val message: String) : Prepared
    }

    private suspend fun prepare(case: EvalCase): Prepared = try {
        if (case.manifest.book) prepareBook(case) else prepareChapter(case)
    } catch (e: CancellationException) {
        throw e
    } catch (e: ArbiterException) {
        Prepared.Failed(e.message ?: e::class.simpleName ?: "error")
    } catch (e: Exception) {
        Prepared.Failed("internal error: ${e::class.simpleName}: ${e.message}")
    }

    private suspend fun prepareChapter(case: EvalCase): Prepared =
        withContext(Dispatchers.IO) {
            val caseSources = sources.create(case)
            val ref = ChapterSelector.select(caseSources.manuscript.chapters(), case.manifest.chapter, case.name)
            val chapter = caseSources.manuscript.load(ref.id)
            Prepared.Ready(chapter, caseSources.contracts.contractsFor(chapter))
        }

    private suspend fun prepareBook(case: EvalCase): Prepared {
        if (llm == null) {
            return Prepared.Failed(
                "Eval case '${case.name}' is a book case: its comparisons call the model directly, and this eval has no model client for them",
            )
        }
        return withContext(Dispatchers.IO) {
            val caseSources = sources.create(case)
            val chapters = caseSources.manuscript.chapters()
            if (chapters.isEmpty()) throw ConfigException("Eval case '${case.name}': the manuscript has no chapters")
            val scopes = LinkedHashMap<String, ChapterRef>()
            for (scope in case.expected.filter { !it.isBookScope }.mapNotNull { it.scope }.distinct()) {
                scopes[scope] = try {
                    ChapterSelectors.resolve(chapters, scope)
                } catch (e: ConfigException) {
                    throw ConfigException(
                        "Eval case '${case.name}': the scope '$scope' in ${case.manifest.expected}: " +
                            e.message.orEmpty().replaceFirstChar { it.lowercase() },
                        cause = e,
                    )
                }
            }
            var contracts = 0
            val warnings = ArrayList<String>()
            for (ref in chapters) {
                val chapter = caseSources.manuscript.load(ref.id)
                val set = caseSources.contracts.contractsFor(chapter)
                contracts += set.contracts.size
                val label = "${ref.order}. ${ref.displayName}"
                warnings += chapter.warnings.map { "$label: $it" }
                warnings += set.warnings.filter { it.severity != Severity.INFO }.map { "$label: ${it.render()}" }
            }
            val book = caseSources.contracts.book()
            contracts += book.contracts.size + book.targets.size
            warnings += caseSources.contracts.lint(chapters).filter { it.severity != Severity.INFO }.map { it.render() }
            Prepared.Book(caseSources, chapters, scopes, contracts, warnings.distinct())
        }
    }

    /**
     * One run of a book case through a fresh facade: every chapter, the comparisons, then the Book section. Returns the
     * outcome and, when the backend became unavailable, its error.
     */
    private suspend fun runBook(
        case: EvalCase,
        prep: Prepared.Book,
        run: Int,
        options: EvalOptions,
        emit: suspend (EvalEvent) -> Unit,
    ): Pair<RunOutcome, ArbiterException?> {
        val start = timeSource.markNow()
        val counting = CountingLlmClient(checkNotNull(llm))
        val arbiter = Arbiter(prep.sources.manuscript, prep.sources.contracts, counting, verifier, options.verifyOptions)
        val reports = LinkedHashMap<String, ChapterVerificationReport>()
        val failures = ArrayList<String>()
        var backendFailure: ArbiterException? = null
        var thrown: Throwable? = null
        arbiter.verify(chapterIds = null, options = options.verifyOptions)
            .catch { e ->
                if (e is CancellationException) throw e
                thrown = e
                if (e is ArbiterException && e.isBackendUnavailable) backendFailure = e
            }
            .collect { event ->
                emit(EvalEvent.Verification(case.name, run, event))
                when (event) {
                    is VerificationEvent.Completed -> reports[event.chapter.id] = event.report
                    is VerificationEvent.Failed -> {
                        event.partialReport?.let { reports[event.chapter.id] = it }
                        failures += "${event.chapter.order}. ${event.chapter.displayName}: ${event.error.message ?: event.error::class.simpleName}"
                        if (event.error.isBackendUnavailable) backendFailure = event.error
                    }
                    else -> Unit
                }
            }
        var book: BookReport? = null
        if (backendFailure == null && thrown == null) {
            try {
                book = arbiter.book(final = case.manifest.final, options = options.verifyOptions)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ArbiterException) {
                failures += "the Book section: ${e.message ?: e::class.simpleName}"
            }
        }
        val order = prep.chapters.map { it.id }
        val error = when {
            thrown != null -> if (thrown is ArbiterException) {
                "verification failed: ${thrown!!.message ?: thrown!!::class.simpleName}"
            } else {
                "the verifier threw ${thrown!!::class.simpleName}: ${thrown!!.message}"
            }
            failures.isNotEmpty() -> "verification failed in ${failures.joinToString("; ")}"
            else -> null
        }
        val outcome = RunOutcome(
            run = run,
            report = null,
            error = error,
            book = BookRun(
                reports = reports.values.sortedBy { order.indexOf(it.chapter.id) },
                book = book,
                derived = arbiter.latestDerived(),
                across = arbiter.latestAcrossResults(),
                durationMs = start.elapsedNow().inWholeMilliseconds,
                stepCalls = counting.calls.get(),
                stepPromptTokens = counting.promptTokens.get().takeIf { counting.reportedPrompt },
                stepOutputTokens = counting.outputTokens.get().takeIf { counting.reportedOutput },
            ),
        )
        return outcome to backendFailure
    }
}

/**
 * Counts the calls made through [delegate] and the tokens they report. A book case's comparison steps call the
 * facade's client directly, so their cost is counted here (decision 0707).
 */
internal class CountingLlmClient(private val delegate: LlmClient) : LlmClient {
    val calls = AtomicInteger()
    val promptTokens = AtomicLong()
    val outputTokens = AtomicLong()

    @Volatile var reportedPrompt = false
        private set

    @Volatile var reportedOutput = false
        private set

    override val descriptor get() = delegate.descriptor

    override suspend fun complete(request: LlmRequest): LlmResponse {
        calls.incrementAndGet()
        val response = delegate.complete(request)
        response.promptTokens?.let { promptTokens.addAndGet(it.toLong()); reportedPrompt = true }
        response.outputTokens?.let { outputTokens.addAndGet(it.toLong()); reportedOutput = true }
        return response
    }

    override suspend fun health(): LlmHealth = delegate.health()

    /** The client belongs to the caller: closing the counter leaves it open. */
    override suspend fun close() = Unit
}
