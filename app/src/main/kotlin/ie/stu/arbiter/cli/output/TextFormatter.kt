package ie.stu.arbiter.cli.output

import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus

/**
 * Formats verification reports as human-readable text.
 *
 * @param showTimings Whether to include timing information in the output
 * @param timings Map of contract path to duration in milliseconds
 * @param problemsOnly If true, hide SATISFIED results
 */
class TextFormatter(
    private val showTimings: Boolean = false,
    private val timings: Map<String, Long> = emptyMap(),
    private val problemsOnly: Boolean = false
) : OutputFormatter {

    override fun format(report: ChapterVerificationReport): String = buildString {
        appendLine("Chapter: ${report.draftPath}")
        appendLine("Contracts: ${report.contractsPath}")
        appendLine()

        // Filter if problemsOnly, then sort by severity (worst first)
        val filteredResults = if (problemsOnly) {
            report.results.filter { it.status != VerificationStatus.SATISFIED }
        } else {
            report.results
        }
        val sortedResults = filteredResults.sortedByDescending { it.status.severity }

        for (result in sortedResults) {
            appendLine(formatResult(result))
        }

        appendLine()
        appendLine(formatSummary(report))

        if (showTimings && timings.isNotEmpty()) {
            val totalMs = timings.values.sum()
            appendLine()
            appendLine("Total verification time: ${formatDuration(totalMs)}")
        }
    }

    private fun formatResult(result: VerificationResult): String = buildString {
        val icon = getStatusIcon(result.status)
        val confidenceStr = "[${result.confidence.name.lowercase()}]"
        val timingStr = if (showTimings) {
            val ms = timings[result.contract.path.value] ?: 0
            if (ms == 0L) " (cached)" else " (${formatDuration(ms)})"
        } else ""

        appendLine("$icon ${result.contract.path} $confidenceStr$timingStr")

        result.evidence?.let {
            appendLine("  Evidence: \"$it\"")
        }
        result.note?.let {
            appendLine("  Note: $it")
        }
    }

    private fun formatSummary(report: ChapterVerificationReport): String {
        val s = report.summary
        return "Summary: ${s.satisfied}/${s.total} satisfied, ${s.partial} partial, ${s.notFound} not found, ${s.violated} violated"
    }

    private fun getStatusIcon(status: VerificationStatus): String = when (status) {
        VerificationStatus.SATISFIED -> "[OK]"
        VerificationStatus.PARTIAL -> "[??]"
        VerificationStatus.NOT_FOUND -> "[--]"
        VerificationStatus.VIOLATED -> "[!!]"
    }

    private fun formatDuration(ms: Long): String = when {
        ms < 1000 -> "${ms}ms"
        ms < 60_000 -> "%.1fs".format(ms / 1000.0)
        else -> "%dm %ds".format(ms / 60_000, (ms % 60_000) / 1000)
    }
}
