package ie.stu.arbiter.cli.output

import ie.stu.arbiter.book.BookReport
import ie.stu.arbiter.StatusChange
import ie.stu.arbiter.WatchEvent
import ie.stu.arbiter.cli.Console
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationSummary
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.nio.file.Path
import java.time.Clock
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Prints `arbiter watch` events (plan §5, finding F29, decisions 0855 and 0914).
 *
 * - **Run 1** (the initial run) prints the same report as `verify`.
 * - **Each later run** prints what the save changed:
 *
 *   ```
 *   [14:32:05] Re-checked The Ferry  (ch-mf3k2b2-ferr.html changed)
 *   2. The Ferry   3 passed, 1 failed  (was 2 passed, 2 failed)
 *     PASS       Ilse confesses the forged manifest to Captain Orrin.  (was not found)
 *     NOT FOUND  Ilse crosses the estuary and first sees the salt works.
 *   No change: 1. Before the Tide
 *   Book   5 passed, 1 failed  (was 4 passed, 2 failed)
 *     PASS       Ilse mentions her brother's debt  (in 2 and 4)  (was not found)
 *   Total: 6 passed, 4 failed, 1 skipped (11 contracts in 4 chapters)
 *   ```
 *
 *   For each re-checked chapter: its tally (and the tally before), every contract whose status changed (with why,
 *   when it now fails), then the contracts still failing; chapters with no change and nothing failing share one
 *   line; then, with book files, the book's tally and the book results that changed or still fail (decision
 *   1006); then the total over every chapter's latest results.
 * - With `--format json`, every run is one line of JSON (JSON Lines) on stdout.
 *
 * Progress and the "watching" message go to stderr; on an interactive terminal they are one status line that is
 * redrawn in place.
 *
 * @param placeholders counts the placeholder marks left in the given chapters (Neo), for the reminder.
 */
