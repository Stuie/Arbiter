package ie.stu.arbiter.cli.output

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.book.BookReport
import ie.stu.arbiter.cli.ExitCodes
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.isBackendUnavailable
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationSummary
import ie.stu.arbiter.project.FailOn
import ie.stu.arbiter.verifier.VerificationEvent

/** Output formats for reports and listings. */
enum class OutputFormat { TEXT, JSON }

/**
 * How one chapter of a run ended.
 *
 * @property chapter the chapter.
 * @property report its report: complete when [error] is null, else the results finished before the failure (or
 *   null when there were none).
 * @property error why the chapter was not (fully) verified, or null when it completed.
 * @property placeholders placeholder marks still in the chapter (Neo), or null when unknown.
 */
data class ChapterOutcome(
    val chapter: ChapterRef,
    val report: ChapterVerificationReport?,
    val error: ArbiterException? = null,
    val placeholders: Int? = null,
) {
    /** True when the chapter was verified completely. */
    val complete: Boolean get() = error == null && report != null
}

/**
 * Everything a `verify` run produced, in reading order, and the exit code it implies (finding F15, decision 0009).
 *
 * @property outcomes one per chapter that started or failed.
 * @property lint contract problems not tied to one chapter (shown at WARNING and ERROR; INFO only when asked).
 * @property failOn the threshold for exit code 1.
 * @property countLintErrors whether lint ERRORs make the exit code 2 (false with `--allow-contract-errors`).
 * @property project a description of the project.
 * @property book the book section (decision 1000), or null when there are no book files and the run is not final.
 * @property final `--final` (decision 1005): skipped contracts count as not found for [failOn], and the book's
 *   minimums and finishing checks are requirements.
 */
data class VerifyRun(
    val outcomes: List<ChapterOutcome>,
    val lint: List<ContractWarning> = emptyList(),
    val failOn: FailOn = FailOn.PROBLEMS,
    val countLintErrors: Boolean = true,
    val project: String? = null,
    val book: BookReport? = null,
    val final: Boolean = false,
) {
    /** Every result of every (possibly partial) report. */
    val results: List<VerificationResult> get() = outcomes.flatMap { it.report?.results.orEmpty() }

    /** Counts over [results]. */
    val summary: VerificationSummary get() = VerificationSummary.fromResults(results)

    /** Chapters that did not complete. */
    val failures: List<ChapterOutcome> get() = outcomes.filter { it.error != null }

    /** True when a result with [status] reaches [failOn]; with [final], SKIPPED counts as NOT_FOUND. */
    fun triggers(status: VerificationStatus): Boolean =
        failOn.isTriggeredBy(if (final && status == VerificationStatus.SKIPPED) VerificationStatus.NOT_FOUND else status)

    /**
     * The exit code: 3 when the backend became unavailable, 2 when a chapter could not be verified (unreadable
     * chapter, contract errors) or a contract file has errors, 1 when a chapter or book result reaches [failOn]
     * (see [triggers]), else 0.
     */
    val exitCode: Int
        get() {
            val errors = outcomes.mapNotNull { it.error }
            return when {
                errors.any { it.isBackendUnavailable } -> ExitCodes.BACKEND
                errors.isNotEmpty() -> ExitCodes.INPUT
                countLintErrors && lint.any { it.severity == ie.stu.arbiter.contracts.Severity.ERROR } -> ExitCodes.INPUT
                results.any { triggers(it.status) } -> ExitCodes.PROBLEMS
                book?.results.orEmpty().any { triggers(it.status) } -> ExitCodes.PROBLEMS
                else -> ExitCodes.OK
            }
        }
}

/** Collects the terminal events of a verification flow into [ChapterOutcome]s, in the order they arrive. */
class OutcomeCollector {
    private val outcomes = LinkedHashMap<String, ChapterOutcome>()

    /** Records [event] if it ends a chapter. */
    fun on(event: VerificationEvent) {
        when (event) {
            is VerificationEvent.Completed -> outcomes[event.chapter.id] = ChapterOutcome(event.chapter, event.report)
            is VerificationEvent.Failed -> outcomes[event.chapter.id] = ChapterOutcome(event.chapter, event.partialReport, event.error)
            else -> Unit
        }
    }

    /** The outcomes so far, with [placeholders] (by chapter id) filled in. */
    fun outcomes(placeholders: Map<String, Int> = emptyMap()): List<ChapterOutcome> =
        outcomes.values.map { it.copy(placeholders = placeholders[it.chapter.id] ?: it.placeholders) }

    /** The chapters seen so far. */
    val chapters: List<ChapterRef> get() = outcomes.values.map { it.chapter }
}
