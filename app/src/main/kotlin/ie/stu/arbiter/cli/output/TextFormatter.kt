package ie.stu.arbiter.cli.output

import ie.stu.arbiter.isBackendUnavailable
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.RunStats
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationSummary

/**
 * Renders verification reports as text for people (plan §4 CLI, decision 0851):
 * - one block per contract, worst first: a marker, the path, the status and confidence, the requirement itself,
 *   every evidence quote marked as found in the text or not, the model's note, and the error for ERROR results;
 * - `(cached)` on results reused from the cache, and with [showTimings] each result's time plus a line of run
 *   statistics;
 * - the report's warnings, a reminder when placeholders are left in the chapter, and the summary.
 *
 * @param showTimings show durations and the run's model usage.
 * @param problemsOnly leave out satisfied results.
 */
class TextFormatter(
    private val showTimings: Boolean = false,
    private val problemsOnly: Boolean = false,
) {
    /**
     * One chapter's report.
     *
     * @param placeholders placeholder marks left in the chapter (Neo); a reminder is printed when above zero.
     * @param incomplete why the report is incomplete, when verification stopped part-way.
     */
    fun format(report: ChapterVerificationReport, placeholders: Int? = null, incomplete: String? = null): String = buildString {
        appendLine("Chapter:   ${Words.chapter(report.chapter)}")
        appendLine("Source:    ${report.source}")
        appendLine("Contracts: ${report.contractSources.joinToString(", ").ifEmpty { "(none)" }}")
        if (incomplete != null) appendLine("INCOMPLETE: $incomplete")
        appendLine()

        val shown = report.results
            .filter { !problemsOnly || it.status.isProblem }
            .sortedByDescending { it.status.severity }
        when {
            report.results.isEmpty() -> appendLine("No contracts for this chapter.")
            shown.isEmpty() -> appendLine("All ${Words.count(report.results.size, "contract")} satisfied.")
            else -> shown.forEach { append(result(it)) }
        }

        if (report.warnings.isNotEmpty()) {
            appendLine()
            appendLine("Warnings:")
            report.warnings.forEach { appendLine("  - ${it.replace("\n", "\n    ")}") }
        }
        if (placeholders != null && placeholders > 0) {
            appendLine()
            appendLine(placeholderReminder(placeholders))
        }
        appendLine()
        appendLine("Summary: ${Words.summary(report.summary)}")
        if (showTimings) appendLine(stats(report.stats, report.results.size))
    }

    /** Every chapter of [run], then a total when there is more than one chapter or a chapter failed. */
    fun format(run: VerifyRun): String = buildString {
        if (run.outcomes.isEmpty()) {
            appendLine("No chapters were verified.")
            return@buildString
        }
        run.outcomes.forEachIndexed { i, outcome ->
            if (i > 0) appendLine().appendLine("-".repeat(60)).appendLine()
            val error = outcome.error
            val report = outcome.report
            when {
                report != null -> append(format(report, outcome.placeholders, error?.let { incompleteReason(it) }))
                error != null -> {
                    appendLine("Chapter:   ${Words.chapter(outcome.chapter)}")
                    appendLine("NOT VERIFIED: ${error.message.orEmpty().trim()}")
                }
            }
        }
        if (run.outcomes.size > 1 || run.failures.isNotEmpty()) {
            appendLine()
            appendLine("=".repeat(60))
            appendLine(total(run))
        }
    }

    /** `Total: 3 chapters (1 not verified); 40/45 satisfied, …`. */
    fun total(run: VerifyRun): String {
        val notVerified = run.failures.size
        val chapters = Words.count(run.outcomes.size, "chapter") + if (notVerified > 0) " ($notVerified not completely verified)" else ""
        return "Total: $chapters; ${Words.summary(run.summary)}"
    }

    private fun result(r: VerificationResult): String = buildString {
        val extra = when {
            r.fromCache -> " (cached)"
            showTimings && r.durationMs != null -> " (${Words.duration(r.durationMs!!)})"
            else -> ""
        }
        val verdict = if (r.status == ie.stu.arbiter.model.VerificationStatus.ERROR) {
            "error"
        } else {
            "${Words.status(r.status)}, ${r.confidence.name.lowercase()} confidence"
        }
        appendLine("${Words.marker(r.status)} ${r.contract.path}: $verdict$extra")
        val label = if (r.contract.category == ContractCategory.MUST_NOT) "Must not" else "Requirement"
        appendLine("     $label: ${oneLine(r.contract.description)}")
        for (e in r.evidence) {
            if (e.verified) appendLine("     Evidence: ${quoted(oneLine(e.quote))}")
            else appendLine("     Evidence (not found in the text): ${quoted(oneLine(e.quote))}")
        }
        r.note?.takeIf { it.isNotBlank() }?.let { appendLine("     Note: ${oneLine(it)}") }
        r.error?.let { appendLine("     Error: ${oneLine(it)}") }
    }

    /**
     * [quote] in quotation marks, unless it already starts or ends with one (dialogue), which would otherwise
     * print doubled marks (`""My dear Mr. Bennet," …"`).
     */
    private fun quoted(quote: String): String =
        if (quote.isNotEmpty() && (quote.first() in QUOTE_MARKS || quote.last() in QUOTE_MARKS)) quote else "\"$quote\""

    private fun stats(s: RunStats, contracts: Int): String = buildString {
        append("Time: ${Words.duration(s.durationMs)}; ${Words.count(contracts, "contract")}, ${s.cacheHits} from the cache, ")
        append(Words.count(s.llmCalls, "model call"))
        if (s.promptTokens != null || s.outputTokens != null) {
            append(", ${Words.number(s.promptTokens ?: 0)} prompt + ${Words.number(s.outputTokens ?: 0)} output tokens")
        }
        append("; ${s.backend} ${s.model}, prompt ${s.promptVersion}")
    }

    companion object {
        /** The reminder printed for a chapter that still has [count] placeholder marks. */
        fun placeholderReminder(count: Int): String =
            "Reminder: ${Words.count(count, "placeholder")} still in this chapter. Arbiter leaves placeholders out of " +
                "the text it checks, so a contract they stand in for may show as not found."

        /** Why a report is incomplete, for a chapter that failed with [error]. */
        fun incompleteReason(error: ie.stu.arbiter.ArbiterException): String =
            (if (error.isBackendUnavailable) "the model became unavailable: " else "") + error.message.orEmpty().trim()

        /** [s] as one line (line breaks become spaces). */
        internal fun oneLine(s: String): String = s.trim().replace(Regex("\\s*\\n\\s*"), " ")

        /** Quotation marks that may open or close a quote taken from dialogue. */
        private const val QUOTE_MARKS = "\"“”„«»'‘’"

        /** The summary line for [summary]. */
        fun summaryLine(summary: VerificationSummary): String = "Summary: ${Words.summary(summary)}"
    }
}
