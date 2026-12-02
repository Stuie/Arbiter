package ie.stu.arbiter.eval

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.isBackendUnavailable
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

    /** Repetition [run] of [repeat] of [case] is starting on [chapter] with [contracts] contracts. */
    data class RunStarted(
        val case: String,
        val run: Int,
        val repeat: Int,
        val chapter: ChapterRef,
        val contracts: Int,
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
 * (plan §4 EVL, §7; decisions 0700–0706).
 *
 * The runner works with any verifier and any LLM client behind it; it never calls a model itself.
 *
 * @param verifier verifies each case's chapter.
 * @param sources builds each case's manuscript and contract sources; [CaseSourceFactory.PROJECT] by default.
 * @param timeSource measures the wall-clock time of the run (injectable for tests).
 */
class EvalRunner(
    private val verifier: ChapterVerifier,
    private val sources: CaseSourceFactory = CaseSourceFactory.PROJECT,
    private val timeSource: TimeSource = TimeSource.Monotonic,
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
        data class Failed(val message: String) : Prepared
    }

    private suspend fun prepare(case: EvalCase): Prepared = try {
        withContext(Dispatchers.IO) {
            val caseSources = sources.create(case)
            val ref = ChapterSelector.select(caseSources.manuscript.chapters(), case.manifest.chapter, case.name)
            val chapter = caseSources.manuscript.load(ref.id)
            Prepared.Ready(chapter, caseSources.contracts.contractsFor(chapter))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: ArbiterException) {
        Prepared.Failed(e.message ?: e::class.simpleName ?: "error")
    } catch (e: Exception) {
        Prepared.Failed("internal error: ${e::class.simpleName}: ${e.message}")
    }
}
