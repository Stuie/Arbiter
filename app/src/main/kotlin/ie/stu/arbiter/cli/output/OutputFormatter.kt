package ie.stu.arbiter.cli.output

import ie.stu.arbiter.model.ChapterVerificationReport

/**
 * Interface for formatting verification reports.
 */
interface OutputFormatter {
    /**
     * Format a verification report as a string.
     *
     * @param report The report to format
     * @return The formatted string output
     */
    fun format(report: ChapterVerificationReport): String
}

/**
 * Available output formats.
 */
enum class OutputFormat {
    TEXT,
    JSON
}

/**
 * Create a formatter for the specified output format.
 *
 * @param format The output format to use
 * @param showTimings Whether to show timing information (only affects TEXT format)
 * @param timings Map of contract path to duration in milliseconds
 * @param problemsOnly If true, hide SATISFIED results (only affects TEXT format)
 */
fun createFormatter(
    format: OutputFormat,
    showTimings: Boolean = false,
    timings: Map<String, Long> = emptyMap(),
    problemsOnly: Boolean = false
): OutputFormatter = when (format) {
    OutputFormat.TEXT -> TextFormatter(showTimings, timings, problemsOnly)
    OutputFormat.JSON -> JsonFormatter()
}
