package ie.stu.arbiter.cli.output

import ie.stu.arbiter.book.BookProgress
import ie.stu.arbiter.book.BookReport
import ie.stu.arbiter.book.BookResult
import ie.stu.arbiter.book.CountRange
import ie.stu.arbiter.isBackendUnavailable
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.RunStats
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationSummary

/**
 * Renders verification reports as text for people (decisions 0851 and 0914). For each chapter with contracts:
 *
 * ```
 * 2. The Ferry   2 passed, 2 failed
 *   ! 2 placeholders left in this chapter; the text they stand for is not checked
 *   NOT FOUND  Ilse confesses the forged manifest to Captain Orrin.
 *              The chapter never mentions the manifest.
 *   PASS       Ilse bargains with the ferryman.
 * ```
 *
 * - a heading with the chapter's number and name and a coloured tally;
 * - one line per contract, worst first: a status label (green PASS; red PARTIAL, NOT FOUND, VIOLATED; magenta
 *   ERROR; yellow SKIPPED for a chapter with no text yet) and the requirement;
 * - under a problem, the model's note, its evidence (marked when the quote is not in the text) and any error;
 * - chapter warnings and the placeholder reminder as yellow `!` lines.
 *
 * Chapters without contracts are listed on one line at the end. Then comes the book section when the project has
 * book files or the run is `--final` (decision 1000):
 *
 * ```
 * Book   2 passed, 1 failed
 *   Progress: 41,200 of 80,000–95,000 words (52%); 14 of 20–24 chapters plus a prologue; 3 placeholders
 *   VIOLATED   Chapter words: at most 6,000
 *              1 chapter over 6,000
 *              3. Salt Works: 7,450 words
 *   PASS       "suddenly": at most 10  (used 7 times)
 * ```
 *
 * and a total when there is more than one chapter or a book section.
 *
 * @param style colours; plain by default.
 * @param verbose also show evidence for passing contracts, contract paths and files, chapter ids and sources,
 *   confidence, cached markers, warnings of unwritten chapters, and chapters without contracts in full.
 * @param showTimings show durations and the run's model usage.
 * @param problemsOnly leave out passing contracts.
 */
