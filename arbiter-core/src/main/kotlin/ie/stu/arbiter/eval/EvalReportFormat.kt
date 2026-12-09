package ie.stu.arbiter.eval

import ie.stu.arbiter.model.VerificationStatus
import kotlinx.serialization.json.Json
import java.util.Locale

/**
 * Renders an [EvalReport] as text (for people) or JSON (for tools; the schema is [EvalReport]). Pure: returns
 * strings, never prints.
 */
object EvalReportFormat {

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        explicitNulls = true
    }

    private val lenientJson = Json { ignoreUnknownKeys = true }

    /** The report as pretty-printed JSON. */
    fun json(report: EvalReport): String = json.encodeToString(EvalReport.serializer(), report)

    /** Reads a report written by [json] (unknown keys are ignored, so newer reports still load). */
    fun fromJson(text: String): EvalReport = lenientJson.decodeFromString(EvalReport.serializer(), text)

    /**
     * The report as text: a header, per-case results, metrics by category and tag, the confusion matrix,
     * evidence, timing, tokens, agreement, what confirmation changed for comparisons, what second readings changed,
     * every failed or missing trial (with a book result's chapter shares and a verdict's readings), and warnings.
     *
     * @param showPassing also list the trials that passed.
     */
    fun text(report: EvalReport, showPassing: Boolean = false): String = buildString {
        val o = report.overall
        appendLine("Arbiter eval: ${report.cases.size} case${plural(report.cases.size)}, repeat ${report.repeat}")
        report.corpus?.let { appendLine("Corpus:  $it") }
        appendLine(
            "Model:   ${report.model ?: "-"} (${report.backend ?: "-"}), prompt " +
                report.promptVersions.joinToString(", ").ifEmpty { "-" },
        )
        report.aborted?.let { appendLine("ABORTED: $it") }
        appendLine(
            "Overall: ${o.passed}/${o.trials} passed (${pct(o.passRate)}), ${o.failed} failed, ${o.missing} missing; " +
                "${report.errors} ERROR result${plural(report.errors)}",
        )

        section("Cases")
        val nameWidth = (report.cases.maxOfOrNull { it.name.length } ?: 4).coerceAtLeast(4)
        for (c in report.cases) {
            val m = c.metrics
            val time = c.runs.mapNotNull { it.durationMs }.takeIf { it.isNotEmpty() }?.sum()
            val tokens = c.runs.mapNotNull { it.promptTokens }.takeIf { it.isNotEmpty() }?.sum()
            append("  ").append(c.name.padEnd(nameWidth)).append("  ")
            append("${m.passed}/${m.trials}".padStart(7)).append("  ").append(pct(m.passRate).padStart(6))
            if (time != null) append("  ").append(duration(time).padStart(8))
            if (tokens != null) append("  ").append("${grouped(tokens)} prompt tok")
            if (c.book) append("  book of ${c.chapters.size} chapter${plural(c.chapters.size)}")
            if (c.error != null) append("  ERROR: ").append(c.error)
            appendLine()
        }

        section("By category")
        metricsTable(report.byCategory)
        if (report.byTag.isNotEmpty()) {
            section("By tag")
            metricsTable(report.byTag)
        }

        section("Confusion (rows: preferred expected status; columns: actual)")
        confusion(report.confusion)

        section("Evidence")
        val e = report.evidence
        appendLine("  quotes located in the text:      ${e.verifiedQuotes}/${e.quotes} (${pct(e.quoteVerifiedRate)})")
        appendLine(
            "  verdicts with a located quote:   ${e.verdictsWithVerifiedEvidence}/${e.verdictsNeedingEvidence} " +
                "(${pct(e.verdictVerifiedRate)})",
        )

        section("Time and tokens")
        val t = report.timing
        appendLine(
            "  wall ${duration(t.wallMs)}; verifying ${duration(t.verifyMs)}; " +
                "${t.meanPerContractMs?.let { duration(it.toLong()) } ?: "-"} per contract over ${t.results} results",
        )
        val k = report.tokens
        appendLine(
            "  ${k.llmCalls} LLM call${plural(k.llmCalls)}; prompt ${k.promptTokens?.let(::grouped) ?: "-"} tokens; " +
                "output ${k.outputTokens?.let(::grouped) ?: "-"} tokens; ${k.cacheHits} cache hit${plural(k.cacheHits)}",
        )

        report.agreement?.let { a ->
            section("Agreement across ${a.runs} runs")
            appendLine("  ${a.unanimous}/${a.contracts} contracts unanimous (${pct(a.rate)})")
            for (d in a.disagreements) {
                appendLine("  ${d.case} ${d.path}: ${d.statuses.joinToString(", ") { it.name.lowercase() }}")
            }
        }

        report.confirmation?.let { k ->
            section("Comparisons in steps: what confirmation changed")
            appendLine("  ${k.comparisons} comparison trial${plural(k.comparisons)}; ${k.dismissed} problem${plural(k.dismissed)} dismissed on a closer look")
            appendLine("  false alarms (expected a pass):    ${k.falseAlarms}/${k.expectedPass} reported; ${k.falseAlarmsBeforeConfirmation}/${k.expectedPass} before confirmation")
            appendLine("  problems found (expected violated): ${k.caught}/${k.expectedProblem} reported; ${k.caughtBeforeConfirmation}/${k.expectedProblem} before confirmation")
        }

        report.secondReadings?.let { s ->
            section("Second readings: what reading possible problems again changed")
            appendLine(
                "  ${s.reread} verdict${plural(s.reread)} read again; ${s.thirdReadings} needed a third reading; " +
                    "${s.changed} changed",
            )
            appendLine("  first readings alone: ${s.passedFirstReadings}/${s.trials} passed; reported: ${s.passed}/${s.trials} (${s.fixed} fixed, ${s.broken} broken)")
        }

        val listed = report.cases.flatMap { c ->
            c.runs.flatMap { r ->
                r.trials.filter { showPassing || it.outcome != TrialOutcome.PASS }.map { Triple(c, r, it) }
            }
        }
        if (listed.isNotEmpty()) {
            section(if (showPassing) "Trials" else "Failed and missing")
            for ((c, r, trial) in listed) {
                val runLabel = if (report.repeat > 1) " [run ${r.run}]" else ""
                val expected = trial.acceptable.joinToString("|") { it.name.lowercase() }
                val actual = trial.actual?.name?.lowercase() ?: "missing"
                val confidence = trial.confidence?.takeIf { trial.actual != VerificationStatus.ERROR }?.let { " (${it.name.lowercase()})" } ?: ""
                val mark = when (trial.outcome) {
                    TrialOutcome.PASS -> "ok  "
                    TrialOutcome.FAIL -> "FAIL"
                    TrialOutcome.MISSING -> "MISS"
                }
                appendLine("  $mark ${c.name}$runLabel ${trial.path}: expected $expected, got $actual$confidence")
                trial.description?.let { appendLine("       $it") }
                if (trial.tags.isNotEmpty()) appendLine("       tags: ${trial.tags.joinToString(", ")}")
                trial.error?.let { appendLine("       error: $it") }
                trial.missingReason?.let { appendLine("       why missing: $it") }
                if (trial.outcome == TrialOutcome.FAIL) trial.note?.let { appendLine("       note: $it") }
                if (trial.dismissed) appendLine("       a first reading found a problem; confirmation dismissed it")
                if (trial.readings.isNotEmpty()) appendLine("       readings: ${trial.readings.joinToString(", ") { it.name.lowercase() }}")
                if (trial.outcome == TrialOutcome.FAIL) {
                    for (part in trial.parts) {
                        appendLine("       ${part.chapter}: ${part.status.name.lowercase()}" + (part.note?.let { " ($it)" } ?: ""))
                    }
                }
            }
        }

        if (report.warnings.isNotEmpty()) {
            section("Warnings")
            for (w in report.warnings) appendLine("  $w")
        }
    }.trimEnd() + "\n"

    private fun StringBuilder.section(title: String) {
        appendLine()
        appendLine(title)
    }

    private fun StringBuilder.metricsTable(rows: Map<String, Metrics>) {
        val width = (rows.keys.maxOfOrNull { it.length } ?: 4).coerceAtLeast(4)
        for ((key, m) in rows) {
            append("  ").append(key.padEnd(width)).append("  ")
            append("${m.passed}/${m.trials}".padStart(7)).append("  ").append(pct(m.passRate).padStart(6))
            if (m.missing > 0) append("  (${m.missing} missing)")
            appendLine()
        }
    }

    private fun StringBuilder.confusion(matrix: ConfusionMatrix) {
        val first = (matrix.rows.maxOfOrNull { it.length } ?: 8) + 2
        val widths = matrix.columns.map { maxOf(it.length, 4) + 2 }
        append(" ".repeat(first + 2))
        matrix.columns.forEachIndexed { i, label -> append(label.padStart(widths[i])) }
        appendLine()
        matrix.rows.forEachIndexed { r, label ->
            append("  ").append(label.padEnd(first))
            matrix.counts[r].forEachIndexed { c, n -> append(n.toString().padStart(widths[c])) }
            appendLine()
        }
    }

    /** `85.7%`, or `-` for null. */
    internal fun pct(rate: Double?): String =
        if (rate == null) "-" else String.format(Locale.ROOT, "%.1f%%", rate * 100)

    /** `450ms`, `12.3s`, `3m 05s`. */
    internal fun duration(ms: Long): String = when {
        ms < 1_000 -> "${ms}ms"
        ms < 60_000 -> String.format(Locale.ROOT, "%.1fs", ms / 1000.0)
        else -> String.format(Locale.ROOT, "%dm %02ds", ms / 60_000, (ms % 60_000) / 1000)
    }

    private fun grouped(n: Long): String = String.format(Locale.ROOT, "%,d", n)

    private fun plural(n: Int): String = if (n == 1) "" else "s"
}
