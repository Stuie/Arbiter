package ie.stu.arbiter.ingest

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.neo.NeoBook
import ie.stu.arbiter.ingest.neo.NeoChapterReader
import ie.stu.arbiter.ingest.neo.NeoLibrary
import ie.stu.arbiter.ingest.pipeline.IngestPipeline
import ie.stu.arbiter.ingest.pipeline.PendingNote
import ie.stu.arbiter.project.IngestPreset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.nio.file.Path
import kotlin.io.path.isRegularFile

/**
 * Source type `neo`: one book of a Neo library, read-only (plan F22, F28; format in decision 0200).
 *
 * - **Book choice**: [book] is a book folder name (`book-…`), a `book.json` id, or a title (case-insensitive).
 *   With no [book] the library must hold exactly one prose book. Ambiguous or unknown choices fail with the
 *   candidates listed; screenplays are rejected (Arbiter reads prose only).
 * - **Chapters**: Neo's story chapters (`chapter`, `unnumbered`, `prologue`, `epilogue`) in `chapterOrder`;
 *   front and back matter pages and part pages are not chapters. Ids are Neo's chapter ids; titles and kinds as
 *   documented on [NeoBook.chapters].
 * - **Text**: see [NeoChapterReader] — ghost paragraphs never reach the text; placeholders and footnotes become
 *   notes; scene breaks are `* * *`; sections follow Neo's sections.
 * - **Notes**: `chapterNotes[chId]` becomes a chapter-level [NoteKind.OUTLINE_CARD] note and each non-blank
 *   `sectionNotes[chId][*]` an OUTLINE_CARD note for its section; a section note that is not placed in the
 *   chapter applies to the whole chapter, with a warning.
 * - A missing chapter file, or a chapter with no prose, loads as an empty chapter with a warning.
 *
 * Arbiter only ever reads the library: no file in it is created, changed, locked or deleted. The book folder is
 * looked up once and remembered; everything else is re-read on every call.
 *
 * @param libraryRoot the library folder (holding the `book-…` folders).
 * @param book which book; see above.
 * @param pipeline the ingest pipeline (normally the `neo` preset plus configured rules).
 */
