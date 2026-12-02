package ie.stu.arbiter.cli.output

import ie.stu.arbiter.StatusChange
import ie.stu.arbiter.WatchEvent
import ie.stu.arbiter.cli.Console
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.VerificationStatus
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
 * Prints `arbiter watch` events (plan §5, finding F29, decision 0855).
 *
 * - **Run 1** (the initial run) prints each chapter's full report, like `verify`.
 * - **Later runs** print a compact delta per chapter: the contracts whose status changed since that chapter's
 *   last run (`not found -> satisfied`), then the chapter's summary.
 * - With `--format json`, every run is one line of JSON (JSON Lines) on stdout.
 *
 * Progress, problems and the run headers go to stderr.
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
    private val progress = ProgressPrinter(console)
    private var changedFiles: Set<Path> = emptySet()
    private var rescan: Boolean = true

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
            "Watching ${Words.count(folders.size, "folder")} for changes" +
                (if (event.polling) " (polling)" else "") + ". Press Ctrl+C to stop.",
        )
        if (console.verbose) folders.forEach { console.note("  $it") }
    }

    private fun started(event: WatchEvent.RunStarted) {
        changedFiles = event.changedFiles
        rescan = event.rescan
        val names = event.chapters.joinToString(", ") { it.displayName }
        if (event.run == 1) {
            console.note("Run 1: checking ${Words.count(event.chapters.size, "chapter")}")
        } else {
            val what = if (event.changedFiles.isEmpty()) "Files changed" else
                event.changedFiles.map { it.fileName?.toString() ?: it.toString() }.sorted().joinToString(", ") + " changed"
            console.note("[${now()}] Run ${event.run}: $what; re-checking $names")
        }
    }

    private suspend fun finished(event: WatchEvent.RunFinished) {
        val chapters = event.reports.map { it.chapter } + event.failures.map { it.chapter }
        val counts = placeholders(chapters)
        when (format) {
            OutputFormat.JSON -> console.raw(JsonOutput.compact.encodeToString(JsonElement.serializer(), json(event, counts)))
            OutputFormat.TEXT -> console.out(if (event.run == 1) initial(event, counts) else delta(event, counts))
        }
        console.note("Watching for changes. Press Ctrl+C to stop.")
    }

    private fun initial(event: WatchEvent.RunFinished, counts: Map<String, Int>): String {
        val outcomes = event.reports.map { ChapterOutcome(it.chapter, it, null, counts[it.chapter.id]) } +
            event.failures.map { ChapterOutcome(it.chapter, it.partialReport, it.error, counts[it.chapter.id]) }
        return buildString {
            append(text.format(VerifyRun(outcomes)))
            if (event.skipped.isNotEmpty()) appendLine().append(skipped(event.skipped))
        }
    }

    /** The compact per-run delta: status changes and the summary of each chapter verified in the run. */
    fun delta(event: WatchEvent.RunFinished, counts: Map<String, Int> = emptyMap()): String = buildString {
        appendLine("[${now()}] Run ${event.run}")
        val byChapter = event.changes.groupBy { it.chapter.id }
        for (report in event.reports) {
            appendLine("  ${Words.chapter(report.chapter)}")
            val changes = byChapter[report.chapter.id].orEmpty()
            if (changes.isEmpty()) appendLine("    No status changes.")
            changes.forEach { appendLine("    ${change(it)}") }
            counts[report.chapter.id]?.takeIf { it > 0 }?.let { appendLine("    ${Words.count(it, "placeholder")} still in this chapter.") }
            appendLine("    ${TextFormatter.summaryLine(report.summary)}")
        }
        for (failure in event.failures) {
            appendLine("  ${Words.chapter(failure.chapter)}")
            appendLine("    NOT VERIFIED: ${TextFormatter.incompleteReason(failure.error)}")
        }
        if (event.skipped.isNotEmpty()) append(skipped(event.skipped))
    }

    private fun change(c: StatusChange): String = when {
        c.before == null -> "${c.path}: new, ${label(c.after)}"
        c.after == null -> "${c.path}: removed (was ${label(c.before)})"
        else -> "${c.path}: ${label(c.before)} -> ${label(c.after)}"
    }

    private fun label(status: VerificationStatus?): String = status?.let { Words.status(it) } ?: "-"

    private fun skipped(refs: List<ChapterRef>): String =
        "  Not checked because the model became unavailable: ${refs.joinToString(", ") { it.displayName }}\n"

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