class WatchPrinter(
    private val console: Console,
    private val format: OutputFormat,
    private val text: TextFormatter,
    private val clock: Clock,
    private val placeholders: suspend (List<ChapterRef>) -> Map<String, Int> = { emptyMap() },
) {
    private val style: Style get() = console.style
    private var progress = ProgressPrinter(console)
    private var changedFiles: Set<Path> = emptySet()
    private var rescan: Boolean = true

    /** The latest completed report of every chapter, by id. */
    private val latest = LinkedHashMap<String, ChapterVerificationReport>()

    /** The book section after the previous run. */
    private var lastBook: BookReport? = null

    /** Prints what [event] means for the author. */
    suspend fun on(event: WatchEvent) {
        when (event) {
            is WatchEvent.Watching -> watching(event)
            is WatchEvent.RunStarted -> started(event)
            is WatchEvent.Verification -> progress.on(event.event)
            is WatchEvent.RunFinished -> finished(event)
            is WatchEvent.Problem -> console.error(event.error.message.orEmpty().trim(), "Watching continues; fix the problem and save again.")
            is WatchEvent.Stopped -> console.note(event.reason)
        }
    }

    private fun watching(event: WatchEvent.Watching) {
        if (event.targets.isEmpty()) return
        val folders = event.targets.map { it.directory }.distinct()
        console.note(
            style.dim(
                "Watching ${Words.count(folders.size, "folder")} for changes" +
                    (if (event.polling) " (polling)" else "") + ". Press Ctrl+C to stop.",
            ),
        )
        if (console.verbose) folders.forEach { console.note(style.dim("  $it")) }
    }

    private fun started(event: WatchEvent.RunStarted) {
        changedFiles = event.changedFiles
        rescan = event.rescan
        progress = ProgressPrinter(console, event.chapters.size, if (event.run == 1) "Checking" else "Re-checking")
        if (event.run > 1 && !console.live) {
            console.note(style.dim("[${now()}] ${changeDescription()}; re-checking ${names(event.chapters)}"))
        }
    }

    private suspend fun finished(event: WatchEvent.RunFinished) {
        val chapters = event.reports.map { it.chapter } + event.failures.map { it.chapter }
        val counts = placeholders(chapters)
        val previous = latest.toMap()
        val previousBook = lastBook
        event.reports.forEach { latest[it.chapter.id] = it }
        when (format) {
            OutputFormat.JSON -> console.raw(JsonOutput.compact.encodeToString(JsonElement.serializer(), json(event, counts)))
            OutputFormat.TEXT -> console.out(if (event.run == 1) initial(event, counts) else delta(event, previous, counts, previousBook))
        }
        event.book?.let { lastBook = it }
        waiting()
    }

    /** The "watching" message after a run: the status line on an interactive terminal, else a note. */
    private fun waiting() {
        if (console.live) {
            val total = VerificationSummary.fromResults(latest.values.flatMap { it.results })
            console.status("Watching for changes (Ctrl+C to stop). Last check ${now()}: ${Words.plainTally(total)}")
        } else {
            console.note(style.dim("Watching for changes. Press Ctrl+C to stop."))
        }
    }

    private fun initial(event: WatchEvent.RunFinished, counts: Map<String, Int>): String {
        val outcomes = event.reports.map { ChapterOutcome(it.chapter, it, null, counts[it.chapter.id]) } +
            event.failures.map { ChapterOutcome(it.chapter, it.partialReport, it.error, counts[it.chapter.id]) }
        return buildString {
            append(text.format(VerifyRun(outcomes.sortedBy { it.chapter.order }, book = event.book)))
            if (event.skipped.isNotEmpty()) append(skipped(event.skipped))
        }
    }

    /**
     * What run [event] changed, against [previous] (each chapter's report before this run): see the class
     * documentation.
     */
    fun delta(
        event: WatchEvent.RunFinished,
        previous: Map<String, ChapterVerificationReport> = emptyMap(),
        counts: Map<String, Int> = emptyMap(),
        previousBook: BookReport? = null,
    ): String = buildString {
        val checked = event.reports.map { it.chapter } + event.failures.map { it.chapter } + event.skipped
        appendLine("${style.bold("[${now()}]")} Re-checked ${names(checked)}${changedSuffix()}")

        val byChapter = event.changes.groupBy { it.chapter.id }
        val unchanged = mutableListOf<ChapterRef>()
        for (report in event.reports.sortedBy { it.chapter.order }) {
            val before = previous[report.chapter.id]
            val outcome = ChapterOutcome(report.chapter, report, null, counts[report.chapter.id])
            when {
                report.results.isEmpty() && (before == null || before.results.isEmpty()) -> unchanged += report.chapter
                before == null || before.results.isEmpty() -> append(text.chapter(outcome))
                else -> {
                    val changes = byChapter[report.chapter.id].orEmpty()
                    if (changes.isEmpty() && report.summary.problems == 0) unchanged += report.chapter
                    else append(chapterDelta(report, before, changes, counts[report.chapter.id]))
                }
            }
        }
        for (failure in event.failures.sortedBy { it.chapter.order }) {
            appendLine(text.heading(failure.chapter, style.error("not checked")))
            appendLine("${TextFormatter.INDENT}${style.error("NOT CHECKED")}  ${TextFormatter.incompleteReason(failure.error)}")
        }
        if (unchanged.isNotEmpty()) appendLine(style.dim("No change: " + unchanged.joinToString(", ") { Words.numbered(it) }))
        if (event.skipped.isNotEmpty()) append(skipped(event.skipped))
        event.book?.takeIf { it.results.isNotEmpty() }?.let { append(bookDelta(it, previousBook)) }
        val withResults = latest.values.filter { it.results.isNotEmpty() }
        if (withResults.size > 1) {
            appendLine(text.totalLine(VerificationSummary.fromResults(withResults.flatMap { it.results }), withResults.size))
        }
    }

    /** One re-checked chapter: heading with the old tally, the changed contracts, then those still failing. */
    private fun chapterDelta(
        report: ChapterVerificationReport,
        before: ChapterVerificationReport,
        changes: List<StatusChange>,
        placeholders: Int?,
    ): String = buildString {
        val now = Words.tally(report.summary, style)
        val was = Words.plainTally(before.summary)
        val suffix = when {
            changes.isEmpty() -> style.dim("  (no change)")
            was != Words.plainTally(report.summary) -> style.dim("  (was $was)")
            else -> ""
        }
        appendLine(text.heading(report.chapter, now) + suffix)
        placeholders?.takeIf { it > 0 }?.let { appendLine(text.notice(TextFormatter.placeholderReminder(it))) }

        val results = report.results.associateBy { it.contract.path }
        val changedPaths = changes.map { it.path }.toSet()
        for (change in changes) {
            val r = results[change.path]
            if (r == null) {
                val badge = style.dim("REMOVED".padEnd(Words.BADGE_WIDTH))
                appendLine("${TextFormatter.INDENT}$badge  ${style.dim("${change.path} (was ${was(change.before)})")}")
            } else {
                val label = if (change.before == null) "new" else "was ${was(change.before)}"
                append(text.result(r, details = r.status.isProblem || r.readings.size > 2, suffix = style.dim("($label)")))
            }
        }
        report.results
            .filter { it.status.isProblem && it.contract.path !in changedPaths }
            .sortedByDescending { it.status.severity }
            .forEach { append(text.result(it, details = false)) }
    }

    /** The book's tally (and the tally before), the book results whose status changed, then those still failing. */
    private fun bookDelta(book: BookReport, before: BookReport?): String = buildString {
        val now = Words.tally(book.summary, style)
        val was = before?.let { Words.plainTally(it.summary) }
        val previous = before?.results.orEmpty().associateBy { it.path }
        val changed = book.results.filter { previous[it.path]?.status != it.status }
        val suffix = when {
            before == null -> ""
            changed.isEmpty() -> style.dim("  (no change)")
            was != Words.plainTally(book.summary) -> style.dim("  (was $was)")
            else -> ""
        }
        appendLine(style.bold("Book") + "   " + now + suffix)
        if (before == null) return@buildString
        for (r in changed) {
            val label = previous[r.path]?.let { "was ${was(it.status)}" } ?: "new"
            append(text.bookResult(r, suffix = style.dim("($label)")))
        }
        book.results
            .filter { it.status.isProblem && it !in changed }
            .sortedByDescending { it.status.severity }
            .forEach { r ->
                val badge = style.status(r.status, Words.badge(r.status).padEnd(Words.BADGE_WIDTH))
                appendLine("${TextFormatter.INDENT}$badge  ${TextFormatter.oneLine(r.description)}" + (r.placement?.let { style.dim("  ($it)") } ?: ""))
            }
    }

    private fun was(status: VerificationStatus?): String = when (status) {
        null -> "absent"
        VerificationStatus.SATISFIED -> "passing"
        else -> Words.status(status)
    }

    private fun skipped(refs: List<ChapterRef>): String =
        style.warn("Not checked because the model became unavailable: ") + refs.joinToString(", ") { Words.numbered(it) } + "\n"

    /** `  (ch-1.html changed)`, or nothing when the run was not triggered by known files. */
    private fun changedSuffix(): String {
        if (changedFiles.isEmpty()) return ""
        return style.dim("  (${changeDescription()})")
    }

    private fun changeDescription(): String {
        if (changedFiles.isEmpty()) return "Files changed"
        val names = changedFiles.map { it.fileName?.toString() ?: it.toString() }.sorted()
        val shown = if (names.size > 3) names.take(3) + "${names.size - 3} more" else names
        return shown.joinToString(", ") + " changed"
    }

    private fun names(refs: List<ChapterRef>): String = when {
        refs.isEmpty() -> "nothing"
        refs.size > 3 -> Words.count(refs.size, "chapter")
        else -> refs.joinToString(", ") { it.displayName }
    }

    private fun json(event: WatchEvent.RunFinished, counts: Map<String, Int>) = buildJsonObject {
        put("schemaVersion", JsonOutput.SCHEMA_VERSION)
        put("run", event.run)
        put("time", java.time.OffsetDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS).toString())
        put("changedFiles", JsonOutput.strings(changedFiles.map { it.toString() }.sorted()))
        put("rescan", rescan)
        putJsonArray("reports") { event.reports.forEach { add(JsonOutput.report(it, true, counts[it.chapter.id])) } }
        putJsonArray("failures") {
            event.failures.forEach { f ->
                add(JsonOutput.failure(f.chapter, f.error))
            }
        }
        putJsonArray("partialReports") {
            event.failures.forEach { f -> f.partialReport?.let { add(JsonOutput.report(it, false, counts[it.chapter.id])) } }
        }
        put("skipped", buildJsonArray { event.skipped.forEach { add(JsonOutput.chapter(it)) } })
        put("book", event.book?.let(JsonOutput::book) ?: kotlinx.serialization.json.JsonNull)
        putJsonArray("changes") {
            event.changes.forEach { c ->
                add(
                    buildJsonObject {
                        put("chapter", c.chapter.id)
                        put("path", c.path.value)
                        put("before", c.before?.name?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
                        put("after", c.after?.name?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
                    },
                )
            }
        }
    }

    private fun now(): String = LocalTime.now(clock).truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_LOCAL_TIME)
}
