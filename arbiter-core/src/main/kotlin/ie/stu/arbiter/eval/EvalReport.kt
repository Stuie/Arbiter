package ie.stu.arbiter.eval

import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.VerificationStatus
import kotlinx.serialization.Serializable

/**
 * The result of an eval run over one or more cases (decision 0702). Rendered by [EvalReportFormat] as text or
 * JSON; this class is the JSON schema.
 *
 * Scoring unit: a **trial** is one expected verdict in one repetition of one case. It passes when the actual
 * status is in the acceptable set, fails when it is not (an `ERROR` result always fails), and is missing when
 * there is no result for that contract (the contract set has no such path, the run stopped early, or the case
 * could not be loaded). Pass rates are `passed / trials`, so missing trials count against them.
 *
 * @property schemaVersion version of this report format.
 * @property corpus description of the corpus that was run (usually its directory), if known.
 * @property backend the LLM backend(s) seen in the chapter reports, comma-separated; null if no case ran.
 * @property model the model(s) seen in the chapter reports, comma-separated; null if no case ran.
 * @property promptVersions the verifier prompt versions seen in the chapter reports.
 * @property repeat how many times each case was run.
 * @property aborted why the run stopped early (backend unavailable), or null if every case was attempted.
 * @property overall metrics over every trial.
 * @property byCategory metrics per contract category key (`must_occur`, `outline`, ...), in category order.
 * @property byTag metrics per expected-verdict tag (`opening`, `trap`, ...), alphabetical.
 * @property confusion preferred expected status against actual status, over every trial.
 * @property errors `ERROR` results across all runs (scored or not).
 * @property evidence how many evidence quotes the verifier could locate in the text.
 * @property timing time spent.
 * @property tokens LLM usage.
 * @property agreement status agreement between repetitions; null when [repeat] is 1.
 * @property cases one report per case, in run order.
 * @property warnings corpus problems (expected paths without a contract, contracts without an expectation,
 *   contract-file errors) and chapter/contract warnings, prefixed with the case name.
 */
@Serializable
data class EvalReport(
    val schemaVersion: Int = SCHEMA_VERSION,
    val corpus: String? = null,
    val backend: String? = null,
    val model: String? = null,
    val promptVersions: List<String> = emptyList(),
    val repeat: Int,
    val aborted: String? = null,
    val overall: Metrics,
    val byCategory: Map<String, Metrics>,
    val byTag: Map<String, Metrics>,
    val confusion: ConfusionMatrix,
    val errors: Int,
    val evidence: EvidenceStats,
    val timing: TimingStats,
    val tokens: TokenStats,
    val agreement: AgreementStats? = null,
    val cases: List<CaseReport>,
    val warnings: List<String> = emptyList(),
) {
    /** Every trial of every run of every case. */
    val allTrials: List<Trial> get() = cases.flatMap { c -> c.runs.flatMap { it.trials } }

    companion object {
        /** Current [schemaVersion]. */
        const val SCHEMA_VERSION: Int = 1
    }
}

/**
 * Pass/fail counts over a set of trials.
 *
 * @property trials all trials counted (`passed + failed + missing`).
 * @property passed trials whose actual status was acceptable.
 * @property failed trials with an unacceptable status (including `ERROR`).
 * @property missing trials with no result.
 * @property passRate `passed / trials`, or null when there are no trials.
 */
@Serializable
data class Metrics(
    val trials: Int,
    val passed: Int,
    val failed: Int,
    val missing: Int,
    val passRate: Double?,
) {
    init {
        require(trials == passed + failed + missing) { "trials ($trials) != passed + failed + missing" }
    }

    /** These counts plus [other]'s. */
    operator fun plus(other: Metrics): Metrics = of(passed + other.passed, failed + other.failed, missing + other.missing)

    companion object {
        /** No trials. */
        val EMPTY: Metrics = of(0, 0, 0)

        /** Metrics with the given counts and the derived total and rate. */
        fun of(passed: Int, failed: Int, missing: Int): Metrics {
            val trials = passed + failed + missing
            return Metrics(trials, passed, failed, missing, if (trials == 0) null else passed.toDouble() / trials)
        }

        /** Metrics over [trials]. */
        fun of(trials: Iterable<Trial>): Metrics {
            var passed = 0
            var failed = 0
            var missing = 0
            for (t in trials) when (t.outcome) {
                TrialOutcome.PASS -> passed++
                TrialOutcome.FAIL -> failed++
                TrialOutcome.MISSING -> missing++
            }
            return of(passed, failed, missing)
        }
    }
}

