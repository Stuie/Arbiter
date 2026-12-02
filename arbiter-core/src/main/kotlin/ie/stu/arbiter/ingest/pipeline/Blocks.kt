package ie.stu.arbiter.ingest.pipeline

import ie.stu.arbiter.ingest.NoteKind

/** What a [Block] is. */
enum class BlockKind {
    /** A paragraph of prose (may hold line breaks). */
    PARAGRAPH,

    /** A heading inside the chapter; rendered as its own paragraph and, for heading-sectioned sources, starts a section. */
    HEADING,

    /** A scene break; always rendered as `* * *`. */
    SCENE_BREAK,
}

/**
 * One block of a chapter after extraction and before rendering (decision 0201).
 *
 * @property kind paragraph, heading or scene break.
 * @property text the block's text. Inline note anchors (see [NoteAnchors]) mark where notes sat. Ignored for
 *   scene breaks.
 * @property level heading level (1–6) for headings, else 0.
 * @property section index into [ExtractedChapter.sections] when the source assigns sections itself (Neo), or null
 *   when sections follow the headings (every heading starts a section).
 * @property preformatted true when inner whitespace is significant (HTML `pre`, Neo LitRPG boxes) and must not be
 *   collapsed.
 */
data class Block(
    val kind: BlockKind,
    val text: String,
    val level: Int = 0,
    val section: Int? = null,
    val preformatted: Boolean = false,
) {
    companion object {
        /** A scene-break block. */
        fun sceneBreak(section: Int? = null): Block = Block(BlockKind.SCENE_BREAK, "", section = section)
    }
}

/**
 * A section declared by the source, in reading order.
 *
 * @property id the source's id for the section (Neo `sec-…`), or null to let the renderer name it (`main` when
 *   it is the only section, else `section-N`). Unnamed sections without any text are dropped.
 * @property heading the section heading, if the source has one.
 */
data class SectionDecl(val id: String?, val heading: String? = null)

/**
 * A note collected during extraction. Notes whose index appears as an anchor in a block get the anchor's position
 * and section; [sectionId] names the section for unanchored notes (Neo outline cards).
 */
data class PendingNote(val kind: NoteKind, val text: String, val sectionId: String? = null)

/**
 * The output of a source-specific reader, ready for the text rules and rendering.
 *
 * @property blocks blocks in reading order. When [sections] is non-empty every block names its section and section
 *   indices never decrease along the list.
 * @property sections sections declared by the source, or empty to section by headings.
 * @property notes notes, indexed by the anchors in [blocks].
 * @property warnings problems found while reading.
 */
data class ExtractedChapter(
    val blocks: List<Block>,
    val sections: List<SectionDecl> = emptyList(),
    val notes: List<PendingNote> = emptyList(),
    val warnings: List<String> = emptyList(),
)
