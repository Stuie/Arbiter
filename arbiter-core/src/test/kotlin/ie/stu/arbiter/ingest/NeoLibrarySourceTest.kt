package ie.stu.arbiter.ingest

import ie.stu.arbiter.FileReadException
import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.pipeline.IngestPipeline
import ie.stu.arbiter.project.IngestPreset
import ie.stu.arbiter.project.IngestRule
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NeoLibrarySourceTest {

    @TempDir
    lateinit var tmp: Path

    private val library: Path = IngestFixtures.path("neo-library")
    private val saltRoad = NeoLibrarySource(library, "The Salt Road")
    private val winterLedger = NeoLibrarySource(library, "winter ledger")
    private val saltDir = library.resolve("book-the-salt-road-mf3k2a1-x9q2b")

    private fun allChapters(source: NeoLibrarySource) = source.chapters().map { source.load(it.id) }

    @Test
    fun `chapters follow Neo's order, titles, numbering and kinds, skipping front matter and part pages`() {
        assertEquals(
            listOf(
                ChapterRef("ch-mf3k2b1-prol", "Before the Tide", 1, ChapterKind.PROLOGUE),
                ChapterRef("ch-mf3k2b2-ferr", "The Ferry", 2, ChapterKind.CHAPTER),
                ChapterRef("ch-mf3k2b3-untl", "Chapter 2", 3, ChapterKind.CHAPTER),
                ChapterRef("ch-mf3k2b4-miss", "The Lost Pages", 4, ChapterKind.CHAPTER),
                ChapterRef("ch-mf3k2b6-unnm", "Interlude: Gulls", 5, ChapterKind.CHAPTER),
                ChapterRef("ch-mf3k2b7-tide", "Chapter 4", 6, ChapterKind.CHAPTER),
                ChapterRef("ch-mf3k2b8-epil", null, 7, ChapterKind.EPILOGUE),
            ),
            saltRoad.chapters(),
        )
    }

    @Test
    fun `NEO 1_0 prologue role and restartNumbering after a part page are honoured`() {
        assertEquals(
            listOf(
                ChapterRef("ch-mg7p1r0-open", null, 1, ChapterKind.PROLOGUE),
                ChapterRef("ch-mg7p1r1-snow", "Chapter 1", 2, ChapterKind.CHAPTER),
                ChapterRef("ch-mg7p1r3-thaw", "Chapter 1", 3, ChapterKind.CHAPTER),
            ),
            winterLedger.chapters(),
        )
    }

    @Test
    fun `ghost paragraphs and never-read files never reach any chapter`() {
        for (source in listOf(saltRoad, winterLedger)) {
            for (chapter in allChapters(source)) {
                val everything = listOf(chapter.text, chapter.ref.title.orEmpty()) +
                    chapter.notes.map { it.text } + chapter.warnings + chapter.sections.mapNotNull { it.heading }
                for (part in everything) {
                    assertFalse("GHOSTLEAK" in part, "ghost text leaked into ${chapter.ref.id}: $part")
                }
            }
        }
    }

    @Test
    fun `the ferry chapter keeps typography, drops markers and records sections and notes`() {
        val chapter = saltRoad.load("ch-mf3k2b2-ferr")
        val expected = listOf(
            "“Two crowns,” said the ferryman, “and not a copper less.”",
            "Ilse counted the coins twice—once for him, once for herself—and climbed aboard the flat boat.",
            "The water smelled of iron… and of something older.",
            ManuscriptChapter.SCENE_BREAK,
            "The ferry nosed into Saltmere at dusk. Home, she thought, and didn’t believe it.",
            "A gull screamed over the pier. Somewhere a bell answered.",
        ).joinToString(ManuscriptChapter.PARAGRAPH_SEPARATOR)
        assertEquals(expected, chapter.text)

        val text = chapter.text
        val breakAt = text.indexOf(ManuscriptChapter.SCENE_BREAK)
        assertEquals(
            listOf(
                Section("sec-mf3k2c1aaa", ie.stu.arbiter.model.TextSpan(0, breakAt - 2)),
                Section("sec-mf3k2c2bbb", ie.stu.arbiter.model.TextSpan(breakAt - 2, breakAt - 2)),
                Section("sec-mf3k2c3ccc", ie.stu.arbiter.model.TextSpan(breakAt, text.length)),
            ),
            chapter.sections,
        )

        val outline = chapter.notes.filter { it.kind == NoteKind.OUTLINE_CARD }
        assertEquals(
            listOf(
                AuthorNote(NoteKind.OUTLINE_CARD, "Ilse crosses the estuary and first sees the salt works."),
                AuthorNote(NoteKind.OUTLINE_CARD, "Ilse bargains with the ferryman.", "sec-mf3k2c1aaa"),
                AuthorNote(NoteKind.OUTLINE_CARD, "Ilse confesses the forged manifest to Captain Orrin.", "sec-mf3k2c2bbb"),
                AuthorNote(NoteKind.OUTLINE_CARD, "The ferry lands at Saltmere.", "sec-mf3k2c3ccc"),
            ),
            outline,
        )

        val placeholders = chapter.notes.filter { it.kind == NoteKind.PLACEHOLDER }
        assertEquals(2, placeholders.size)
        assertEquals("Check the fare against chapter one.", placeholders[0].text)
        assertEquals("sec-mf3k2c1aaa", placeholders[0].sectionId)
        assertEquals(text.indexOf("aboard") + "aboard".length, placeholders[0].position)
        assertEquals("", placeholders[1].text, "a flag without a sticky note has no text")
        assertEquals("sec-mf3k2c3ccc", placeholders[1].sectionId)
        assertEquals(text.indexOf(" Somewhere"), placeholders[1].position)

        val footnote = chapter.notes.single { it.kind == NoteKind.COMMENT }
        assertEquals("Footnote: Saltmere water was famously red.", footnote.text)
        assertEquals(text.indexOf("older.") + "older.".length, footnote.position)
        assertEquals(emptyList(), chapter.warnings)
        assertEquals(
            listOf(saltDir.resolve("chapters/ch-mf3k2b2-ferr.html"), saltDir.resolve("book.json"), saltDir.resolve("stickies.json"))
                .map { it.toAbsolutePath().normalize() },
            chapter.sourceFiles,
        )
        assertTrue(chapter.sourceDescription.startsWith("neo: The Salt Road ("))
    }

    @Test
    fun `a ghost first section leaves no leading scene break and an orphaned section note becomes chapter-level`() {
        val chapter = saltRoad.load("ch-mf3k2b3-untl")
        assertEquals(
            listOf(
                "Morning came up grey over the salt pans, and the workers were already singing.",
                "[ Saltmere Ledger ]    Day 3",
                "Salt for the living,\nsalt for the dead.",
            ).joinToString(ManuscriptChapter.PARAGRAPH_SEPARATOR),
            chapter.text,
        )
        assertEquals(listOf("sec-mf3k2d1ddd", "sec-mf3k2d2eee"), chapter.sections.map { it.id })
        assertEquals(0, chapter.sections[0].span.length)
        assertEquals(chapter.text.length, chapter.sections[1].span.length)
        val orphan = chapter.notes.single { it.text == "The salt workers strike." }
        assertNull(orphan.sectionId)
        assertEquals(
            listOf("Note for section 'sec-mf3k2d9zzz' has no matching section in the chapter text; it applies to the whole chapter"),
            chapter.warnings,
        )
        assertFalse(chapter.notes.any { it.text.isBlank() && it.kind == NoteKind.OUTLINE_CARD }, "blank chapter note skipped")
    }

    @Test
    fun `missing and empty chapter files give empty chapters with warnings`() {
        val missing = saltRoad.load("ch-mf3k2b4-miss")
        assertEquals("", missing.text)
        assertEquals(listOf("Chapter file chapters/ch-mf3k2b4-miss.html is missing; the chapter is treated as empty"), missing.warnings)

        val empty = saltRoad.load("ch-mf3k2b7-tide")
        assertEquals("", empty.text)
        assertEquals(listOf("Chapter 'Chapter 4' has no prose yet"), empty.warnings)
    }

    @Test
    fun `scene breaks without section ids become numbered sections`() {
        val epilogue = saltRoad.load("ch-mf3k2b8-epil")
        assertEquals(
            "Years later the road was paved, and nobody spoke of the ferry.\n\n* * *\n\nBut the salt remembered.",
            epilogue.text,
        )
        assertEquals(listOf("section-1", "section-2"), epilogue.sections.map { it.id })
        assertEquals(epilogue.text.indexOf("* * *"), epilogue.sections[1].span.start)
    }

    @Test
    fun `nested paragraphs, missing stickies and legacy books load`() {
        assertEquals(
            "The river broke on a Tuesday.\n\nNested paragraph inside a pasted div.",
            winterLedger.load("ch-mg7p1r3-thaw").text,
        )
        val snow = winterLedger.load("ch-mg7p1r1-snow")
        assertEquals(
            "Tomas opened the ledger—its spine cracked like ice—and read the first line twice.\n\nNothing balanced.",
            snow.text,
        )
        val placeholder = snow.notes.single { it.kind == NoteKind.PLACEHOLDER }
        assertEquals(snow.text.length, placeholder.position)
        assertFalse(snow.sourceFiles.any { it.fileName.toString() == "stickies.json" })
    }

    @Test
    fun `books are selected by title, id or folder name, case-insensitively`() {
        for (selector in listOf("The Salt Road", "the salt road", "book-the-salt-road-mf3k2a1-x9q2b")) {
            assertEquals("ch-mf3k2b1-prol", NeoLibrarySource(library, selector).chapters().first().id, selector)
        }
        assertEquals(winterLedger.chapters(), NeoLibrarySource(saltDir.resolveSibling("book-winter-ledger-mg7p1q2-k4m8n")).chapters())
    }

    @Test
    fun `unknown, ambiguous and screenplay books are clear errors`() {
        val unknown = assertFailsWith<SourceException> { NeoLibrarySource(library, "Nonesuch").chapters() }
        assertTrue("The Salt Road" in unknown.message.orEmpty() && "Winter Ledger" in unknown.message.orEmpty(), unknown.message)

        val ambiguous = assertFailsWith<SourceException> { NeoLibrarySource(library).chapters() }
        assertTrue("source.book" in ambiguous.message.orEmpty(), ambiguous.message)

        val screenplay = assertFailsWith<SourceException> { NeoLibrarySource(library, "Harbour Lights").chapters() }
        assertTrue("screenplay" in screenplay.message.orEmpty(), screenplay.message)

        assertFailsWith<SourceException> { saltRoad.load("ch-mf3k2b5-part") }
        assertFailsWith<SourceException> { saltRoad.load("nope") }
    }

    @Test
    fun `a library with one prose book needs no selector`() {
        val lib = tmp.resolve("lib")
        IngestFixtures.copy("neo-library/book-winter-ledger-mg7p1q2-k4m8n", lib.createDirectories())
        IngestFixtures.copy("neo-library/book-harbour-lights-mh2s9t3-p0q1r", lib)
        assertEquals(winterLedger.chapters(), NeoLibrarySource(lib).chapters())
    }

    @Test
    fun `a missing library or broken book json is a source error`() {
        assertFailsWith<SourceException> { NeoLibrarySource(tmp.resolve("absent")).chapters() }
        val book = tmp.resolve("lib/book-broken").createDirectories()
        book.resolve("book.json").writeText("{ not json")
        val error = runCatching { NeoLibrarySource(book).chapters() }.exceptionOrNull()
        assertTrue(error is SourceException || error is FileReadException, "got $error")
    }

    @Test
    fun `watch targets cover the book files but not backups, snapshots or temp files`() {
        val target = saltRoad.watchTargets().single()
        assertTrue(target.matches(saltDir.resolve("book.json")))
        assertTrue(target.matches(saltDir.resolve("stickies.json")))
        assertTrue(target.matches(saltDir.resolve("chapters/ch-mf3k2b2-ferr.html")))
        assertFalse(target.matches(saltDir.resolve("chapters/ch-mf3k2b2-ferr.html.bak")))
        assertFalse(target.matches(saltDir.resolve("book.json.bak")))
        assertFalse(target.matches(saltDir.resolve("chapters/ch-mf3k2b2-ferr.html.tmp")))
        assertFalse(target.matches(saltDir.resolve("snapshots/2026-11-20T18-00-00Z-auto-3-1180-qz7k/ch-mf3k2b2-ferr.html")))
        assertFalse(target.matches(saltDir.resolve("darlings.json")))
        assertFalse(target.matches(library.resolve("Backups/README.txt")))
    }

    @Test
    fun `affected chapters follow the changed file`() {
        assertEquals(setOf("ch-mf3k2b2-ferr"), saltRoad.affectedChapters(saltDir.resolve("chapters/ch-mf3k2b2-ferr.html")))
        assertNull(saltRoad.affectedChapters(saltDir.resolve("book.json")))
        assertEquals(setOf("ch-mf3k2b2-ferr"), saltRoad.affectedChapters(saltDir.resolve("stickies.json")))
        assertEquals(emptySet(), saltRoad.affectedChapters(saltDir.resolve("chapters/ch-mf3k2b5-part.html")))
        assertEquals(emptySet(), saltRoad.affectedChapters(saltDir.resolve("chapters/ch-mf3k2b2-ferr.html.bak")))
        assertEquals(emptySet(), saltRoad.affectedChapters(saltDir.resolve("snapshots/x/ch-mf3k2b2-ferr.html")))
        assertEquals(emptySet(), saltRoad.affectedChapters(library.resolve("book-winter-ledger-mg7p1q2-k4m8n/book.json")))
    }

    @Test
    fun `configured rules run after the neo preset`() {
        val source = NeoLibrarySource(
            library,
            "The Salt Road",
            IngestPipeline(IngestPreset.NEO, listOf(IngestRule.DropElements("em"), IngestRule.Replace("crowns", "shillings"))),
        )
        val text = source.load("ch-mf3k2b2-ferr").text
        assertTrue("“Two shillings,”" in text, text)
        assertTrue("dusk. , she thought" in text, text)
    }

    @Test
    fun `the description names the book`() {
        assertTrue(saltRoad.description.startsWith("neo: The Salt Road ("), saltRoad.description)
    }
}