/** The outcome of one [Trial]. */
@Serializable
enum class TrialOutcome {
    /** The actual status is acceptable. */
    PASS,

    /** The actual status is not acceptable (including `ERROR`). */
    FAIL,

    /** There is no result for the contract. */
    MISSING,
}

/**
 * One expected verdict checked in one run.
 *
 * @property path the contract path.
 * @property category the contract's category key (from the contract, else inferred from the path).
 * @property tags the expected verdict's tags.
 * @property description the contract's description, when the contract was found.
 * @property acceptable the acceptable statuses (the first is preferred).
 * @property actual the verifier's status, or null when missing.
 * @property outcome pass, fail or missing.
 * @property confidence the verifier's confidence, when there is a result.
 * @property evidenceQuotes how many evidence quotes the result carries.
 * @property evidenceVerified how many of them were located in the chapter text.
 * @property note the result's note, if any.
 * @property error the result's error message, for `ERROR` results.
 * @property missingReason why there is no result, for missing trials.
 */
@Serializable
data class Trial(
    val path: String,
    val category: String,
    val tags: List<String> = emptyList(),
    val description: String? = null,
    val acceptable: List<VerificationStatus>,
    val actual: VerificationStatus? = null,
    val outcome: TrialOutcome,
    val confidence: Confidence? = null,
    val evidenceQuotes: Int = 0,
    val evidenceVerified: Int = 0,
    val note: String? = null,
    val error: String? = null,
    val missingReason: String? = null,
)

/**
 * One case's results.
 *
 * @property name the case name.
 * @property title the case title from `case.yaml`.
 * @property tags the case tags from `case.yaml`.
 * @property chapter the chapter that was verified, or null if the case could not be loaded.
 * @property source the manuscript source description.
 * @property contractSources where the contracts came from.
 * @property contracts how many contracts the chapter's contract set has.
 * @property error why the case could not be loaded or run at all, or null.
 * @property metrics metrics over the case's trials in every run.
 * @property runs one entry per repetition, in order.
 * @property unscored contract paths in the set that `expected.yaml` does not mention (not scored).
 * @property unmatched expected paths with no contract in the set (always missing).
 * @property agreement agreement between this case's repetitions; null when run once.
 * @property warnings the chapter's ingest warnings and the contract set's warnings.
 */
@Serializable
data class CaseReport(
    val name: String,
    val title: String? = null,
    val tags: List<String> = emptyList(),
    val chapter: ChapterRef? = null,
    val source: String? = null,
    val contractSources: List<String> = emptyList(),
    val contracts: Int = 0,
    val error: String? = null,
    val metrics: Metrics,
    val runs: List<RunReport>,
    val unscored: List<String> = emptyList(),
    val unmatched: List<String> = emptyList(),
    val agreement: AgreementStats? = null,
    val warnings: List<String> = emptyList(),
)

/**
 * One repetition of one case.
 *
 * @property run 1-based repetition number.
 * @property error why the run did not complete (backend failure, eval aborted, case not loaded), or null.
 * @property metrics metrics over this run's trials.
 * @property durationMs the verifier's reported duration, when it produced a report.
 * @property llmCalls LLM calls made.
 * @property cacheHits results reused from the verifier's cache.
 * @property promptTokens prompt tokens reported, if any.
 * @property outputTokens output tokens reported, if any.
 * @property trials one per expected verdict, in `expected.yaml` order.
 * @property report the verifier's full chapter report (complete or partial), when kept.
 */
