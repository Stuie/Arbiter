package ie.stu.arbiter.testing

import ie.stu.arbiter.ingest.AuthorNote
import ie.stu.arbiter.ingest.ChapterKind
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.Section
import ie.stu.arbiter.model.TextSpan
import java.nio.file.Path

/**
 * Builds [ManuscriptChapter]s from plain strings for tests. All text is synthetic.
 *
 * ```kotlin
 * val ch = TestChapters.chapter("Renick wiped his brow.\n\nThe tavern was empty.")
 * val sectioned = TestChapters.sectioned(listOf("sec-a" to "First scene.", "sec-b" to "Second scene."))
 * ch.sectionText(ManuscriptChapter.DEFAULT_SECTION_ID)
 * ```
 */
object TestChapters {

    /** Default chapter id used by the helpers. */
    const val DEFAULT_ID: String = "ch-1"

    /**
     * A short synthetic chapter with typographic punctuation (curly quotes, an em dash, an ellipsis) and a
     * scene break, following the [ManuscriptChapter] text conventions.
     */
    val SAMPLE_TEXT: String = listOf(
        "Renick Val wiped the sweat from his forehead and pushed open the tavern door.",
        "“You’re late,” said Mara, not looking up from the ledger. “The caravan left at dawn—without you.”",
        "He sat down heavily. “Then I’ll catch it… eventually.”",
        ManuscriptChapter.SCENE_BREAK,
        "By nightfall Renick was alone on the north road, the forged letter folded inside his coat.",
    ).joinToString(ManuscriptChapter.PARAGRAPH_SEPARATOR)

    /** A [ChapterRef] with test defaults. */
    fun ref(
        id: String = DEFAULT_ID,
        title: String? = null,
        order: Int = 1,
        kind: ChapterKind = ChapterKind.CHAPTER,
    ): ChapterRef = ChapterRef(id = id, title = title, order = order, kind = kind)

    /** Joins [paragraphs] with the paragraph separator. */
    fun paragraphs(vararg paragraphs: String): String = paragraphs.joinToString(ManuscriptChapter.PARAGRAPH_SEPARATOR)

    /** A single-section chapter (section id [ManuscriptChapter.DEFAULT_SECTION_ID]) containing [text]. */
    fun chapter(
        text: String = SAMPLE_TEXT,
        id: String = DEFAULT_ID,
        title: String? = null,
        order: Int = 1,
        kind: ChapterKind = ChapterKind.CHAPTER,
        notes: List<AuthorNote> = emptyList(),
        warnings: List<String> = emptyList(),
        sourceFiles: List<Path> = emptyList(),
        sourceDescription: String = "test: $id",
    ): ManuscriptChapter = ManuscriptChapter.singleSection(
        ref = ref(id, title, order, kind),
        text = text,
        notes = notes,
        sourceFiles = sourceFiles,
        warnings = warnings,
        sourceDescription = sourceDescription,
    )

    /**
     * A chapter made of [sections] (`sectionId to sectionText`, in order), joined with the paragraph separator.
     * Each section's span covers exactly its own text.
     *
     * @param headings optional section headings by section id.
     */
    fun sectioned(
        sections: List<Pair<String, String>>,
        id: String = DEFAULT_ID,
        title: String? = null,
        order: Int = 1,
        notes: List<AuthorNote> = emptyList(),
        warnings: List<String> = emptyList(),
        headings: Map<String, String> = emptyMap(),
        sourceDescription: String = "test: $id",
    ): ManuscriptChapter {
        require(sections.isNotEmpty()) { "at least one section" }
        val text = StringBuilder()
        val built = sections.mapIndexed { i, (sectionId, sectionText) ->
            if (i > 0) text.append(ManuscriptChapter.PARAGRAPH_SEPARATOR)
            val start = text.length
            text.append(sectionText)
            Section(sectionId, TextSpan(start, text.length), headings[sectionId])
        }
        return ManuscriptChapter(
            ref = ref(id, title, order),
            text = text.toString(),
            sections = built,
            notes = notes,
            warnings = warnings,
            sourceDescription = sourceDescription,
        )
    }

    /** The span of the first occurrence of [quote] in [chapter]'s text; fails if absent. */
    fun spanOf(chapter: ManuscriptChapter, quote: String): TextSpan {
        val start = chapter.text.indexOf(quote)
        require(start >= 0) { "'$quote' does not occur in chapter ${chapter.ref.id}" }
        return TextSpan(start, start + quote.length)
    }
}
