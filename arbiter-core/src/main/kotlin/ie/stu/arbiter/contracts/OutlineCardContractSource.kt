package ie.stu.arbiter.contracts

import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.NoteKind
import ie.stu.arbiter.ingest.WatchTarget
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractFormat
import ie.stu.arbiter.model.ContractOrigin
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.ContractScope
import java.nio.file.Path

/**
 * Turns a chapter's outline-card notes (`AuthorNote` with [NoteKind.OUTLINE_CARD], e.g. Neo `chapterNotes` and
 * `sectionNotes`) into [ContractCategory.OUTLINE] contracts (finding F26; decisions 0006 and 0305).
 *
 * - A chapter-level note becomes `outline.chapter`, scoped to the whole chapter.
 * - A section note becomes `outline.<sectionId>`, scoped to [ContractScope.Section].
 * - Chapter-level notes come first, then section notes in the chapter's section order. A second note for the
 *   same target gets `[1]` appended (`outline.chapter[1]`), a third `[2]`, and so on.
 * - Blank notes are skipped. The description is the note text, trimmed.
 * - The origin is [ContractFormat.OUTLINE_CARD], with the chapter's `book.json` as the file when it is among the
 *   chapter's source files.
 *
 * The notes come from the manuscript, so this source watches nothing: the manuscript source's own watch targets
 * (Neo `book.json`) cover outline-card edits.
 */
class OutlineCardContractSource : ContractSource {

    override fun contractsFor(chapter: ManuscriptChapter): ContractSet {
        val sectionOrder = chapter.sections.withIndex().associate { (index, section) -> section.id to index }
        val cards = chapter.notes
            .filter { it.kind == NoteKind.OUTLINE_CARD && it.text.isNotBlank() }
            .sortedBy { note -> note.sectionId?.let { sectionOrder[it] ?: Int.MAX_VALUE } ?: -1 }
        if (cards.isEmpty()) return ContractSet.EMPTY

        val file = chapter.sourceFiles.firstOrNull { it.fileName?.toString() == BOOK_JSON }?.toString()
        val used = HashMap<String, Int>()
        val contracts = cards.map { note ->
            val sectionId = note.sectionId
            val base = if (sectionId == null) "$PREFIX.chapter" else "$PREFIX.$sectionId"
            val occurrence = used.getOrDefault(base, 0)
            used[base] = occurrence + 1
            Contract(
                path = ContractPath(if (occurrence == 0) base else "$base[$occurrence]"),
                description = note.text.trim(),
                category = ContractCategory.OUTLINE,
                scope = if (sectionId == null) ContractScope.Chapter else ContractScope.Section(sectionId),
                origin = ContractOrigin(ContractFormat.OUTLINE_CARD, file),
            )
        }
        return ContractSet(contracts, emptyList(), listOf("outline cards: ${file ?: chapter.sourceDescription}"))
    }

    override fun watchTargets(): List<WatchTarget> = emptyList()

    override fun lint(chapters: List<ChapterRef>): List<ContractWarning> = emptyList()

    override fun affectedChapters(changedFile: Path, chapters: List<ChapterRef>): Set<String> = emptySet()

    companion object {
        /** First path segment of outline-card contracts (the [ContractCategory.OUTLINE] key). */
        val PREFIX: String = ContractCategory.OUTLINE.key

        private const val BOOK_JSON = "book.json"
    }
}
