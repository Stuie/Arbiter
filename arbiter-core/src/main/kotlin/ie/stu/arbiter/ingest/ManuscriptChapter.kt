package ie.stu.arbiter.ingest

import ie.stu.arbiter.model.TextSpan
import kotlinx.serialization.Serializable
import java.nio.file.Path

/**
 * Identifies a chapter within a manuscript source.
 *
 * @property id stable identifier, unchanged when the chapter is renamed or reordered (Neo chapter id such as
 *   `ch-musykuvn-8x5a`, folder name such as `01`, or a slug of a heading/file name). Keys contracts and cache
 *   entries. Must match [ID_PATTERN]: starts with a letter or digit, then letters, digits, `.`, `_`, `-`
 *   (Unicode letters allowed; no spaces or path separators), so it is safe as a file-name component. Ids are
 *   case-sensitive; consumers that turn ids into file names on case-insensitive file systems must not rely on
 *   case alone to tell two ids apart. Use [slugify] to derive an id from free text.
 * @property title the chapter title shown to the author, or null when the source has none. Sources that
 *   auto-number untitled chapters (Neo) put the generated title (e.g. `Chapter 3`) here.
 * @property order 1-based position in reading order across all chapters of the source, including prologues
 *   and epilogues. Unique within a source.
 * @property kind the chapter kind (Neo `chapterKinds`); [ChapterKind.CHAPTER] by default.
 */
@Serializable
data class ChapterRef(
    val id: String,
    val title: String?,
    val order: Int,
    val kind: ChapterKind = ChapterKind.CHAPTER,
) {
    init {
        require(ID_PATTERN.matches(id)) { "Invalid chapter id '$id': must match ${ID_PATTERN.pattern}" }
        require(order >= 1) { "Chapter order must be >= 1 but was $order (chapter '$id')" }
    }

    /**
     * Name to show the author: the [title] if present, otherwise `Prologue`/`Epilogue` for those kinds,
     * `Chapter <order>` for chapters, and the [id] for other kinds.
     */
    val displayName: String
        get() = title?.takeIf { it.isNotBlank() } ?: when (kind) {
            ChapterKind.PROLOGUE -> "Prologue"
            ChapterKind.EPILOGUE -> "Epilogue"
            ChapterKind.CHAPTER -> "Chapter $order"
            ChapterKind.OTHER -> id
        }

    companion object {
        /** Valid chapter ids. */
        val ID_PATTERN: Regex = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}._-]*")

        /**
         * Derives a valid chapter id from free text (a heading or file name): lower-cases it, replaces every run
         * of characters other than letters and digits with `-`, and trims `-` from both ends. Returns
         * [fallback] when nothing is left. De-duplicating ids within a source is the caller's job.
         */
        fun slugify(text: String, fallback: String = "chapter"): String {
            val slug = text.lowercase()
                .replace(Regex("[^\\p{L}\\p{N}]+"), "-")
                .trim('-')
            return slug.ifEmpty { fallback }
        }
    }
}

/** Kind of chapter, from Neo's `chapterKinds` (other sources use [CHAPTER]). */
@Serializable
enum class ChapterKind { CHAPTER, PROLOGUE, EPILOGUE, OTHER }

/**
 * A contiguous part of a chapter (a Neo section, or the whole chapter for sources without sections).
 *
 * @property id unique within the chapter. Neo: the `data-sec-id` value (`sec-…`); sources without sections
 *   use [ManuscriptChapter.DEFAULT_SECTION_ID].
 * @property span where the section lies in `ManuscriptChapter.text`.
 * @property heading a heading for the section, if the source has one.
 */
data class Section(val id: String, val span: TextSpan, val heading: String? = null)

/**
 * Author material that is **not** prose and is never part of `ManuscriptChapter.text`.
 *
 * @property kind what kind of note this is.
 * @property text the note text, cleaned of markup.
 * @property sectionId the section the note belongs to, or null for a chapter-level note. When non-null it is
 *   always the id of one of the chapter's sections: sources turn notes whose section no longer exists into
 *   chapter-level notes and add a chapter warning.
 * @property position character offset in `ManuscriptChapter.text` where the note was anchored (for example
 *   where a Neo placeholder mark sat), or null when the note has no position.
 */
data class AuthorNote(
    val kind: NoteKind,
    val text: String,
    val sectionId: String? = null,
    val position: Int? = null,
)

/** Kinds of [AuthorNote]. */
enum class NoteKind {
    /** An outline-card note (Neo `chapterNotes`/`sectionNotes`, shown as ghost paragraphs). Becomes an OUTLINE contract. */
    OUTLINE_CARD,

    /** A placeholder left in the prose (Neo `ph-mark` / sticky). Counted and reported, never verified. */
    PLACEHOLDER,

    /** Any other author comment removed from the prose (docx comments, Markdown comments if kept as notes). */
    COMMENT,
}