@Serializable
data class RunReport(
    val run: Int,
    val error: String? = null,
    val metrics: Metrics,
    val durationMs: Long? = null,
    val llmCalls: Int = 0,
    val cacheHits: Int = 0,
    val promptTokens: Long? = null,
    val outputTokens: Long? = null,
    val trials: List<Trial>,
    val report: ChapterVerificationReport? = null,
)

/**
 * Counts of (preferred expected status, actual status) pairs.
 *
 * @property rows expected statuses: `satisfied`, `partial`, `not_found`, `violated`.
 * @property columns actual statuses: the rows plus `error` and `missing`.
 * @property counts `counts[row][column]`.
 */
@Serializable
data class ConfusionMatrix(
    val rows: List<String>,
    val columns: List<String>,
    val counts: List<List<Int>>,
) {
    /** The count for [expected] (a row label) and [actual] (a column label); 0 for unknown labels. */
    fun count(expected: String, actual: String): Int {
        val r = rows.indexOf(expected)
        val c = columns.indexOf(actual)
        return if (r < 0 || c < 0) 0 else counts[r][c]
    }

    /** Sum of all cells. */
    val total: Int get() = counts.sumOf { it.sum() }

    companion object {
        /** Label of the column for trials without a result. */
        const val MISSING: String = "missing"

        /** The label used for [status] in rows and columns. */
        fun label(status: VerificationStatus): String = status.name.lowercase()
    }
}

/**
 * How well the verifier's evidence quotes match the chapter text.
 *
 * @property quotes evidence quotes over all results of all runs.
 * @property verifiedQuotes quotes the verifier located in the text.
 * @property quoteVerifiedRate `verifiedQuotes / quotes`, or null.
 * @property verdictsNeedingEvidence results that should cite the text: `SATISFIED`, `PARTIAL` or `VIOLATED`,
 *   except a `must_not` result of `SATISFIED` (an absent anti-pattern has nothing to quote).
 * @property verdictsWithVerifiedEvidence those of them with at least one located quote.
 * @property verdictVerifiedRate `verdictsWithVerifiedEvidence / verdictsNeedingEvidence`, or null.
 */
@Serializable
data class EvidenceStats(
    val quotes: Int,
    val verifiedQuotes: Int,
    val quoteVerifiedRate: Double?,
    val verdictsNeedingEvidence: Int,
    val verdictsWithVerifiedEvidence: Int,
    val verdictVerifiedRate: Double?,
)

/**
 * Time spent.
 *
 * @property wallMs wall-clock time of the whole eval, loading included.
 * @property verifyMs sum of the verifier's reported run durations.
 * @property results results produced (all contracts, all runs).
 * @property meanPerContractMs `verifyMs / results`, or null.
 */
@Serializable
data class TimingStats(
    val wallMs: Long,
    val verifyMs: Long,
    val results: Int,
    val meanPerContractMs: Double?,
)

/**
 * LLM usage.
 *
 * @property llmCalls LLM calls made, retries included.
 * @property cacheHits results reused from the verifier's cache (normally 0: evals run without the cache).
 * @property promptTokens prompt tokens reported by the backend, or null if none were reported.
 * @property outputTokens output tokens reported by the backend, or null if none were reported.
 */
@Serializable
data class TokenStats(
    val llmCalls: Int,
    val cacheHits: Int,
    val promptTokens: Long?,
    val outputTokens: Long?,
)

/**
 * Agreement between repetitions (nondeterminism), over contracts that have a result in every repetition.
 *
 * @property runs repetitions compared.
 * @property contracts contracts compared.
 * @property unanimous contracts whose status was the same in every repetition.
 * @property rate `unanimous / contracts`, or null.
 * @property disagreements the contracts that were not unanimous, with their status in each repetition.
 */
@Serializable
data class AgreementStats(
    val runs: Int,
    val contracts: Int,
    val unanimous: Int,
    val rate: Double?,
    val disagreements: List<Disagreement> = emptyList(),
)

/**
 * A contract whose status differed between repetitions.
 *
 * @property case the case name.
 * @property path the contract path.
 * @property statuses the status in each repetition, in order.
 */
@Serializable
data class Disagreement(
    val case: String,
    val path: String,
    val statuses: List<VerificationStatus>,
)
