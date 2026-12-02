package ie.stu.arbiter.cli.output

import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import java.util.Locale

/**
 * Formats verification reports as human-readable text.
 *
 * Phase 1: adapted to the v2 report model (multiple evidence quotes marked verified/unverified, ERROR status,
 * cached marker, warnings). The CLI workstream redesigns it in Phase 3.
 *
 * @param showTimings Whether to include per-result and total timing information
 * @param problemsOnly If true, hide SATISFIED results
 */
class TextFormatter(
    private val showTimings: Boolean = false,
    private val problemsOnly: Boolean = false
) : OutputFormatter {

    override fun format(report: ChapterVerificationReport): String = buildString {
        appendLine("Chapter: ${report.chapter.displayName} (${report.chapter.id})")
        appendLine("Source: ${report.source}")
        appendLine("Contracts: ${report.contractSources.joinToString(", ").ifEmpty { "(none)" }}")
        appendLine()

        // Filter if problemsOnly, then sort by severity (worst first); the sort is stable within a severity.
        val filteredResults = if (problemsOnly) {
            report.results.filter { it.status.isProblem }
        } else {
            report.results
        }
        val sortedResults = filteredResults.sortedByDescending { it.status.severity }

        for (result in sortedResults) {
            append(formatResult(result))
        }

        if (report.warnings.isNotEmpty()) {
            appendLine()
            appendLine("Warnings:")
            report.warnings.forEach { appendLine("  - $it") }
        }

        appendLine()
        appendLine(formatSummary(report))

        if (showTimings) {
            val s = report.stats
            appendLine(
                "Time: ${formatDuration(s.durationMs)} (${s.cacheHits} cached, ${s.llmCalls} LLM calls, " +
                    "${s.backend} ${s.model})"
            )
        }
    }

    private fun formatResult(result: VerificationResult): String = buildString {
        val icon = getStatusIcon(result.status)
        val confidenceStr = "[${result.confidence.name.lowercase()}]"
        val timingStr = when {
            result.fromCache -> " (cached)"
            showTimings && result.durationMs != null -> " (${formatDuration(result.durationMs!!)})"
            else -> ""
        }

        appendLine("$icon ${result.contract.path} $confidenceStr$timingStr")

        for (evidence in result.evidence) {
            if (evidence.verified) {
                appendLine("  Evidence: \"${evidence.quote}\"")
            } else {
                appendLine("  Evidence (not found in text): \"${evidence.quote}\"")
            }
        }
        result.note?.let {
            appendLine("  Note: $it")
        }
        result.error?.let {
            appendLine("  Error: $it")
        }
    }

    private fun formatSummary(report: ChapterVerificationReport): String {
        val s = report.summary
        return "Summary: ${s.satisfied}/${s.total} satisfied, ${s.partial} partial, ${s.notFound} not found, " +
            "${s.violated} violated, ${s.errors} errors"
    }

    private fun getStatusIcon(status: VerificationStatus): String = when (status) {
        VerificationStatus.SATISFIED -> "[OK]"
        VerificationStatus.PARTIAL -> "[??]"
        VerificationStatus.NOT_FOUND -> "[--]"
        VerificationStatus.VIOLATED -> "[!!]"
        VerificationStatus.ERROR -> "[ER]"
    }

    private fun formatDuration(ms: Long): String = when {
        ms < 1000 -> "${ms}ms"
        ms < 60_000 -> "%.1fs".format(Locale.ROOT, ms / 1000.0)
        else -> "%dm %ds".format(ms / 60_000, (ms % 60_000) / 1000)
    }
}