/**
 * A chapter after ingest: cleaned prose plus structure and the author notes that were removed from it.
 *
 * **Text conventions** (plan §6.1), which every source follows and the verifier relies on:
 * - [text] is the prose with all ingest rules applied and ghost/placeholder/comment material removed;
 *   typography (curly quotes, dashes, ellipses) is preserved exactly as written.
 * - Line endings are `\n`. Paragraphs, headings and scene breaks are separate blocks joined by
 *   [PARAGRAPH_SEPARATOR] (`"\n\n"`). A scene break is the block [SCENE_BREAK] (`"* * *"`).
 * - No trailing whitespace on any line, no leading or trailing blank lines.
 *
 * **Section invariants** (checked on construction):
 * - at least one section; ids unique;
 * - spans are in text order and do not overlap; the first starts at 0 and the last ends at `text.length`;
 * - the text between two consecutive sections is whitespace only (normally the paragraph separator), so a
 *   section's span excludes the separator. Spans may be empty (a section with no prose yet).
 * - every [AuthorNote.sectionId] names one of [sections]; every [AuthorNote.position] is within `0..text.length`.
 *
 * @property ref identity of the chapter.
 * @property text the cleaned prose; see the conventions above.
 * @property sections the chapter's sections; see the invariants above.
 * @property notes author notes removed from the prose (outline cards, placeholders, comments).
 * @property sourceFiles the files the chapter was read from (for watching and display).
 * @property warnings ingest problems worth showing the author (missing chapter file, unterminated
 *   `drop-between` marker, orphaned section note, ...).
 * @property sourceDescription human-readable description of the source, copied into
 *   `ChapterVerificationReport.source`. Sources set it to their `ManuscriptSource.description`.
 */
data class ManuscriptChapter(
    val ref: ChapterRef,
    val text: String,
    val sections: List<Section>,
    val notes: List<AuthorNote> = emptyList(),
    val sourceFiles: List<Path> = emptyList(),
    val warnings: List<String> = emptyList(),
    val sourceDescription: String = sourceFiles.joinToString(", "),
) {
    init {
        require(sections.isNotEmpty()) { "Chapter '${ref.id}' must have at least one section" }
        val ids = HashSet<String>()
        for (s in sections) require(ids.add(s.id)) { "Chapter '${ref.id}' has duplicate section id '${s.id}'" }
        require(sections.first().span.start == 0) {
            "Chapter '${ref.id}': first section must start at 0 but starts at ${sections.first().span.start}"
        }
        require(sections.last().span.end == text.length) {
            "Chapter '${ref.id}': last section must end at text length ${text.length} but ends at " +
                "${sections.last().span.end}"
        }
        for (i in 1 until sections.size) {
            val prev = sections[i - 1].span
            val next = sections[i].span
            require(prev.end <= next.start) {
                "Chapter '${ref.id}': sections '${sections[i - 1].id}' $prev and '${sections[i].id}' $next overlap " +
                    "or are out of order"
            }
            require(text.substring(prev.end, next.start).isBlank()) {
                "Chapter '${ref.id}': text between sections '${sections[i - 1].id}' and '${sections[i].id}' " +
                    "must be whitespace only"
            }
        }
        for (note in notes) {
            require(note.sectionId == null || note.sectionId in ids) {
                "Chapter '${ref.id}': note refers to unknown section '${note.sectionId}'"
            }
            require(note.position == null || note.position in 0..text.length) {
                "Chapter '${ref.id}': note position ${note.position} is outside the text (length ${text.length})"
            }
        }
    }

    /** The section with id [sectionId], or null. */
    fun section(sectionId: String): Section? = sections.firstOrNull { it.id == sectionId }

    /**
     * The text of section [sectionId] (a slice of [text]).
     *
     * @throws NoSuchElementException if the chapter has no such section.
     */
    fun sectionText(sectionId: String): String {
        val section = section(sectionId)
            ?: throw NoSuchElementException("Chapter '${ref.id}' has no section '$sectionId'")
        return section.span.substringOf(text)
    }

    /** Number of words in [text] (runs of letters/digits, allowing inner apostrophes and hyphens). */
    val wordCount: Int get() = WORD.findAll(text).count()

    /** Number of [NoteKind.PLACEHOLDER] notes. */
    val placeholderCount: Int get() = notes.count { it.kind == NoteKind.PLACEHOLDER }

    companion object {
        /** Section id used by sources that have no sections of their own. */
        const val DEFAULT_SECTION_ID: String = "main"

        /** Separator between blocks (paragraphs, headings, scene breaks) in [text]. */
        const val PARAGRAPH_SEPARATOR: String = "\n\n"

        /** The block that represents a scene break in [text]. */
        const val SCENE_BREAK: String = "* * *"

        private val WORD = Regex("[\\p{L}\\p{N}]+(?:['’\\-][\\p{L}\\p{N}]+)*")

        /** A chapter with one section ([DEFAULT_SECTION_ID]) covering all of [text]. */
        fun singleSection(
            ref: ChapterRef,
            text: String,
            notes: List<AuthorNote> = emptyList(),
            sourceFiles: List<Path> = emptyList(),
            warnings: List<String> = emptyList(),
            sourceDescription: String = sourceFiles.joinToString(", "),
        ): ManuscriptChapter = ManuscriptChapter(
            ref = ref,
            text = text,
            sections = listOf(Section(DEFAULT_SECTION_ID, TextSpan(0, text.length))),
            notes = notes,
            sourceFiles = sourceFiles,
            warnings = warnings,
            sourceDescription = sourceDescription,
        )
    }
}