class NeoLibrarySource(
    libraryRoot: Path,
    private val book: String? = null,
    private val pipeline: IngestPipeline = IngestPipeline(IngestPreset.NEO),
) : ManuscriptSource {

    private val root: Path = SourceFiles.absolute(libraryRoot)

    @Volatile
    private var bookDir: Path? = null

    /** `neo: <title> (<book folder>)`, or the library and requested book when the book cannot be found. */
    override val description: String
        get() = try {
            describe(meta())
        } catch (e: ArbiterException) {
            "neo: ${book ?: "(no book selected)"} ($root)"
        }

    private fun describe(meta: NeoBook) = "neo: ${meta.title} (${meta.dir})"

    private fun meta(): NeoBook {
        val dir = bookDir
        if (dir != null) {
            val meta = NeoBook.read(dir)
            if (meta.isScreenplay) throw SourceException("'${meta.title}' (${dir.fileName}) is a screenplay; Arbiter verifies prose books only")
            return meta
        }
        val selected = NeoLibrary.select(root, book)
        bookDir = selected.dir
        return selected
    }

    override fun chapters(): List<ChapterRef> = meta().chapters.map { it.ref }

    override fun load(chapterId: String): ManuscriptChapter {
        val meta = meta()
        val chapter = meta.chapters.firstOrNull { it.ref.id == chapterId }
            ?: throw SourceException("No chapter '$chapterId' in ${describe(meta)}")
        val neoId = chapter.neoId
        val file = meta.chapterFile(neoId)
        val html = SourceFiles.readTextOrNull(file)
        val warnings = ArrayList<String>()
        val stickiesFile = meta.dir.resolve(NeoBook.STICKIES_FILE)
        val stickies = readStickies(stickiesFile, warnings)

        val notes = ArrayList<PendingNote>()
        meta.chapterNotes[neoId]?.trim()?.takeIf { it.isNotEmpty() }?.let {
            notes += PendingNote(NoteKind.OUTLINE_CARD, it)
        }
        val sectionNotes = meta.sectionNotes[neoId].orEmpty()
        for (note in sectionNotes) {
            val text = note.text.trim()
            if (text.isNotEmpty()) notes += PendingNote(NoteKind.OUTLINE_CARD, text, sectionId = note.id)
        }
        if (html == null) {
            warnings += "Chapter file ${NeoBook.CHAPTERS_DIR}/$neoId.html is missing; the chapter is treated as empty"
        }
        val extracted = NeoChapterReader.read(html.orEmpty(), sectionNotes.map { it.id }.toSet(), stickies, pipeline, notes)
        val sourceFiles = buildList {
            add(file)
            add(meta.dir.resolve(NeoBook.BOOK_FILE))
            if (stickiesFile.isRegularFile()) add(stickiesFile)
        }
        val rendered = pipeline.render(
            chapter.ref,
            extracted.copy(warnings = warnings + extracted.warnings),
            sourceFiles,
            describe(meta),
        )
        return if (html != null && rendered.text.isEmpty()) {
            rendered.copy(warnings = rendered.warnings + "Chapter '${chapter.ref.displayName}' has no prose yet")
        } else {
            rendered
        }
    }

    /** Sticky-note text by id; a missing file means no stickies, an unreadable one adds a warning. */
    private fun readStickies(file: Path, warnings: MutableList<String>): Map<String, String> {
        val text = try {
            SourceFiles.readTextOrNull(file) ?: return emptyMap()
        } catch (e: ArbiterException) {
            warnings += "${NeoBook.STICKIES_FILE} could not be read; placeholder notes have no text"
            return emptyMap()
        }
        val array = try {
            Json.parseToJsonElement(text) as? JsonArray
        } catch (e: IllegalArgumentException) {
            null
        }
        if (array == null) {
            warnings += "${NeoBook.STICKIES_FILE} is not a list of notes; placeholder notes have no text"
            return emptyMap()
        }
        return array.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val id = (obj["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            id to ((obj["text"] as? JsonPrimitive)?.contentOrNull ?: "")
        }.toMap()
    }

    /**
     * The book folder: `book.json`, `stickies.json` and the `.html` files in `chapters`, minus `.bak`/`.tmp`
     * files, `snapshots` and `Backups`. Before the book is found, the whole library is watched for the same files.
     */
    override fun watchTargets(): List<WatchTarget> {
        val dir = try {
            meta().dir
        } catch (e: ArbiterException) {
            null
        }
        return if (dir != null) {
            listOf(WatchTarget(dir, recursive = true, include = BOOK_INCLUDES, exclude = EXCLUDES))
        } else {
            listOf(WatchTarget(root, recursive = true, include = BOOK_INCLUDES.map { "*/$it" }, exclude = EXCLUDES))
        }
    }

    /**
     * A chapter file affects that chapter; `book.json` may change titles, order and notes of any chapter (null);
     * `stickies.json` affects the chapters its notes belong to; snapshots, backups, `.bak`/`.tmp` files and
     * anything else affect nothing.
     */
    override fun affectedChapters(changedFile: Path): Set<String>? {
        val meta = try {
            meta()
        } catch (e: ArbiterException) {
            return null
        }
        val file = SourceFiles.absolute(changedFile)
        if (!file.startsWith(meta.dir) || file == meta.dir) return emptySet()
        val relative = meta.dir.relativize(file)
        val first = relative.getName(0).toString()
        return when {
            relative.nameCount == 1 && first == NeoBook.BOOK_FILE -> null
            relative.nameCount == 1 && first == NeoBook.STICKIES_FILE -> stickyChapters(meta)
            relative.nameCount == 2 && first == NeoBook.CHAPTERS_DIR -> {
                val name = relative.getName(1).toString()
                if (!name.endsWith(".html")) return emptySet()
                val neoId = name.removeSuffix(".html")
                meta.chapters.filter { it.neoId == neoId }.map { it.ref.id }.toSet()
            }
            else -> emptySet()
        }
    }

    private fun stickyChapters(meta: NeoBook): Set<String>? {
        val text = try {
            SourceFiles.readTextOrNull(meta.dir.resolve(NeoBook.STICKIES_FILE)) ?: return emptySet()
        } catch (e: ArbiterException) {
            return null
        }
        val array = try {
            Json.parseToJsonElement(text) as? JsonArray
        } catch (e: IllegalArgumentException) {
            null
        } ?: return null
        val neoIds = array.mapNotNull { ((it as? JsonObject)?.get("chapterId") as? JsonPrimitive)?.contentOrNull }.toSet()
        return meta.chapters.filter { it.neoId in neoIds }.map { it.ref.id }.toSet()
    }

    private companion object {
        val BOOK_INCLUDES = listOf(NeoBook.BOOK_FILE, NeoBook.STICKIES_FILE, "${NeoBook.CHAPTERS_DIR}/*.html")
        val EXCLUDES = listOf("*.bak", "**/*.bak", "*.tmp", "**/*.tmp", "snapshots/**", "**/snapshots/**", "Backups/**")
    }
}
