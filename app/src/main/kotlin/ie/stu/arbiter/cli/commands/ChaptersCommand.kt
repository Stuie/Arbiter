package ie.stu.arbiter.cli.commands

import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.choice
import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.book.CountRange
import ie.stu.arbiter.book.TargetKind
import ie.stu.arbiter.cli.ArbiterCommand
import ie.stu.arbiter.cli.CliEnvironment
import ie.stu.arbiter.cli.ExitCodes
import ie.stu.arbiter.cli.output.JsonOutput
import ie.stu.arbiter.cli.output.OutputFormat
import ie.stu.arbiter.cli.output.Words
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** `--format text|json` for the listing commands. */
internal fun ArbiterCommand.formatOption() = option("--format", "-f", help = "text (for people, default) or json (for tools)")
    .choice("text" to OutputFormat.TEXT, "json" to OutputFormat.JSON)
    .default(OutputFormat.TEXT)

/**
 * `arbiter chapters`: lists the manuscript's chapters in reading order with their number, id, title, kind, word
 * count and placeholder count (plan §5). Needs no model.
 */
class ChaptersCommand(env: CliEnvironment) : ArbiterCommand("chapters", env) {

    override val seeAlso: List<String> = listOf("sources", "ingest")

    override val helpText: String =
        "List the chapters Arbiter finds, in reading order.\n\n" +
            "Shows each chapter's number, id, title, kind, word count and placeholders. Use the number, id or title " +
            "to pick chapters in 'verify', 'watch', 'show' and 'contracts'. Needs no model."

    private val format: OutputFormat by formatOption()

    private class Row(val ref: ChapterRef, val chapter: ManuscriptChapter?, val error: String?)

    override suspend fun execute(): Int {
        val project = loadProject()
        announce(project)
        val arbiter = open(project)
        try {
            val rows = arbiter.chapters().map { ref ->
                try {
                    Row(ref, arbiter.load(ref.id), null)
                } catch (e: ArbiterException) {
                    Row(ref, null, e.message.orEmpty().trim())
                }
            }
            val wordsTarget = arbiter.bookContracts().target(TargetKind.WORDS)?.range
            when (format) {
                OutputFormat.JSON -> console.raw(json(arbiter.manuscript.description, rows, wordsTarget))
                OutputFormat.TEXT -> console.out(text(rows, wordsTarget))
            }
            rows.filter { it.error != null }.forEach { console.error("${Words.chapter(it.ref)} cannot be read: ${it.error}") }
            if (rows.isEmpty()) console.note("Check source.path in arbiter.yaml (and source.book for Neo, source.split for single files).")
            return if (rows.any { it.error != null }) ExitCodes.INPUT else ExitCodes.OK
        } finally {
            arbiter.close()
        }
    }

    private fun text(rows: List<Row>, wordsTarget: CountRange?): String {
        if (rows.isEmpty()) return "No chapters found."
        val header = listOf("#", "Id", "Title", "Kind", "Words", "Placeholders")
        val cells = rows.map { r ->
            listOf(
                r.ref.order.toString(),
                r.ref.id,
                r.ref.displayName,
                r.ref.kind.name.lowercase(),
                r.chapter?.let { Words.number(it.wordCount) } ?: "?",
                r.chapter?.placeholderCount?.toString() ?: "?",
            )
        }
        val widths = header.indices.map { i -> (cells.map { it[i].length } + header[i].length).max() }
        val rightAligned = setOf(0, 4, 5)
        fun line(values: List<String>) = values.mapIndexed { i, v ->
            if (i in rightAligned) v.padStart(widths[i]) else v.padEnd(widths[i])
        }.joinToString("  ").trimEnd()
        return buildString {
            appendLine(line(header))
            cells.forEach { appendLine(line(it)) }
            val words = rows.sumOf { it.chapter?.wordCount ?: 0 }
            val placeholders = rows.sumOf { it.chapter?.placeholderCount ?: 0 }
            append("${Words.count(rows.size, "chapter")}, ${Words.number(words)} words")
            if (wordsTarget != null) append(" (target ${wordsTarget.compact()})")
            if (placeholders > 0) append(", ${Words.count(placeholders, "placeholder")}")
            appendLine()
        }
    }

    private fun json(source: String, rows: List<Row>, wordsTarget: CountRange?): String = JsonOutput.pretty.encodeToString(
        JsonElement.serializer(),
        buildJsonObject {
            put("source", source)
            put("words", rows.sumOf { it.chapter?.wordCount ?: 0 })
            put(
                "wordsTarget",
                wordsTarget?.let {
                    buildJsonObject {
                        put("min", it.min)
                        put("max", it.max)
                    }
                } ?: JsonNull,
            )
            putJsonArray("chapters") {
                rows.forEach { r ->
                    add(
                        buildJsonObject {
                            put("order", r.ref.order)
                            put("id", r.ref.id)
                            put("title", r.ref.title)
                            put("displayName", r.ref.displayName)
                            put("kind", r.ref.kind.name)
                            put("words", r.chapter?.wordCount)
                            put("placeholders", r.chapter?.placeholderCount)
                            put("sections", r.chapter?.sections?.size)
                            put("warnings", JsonOutput.strings(r.chapter?.warnings.orEmpty()))
                            put("error", r.error)
                        },
                    )
                }
            }
        },
    )
}