class TextFormatter(
    private val style: Style = Style.PLAIN,
    private val verbose: Boolean = false,
    private val showTimings: Boolean = false,
    private val problemsOnly: Boolean = false,
) {
    /** Every chapter of [run], the chapters without contracts, and a total when there is more than one chapter. */
    fun format(run: VerifyRun): String = buildString {
        if (run.outcomes.isEmpty()) {
            appendLine("No chapters were verified.")
            return@buildString
        }
        val (shown, empty) = run.outcomes.partition { verbose || it.error != null || !it.report?.results.isNullOrEmpty() }
        shown.forEachIndexed { i, outcome ->
            if (i > 0) appendLine()
            append(chapter(outcome))
        }
        if (empty.isNotEmpty()) {
            if (shown.isNotEmpty()) appendLine()
            appendLine(style.dim("No contracts yet: " + empty.joinToString(", ") { Words.numbered(it.chapter) }))
        }
        run.book?.let {
            appendLine()
            append(book(it))
        }
        if (run.outcomes.size > 1 || run.failures.isNotEmpty() || run.book?.results?.isNotEmpty() == true) {
            appendLine()
            appendLine(total(run))
        }
    }

    /** The book section: a heading with its tally, the draft's progress, warnings, then one line per result. */
    fun book(report: BookReport): String = buildString {
        val tally = if (report.results.isEmpty()) "" else "   " + Words.tally(report.summary, style)
        appendLine(style.bold("Book") + tally)
        progress(report.progress, report.final)?.let { appendLine(INDENT + style.dim("Progress: ") + it) }
        report.warnings.forEach { appendLine(notice(it)) }
        report.results
            .filter { !problemsOnly || it.status.isProblem }
            .sortedByDescending { it.status.severity }
            .forEach { append(bookResult(it)) }
        if (verbose && report.sources.isNotEmpty()) appendLine(INDENT + style.dim("from: ${report.sources.joinToString(", ")}"))
    }

    /** One book result: the label and requirement (with its placement), then for problems the note and parts. */
    fun bookResult(r: BookResult, suffix: String? = null): String = buildString {
        val badge = style.status(r.status, Words.badge(r.status).padEnd(Words.BADGE_WIDTH))
        append("$INDENT$badge  ${oneLine(r.description)}")
        r.placement?.let { append(style.dim("  ($it)")) }
        val problem = r.status.isProblem || r.status == ie.stu.arbiter.model.VerificationStatus.ERROR
        if (!problem && r.note != null) append(style.dim("  (${oneLine(r.note!!)})"))
        if (suffix != null) append("  ").append(suffix)
        appendLine()
        if (!problem && !verbose) return@buildString
        if (problem) r.note?.let { appendLine(DETAIL + style.dim(oneLine(it))) }
        for (part in r.parts) {
            val note = part.note?.let { ": ${oneLine(it)}" } ?: ": ${Words.badge(part.status)}"
            appendLine(DETAIL + style.dim(Words.numbered(part.chapter) + note))
        }
        if (verbose) {
            val origin = r.origin?.file?.let { f -> " in $f" + (r.origin?.line?.let { ":$it" } ?: "") } ?: ""
            appendLine(DETAIL + style.dim("${r.path}$origin"))
        }
    }

    /**
     * `41,200 of 80,000–95,000 words (52%); 14 of 20–24 chapters plus a prologue; 3 placeholders; 2 chapters not
     * written yet`, or null when there is nothing to say.
     */
    fun progress(p: BookProgress, final: Boolean): String? {
        val parts = buildList {
            add(amount(p.words, p.wordsTarget, "word", percent = true))
            val kinds = buildList {
                if (p.prologues > 0) add(if (p.prologues == 1) "a prologue" else "${p.prologues} prologues")
                if (p.epilogues > 0) add(if (p.epilogues == 1) "an epilogue" else "${p.epilogues} epilogues")
            }
            add(amount(p.chapters, p.chaptersTarget, "chapter", percent = false) + if (kinds.isEmpty()) "" else " plus " + kinds.joinToString(" and "))
            if (p.placeholders > 0) add(Words.count(p.placeholders, "placeholder"))
            if (p.unwritten.isNotEmpty()) add("${Words.count(p.unwritten.size, "chapter")} not written yet")
            val min = p.chapterWordsTarget?.min
            if (!final && min != null && p.short.isNotEmpty()) add("${Words.count(p.short.size, "chapter")} under ${Words.number(min)} words")
        }
        return parts.joinToString("; ")
    }

    /** `41,200 of 80,000–95,000 words (52%)` below a minimum, else `85,000 words (80,000–95,000)` or `41,200 words`. */
    private fun amount(value: Int, target: CountRange?, noun: String, percent: Boolean): String {
        val counted = Words.count(value, noun)
        if (target == null) return counted
        val min = target.min
        return if (min != null && value < min) {
            "${Words.number(value)} of ${target.compact()} ${noun}s" + if (percent && min > 0) " (${value * 100L / min}%)" else ""
        } else {
            "$counted (${target.compact()})"
        }
    }

    /** One chapter: heading, notices, and its results (or why it was not checked). */
    fun chapter(outcome: ChapterOutcome): String = buildString {
        val report = outcome.report
        val error = outcome.error
        val summary = report?.summary ?: VerificationSummary.fromResults(emptyList())
        val unwritten = report?.unwritten == true
        val tally = when {
            error != null && report == null -> style.error("not checked")
            unwritten -> style.skip("${Words.number(summary.skipped)} skipped, not written yet")
            else -> Words.tally(summary, style)
        }
        appendLine(heading(outcome.chapter, tally))
        if (verbose) {
            appendLine(INDENT + style.dim("id: ${outcome.chapter.id}" + (report?.let { "; ${it.source}" } ?: "")))
            report?.contractSources?.takeIf { it.isNotEmpty() }?.let { appendLine(INDENT + style.dim("contracts: ${it.joinToString(", ")}")) }
        }
        if (error != null) {
            val what = if (report == null) "NOT CHECKED" else "STOPPED"
            appendLine("$INDENT${style.error(what)}  ${incompleteReason(error)}")
        }
        if (report == null) return@buildString

        if (!unwritten || verbose) report.warnings.forEach { appendLine(notice(it)) }
        outcome.placeholders?.takeIf { it > 0 }?.let { appendLine(notice(placeholderReminder(it))) }

        report.results
            .filter { !problemsOnly || it.status.isProblem }
            .sortedByDescending { it.status.severity }
            .forEach { append(result(it, details = it.status.isProblem || it.status == VerificationStatus.ERROR || verbose)) }
        if (showTimings) appendLine(INDENT + style.dim(stats(report.stats, report.results.size)))
    }

    /** `2. The Ferry   2 passed, 2 failed`: the chapter's number and name in bold, then [tally]. */
    fun heading(chapter: ie.stu.arbiter.ingest.ChapterRef, tally: String): String =
        "${style.bold(Words.numbered(chapter))}   $tally"

    /**
     * One result line (`  NOT FOUND  Rain falls on the road`), followed by its detail lines when [details]. [suffix]
     * goes at the end of the first line (watch mode's `was not found`).
     */
    fun result(r: VerificationResult, details: Boolean, suffix: String? = null): String = buildString {
        val badge = style.status(r.status, Words.badge(r.status).padEnd(Words.BADGE_WIDTH))
        append("$INDENT$badge  ${oneLine(r.contract.description)}")
        val extras = buildList {
            if (r.confidence != Confidence.HIGH && r.status != VerificationStatus.ERROR && r.status != VerificationStatus.SKIPPED) {
                add("${r.confidence.name.lowercase()} confidence")
            }
            if (r.fromCache && (verbose || showTimings)) add("cached")
            if (showTimings && r.durationMs != null) add(Words.duration(r.durationMs!!))
        }
        if (extras.isNotEmpty()) append(style.dim("  (${extras.joinToString(", ")})"))
        if (suffix != null) append("  ").append(suffix)
        appendLine()
        if (!details) return@buildString

        r.note?.takeIf { it.isNotBlank() && r.status != VerificationStatus.SKIPPED }?.let { appendLine(DETAIL + style.dim(oneLine(it))) }
        for (e in r.evidence) {
            val marker = if (e.verified) "" else " (not found in the text)"
            appendLine(DETAIL + style.dim(quoted(oneLine(e.quote)) + marker))
        }
        r.error?.let { appendLine(DETAIL + style.error(oneLine(it))) }
        if (verbose) {
            val origin = r.contract.origin?.file?.let { f -> " in $f" + (r.contract.origin?.line?.let { ":$it" } ?: "") } ?: ""
            appendLine(DETAIL + style.dim("${r.contract.path}$origin"))
        }
    }

    /**
     * `Total: 5 passed, 5 failed, 1 skipped (11 contracts in 4 chapters)`, plus chapters that were not checked and
     * the book's tally.
     */
    fun total(run: VerifyRun): String {
        val checked = run.outcomes.count { !it.report?.results.isNullOrEmpty() }
        val notChecked = run.failures.size
        val book = run.book?.takeIf { it.results.isNotEmpty() }
        return totalLine(run.summary, checked) +
            (if (notChecked > 0) "; " + style.error("${Words.count(notChecked, "chapter")} not completely checked") else "") +
            (if (book != null) ". ${style.bold("Book:")} ${Words.tally(book.summary, style)}" else "")
    }

    /** `Total: 5 passed, 5 failed (11 contracts in 4 chapters)`. */
    fun totalLine(summary: VerificationSummary, chapters: Int): String =
        "${style.bold("Total:")} ${Words.tally(summary, style)}" +
            style.dim(" (${Words.count(summary.total, "contract")} in ${Words.count(chapters, "chapter")})")

    /** A yellow `!` line under a chapter heading. */
    fun notice(text: String): String = "$INDENT${style.warn("!")} ${text.trim().replace("\n", "\n$DETAIL")}"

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
        /** Indent of the lines under a chapter heading. */
        const val INDENT: String = "  "

        /** Indent of detail lines under a result: lined up with the requirement text. */
        val DETAIL: String = " ".repeat(INDENT.length + Words.BADGE_WIDTH + 2)

        /** The reminder for a chapter that still has [count] placeholder marks. */
        fun placeholderReminder(count: Int): String =
            "${Words.count(count, "placeholder")} left in this chapter; the text they stand for is not checked"

        /** Why a report is incomplete, for a chapter that failed with [error]. */
        fun incompleteReason(error: ie.stu.arbiter.ArbiterException): String =
            (if (error.isBackendUnavailable) "the model became unavailable: " else "") + error.message.orEmpty().trim()

        /** [s] as one line (line breaks become spaces). */
        internal fun oneLine(s: String): String = s.trim().replace(Regex("\\s*\\n\\s*"), " ")

        /** Quotation marks that may open or close a quote taken from dialogue. */
        private const val QUOTE_MARKS = "\"“”„«»'‘’"
    }
}

/** True when the chapter of this report has contracts and every one is [VerificationStatus.SKIPPED]. */
internal val ChapterVerificationReport.unwritten: Boolean
    get() = results.isNotEmpty() && results.all { it.status == VerificationStatus.SKIPPED }
