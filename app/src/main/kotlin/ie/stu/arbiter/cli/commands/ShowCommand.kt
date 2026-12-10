package ie.stu.arbiter.cli.commands

import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import ie.stu.arbiter.cli.ArbiterCommand
import ie.stu.arbiter.cli.CliEnvironment
import ie.stu.arbiter.cli.ExitCodes
import ie.stu.arbiter.cli.output.Words
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.NoteKind
import ie.stu.arbiter.text.TypographicNormalizer

/**
 * `arbiter show CHAPTER`: prints exactly the chapter text Arbiter sends to the model, after the ingest rules
 * (plan §5). Details about the chapter go to stderr so stdout is only the text.
 */
class ShowCommand(env: CliEnvironment) : ArbiterCommand("show", env) {

    override val seeAlso: List<String> = listOf("ingest", "sources")

    override val helpText: String =
        "Print the text of a chapter exactly as Arbiter sends it to the model.\n\n" +
            "This is the text after the ingest rules: for Neo, ghost paragraphs and placeholders are gone and scene " +
            "breaks are '* * *'. Use it to check your ingest rules. Needs no model."

    private val chapter: String by argument("CHAPTER", help = "The chapter (id, number or title)")

    private val notes: Boolean by option(
        "--notes",
        help = "Also print the notes Arbiter removed from the text: outline cards, placeholders and comments",
    ).flag()

    private val normalized: Boolean by option(
        "--normalized",
        help = "Print the text as Arbiter matches quotes against it: plain quotes and dashes, folded case and spaces",
    ).flag()

    override suspend fun execute(): Int {
        val project = loadProject()
        announce(project)
        val arbiter = open(project)
        try {
            val ref = arbiter.selectChapters(listOf(chapter)).single()
            val loaded = arbiter.load(ref.id)
            console.note(
                "${Words.chapter(ref)}: ${Words.number(loaded.wordCount)} words, ${Words.count(loaded.sections.size, "section")}, " +
                    "${Words.count(loaded.placeholderCount, "placeholder")}; ${loaded.sourceDescription}",
            )
            loaded.warnings.forEach { console.warn(it) }
            val text = if (normalized) TypographicNormalizer().normalize(loaded.text).normalized else loaded.text
            console.out(text.ifEmpty { "(this chapter has no text)" })
            if (notes) console.out("\n" + notesBlock(loaded))
            return ExitCodes.OK
        } finally {
            arbiter.close()
        }
    }

    /** The chapter's notes, one per line, including placeholders without text. */
    private fun notesBlock(chapter: ManuscriptChapter): String = buildString {
        if (chapter.notes.isEmpty()) {
            appendLine("--- No notes ---")
            return@buildString
        }
        appendLine("--- Notes (not part of the text above) ---")
        for (note in chapter.notes) {
            val kind = when (note.kind) {
                NoteKind.OUTLINE_CARD -> "Outline card"
                NoteKind.PLACEHOLDER -> "Placeholder"
                NoteKind.COMMENT -> "Comment"
            }
            val where = buildList {
                add(note.sectionId?.let { "section $it" } ?: "whole chapter")
                note.position?.let { add("at character $it") }
            }.joinToString(", ")
            val text = note.text.trim().ifEmpty { "(no text)" }
            appendLine("$kind ($where): ${text.replace("\n", "\n  ")}")
        }
    }
}
