package ie.stu.arbiter.ingest

import ie.stu.arbiter.FileReadException
import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.pipeline.IngestPipeline
import ie.stu.arbiter.project.IngestPreset
import ie.stu.arbiter.project.IngestRule
import ie.stu.arbiter.project.SplitMode
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocxManuscriptSourceTest {

    @TempDir
    lateinit var tmp: Path

    private fun novel(): Path {
        val b = DocxBuilder()
        b.paragraph("The Docx Novel", "Title")
        b.paragraph("Front matter text.")
        b.heading(1, "Chapter One")
        b.raw("<w:p>${DocxBuilder.run("“Hello,” she said")}${b.comment("Check this line")}${DocxBuilder.run(" — and left.")}</w:p>")
        b.raw(
            "<w:p><w:r><w:t xml:space=\"preserve\">Kept </w:t></w:r>" +
                "<w:del w:id=\"90\" w:author=\"A\"><w:r><w:delText>DELETED-TEXT </w:delText></w:r></w:del>" +
                "<w:ins w:id=\"91\" w:author=\"A\"><w:r><w:t>inserted</w:t></w:r></w:ins>" +
                "<w:r><w:rPr><w:vanish/></w:rPr><w:t>HIDDEN-TEXT</w:t></w:r>" +
                "<w:r><w:instrText>PAGE-FIELD-CODE</w:instrText></w:r>" +
                "<w:r><w:t>.</w:t></w:r></w:p>",
        )
        b.heading(2, "A Scene")
        b.raw("<w:p>${DocxBuilder.run("Line one")}<w:r><w:br/><w:t>line two</w:t></w:r>${b.footnote("A footnote.")}</w:p>")
        b.paragraph("***")
        b.paragraph("After break.")
        b.heading(1, "Chapter Two")
        b.raw("<w:tbl><w:tr><w:tc><w:p>${DocxBuilder.run("In a table.")}</w:p></w:tc></w:tr></w:tbl>")
        b.paragraph("Chapter Three", "ChapterTitle")
        b.raw("<w:p><w:pPr><w:pStyle w:val=\"Normal\"/></w:pPr>${DocxBuilder.run("Tab")}<w:r><w:tab/><w:t>bed.</w:t></w:r></w:p>")
        b.paragraph("Kapitel Vier", "Kapitel")
        b.raw("<w:p><w:pPr><w:outlineLvl w:val=\"0\"/></w:pPr>${DocxBuilder.run("Epilogue")}</w:p>")
        b.paragraph("The end.")
        return b.write(tmp.resolve("novel.docx"))
    }

    @Test
    fun `heading styles, custom styles based on headings and outline levels split chapters`() {
        val source = DocxManuscriptSource(novel())
        assertEquals(
            listOf(
                ChapterRef("chapter-one", "Chapter One", 1),
                ChapterRef("chapter-two", "Chapter Two", 2),
                ChapterRef("chapter-three", "Chapter Three", 3),
                ChapterRef("kapitel-vier", "Kapitel Vier", 4),
                ChapterRef("epilogue", "Epilogue", 5, ChapterKind.EPILOGUE),
            ),
            source.chapters(),
        )
        assertTrue(source.description.startsWith("docx: "))
    }

    @Test
    fun `tracked deletions, hidden text and field codes are dropped, insertions kept, comments become notes`() {
        val chapter = DocxManuscriptSource(novel()).load("chapter-one")
        assertEquals(
            listOf(
                "“Hello,” she said — and left.",
                "Kept inserted.",
                "A Scene",
                "Line one\nline two",
                ManuscriptChapter.SCENE_BREAK,
                "After break.",
            ).joinToString(ManuscriptChapter.PARAGRAPH_SEPARATOR),
            chapter.text,
        )
        assertFalse("DELETED" in chapter.text || "HIDDEN" in chapter.text || "FIELD" in chapter.text)
        assertEquals(listOf("section-1", "a-scene"), chapter.sections.map { it.id })
        assertEquals(
            listOf(
                AuthorNote(NoteKind.COMMENT, "Check this line", "section-1", chapter.text.indexOf(" — and left.")),
                AuthorNote(NoteKind.COMMENT, "Footnote: A footnote.", "a-scene", chapter.text.indexOf("line two") + "line two".length),
            ),
            chapter.notes,
        )
        assertEquals(listOf("6 words before the first chapter heading are not part of any chapter"), chapter.warnings)
    }

    @Test
    fun `tables and tabs are read`() {
        val source = DocxManuscriptSource(novel())
        assertEquals("In a table.", source.load("chapter-two").text)
        assertEquals("Tab bed.", source.load("chapter-three").text, "tabs collapse like other whitespace")
    }

    @Test
    fun `heading2 split reports text under level-1 headings`() {
        val source = DocxManuscriptSource(novel(), SplitMode.HEADING2)
        assertEquals(listOf("a-scene"), source.chapters().map { it.id })
        val chapter = source.load("a-scene")
        assertEquals("Line one\nline two\n\n* * *\n\nAfter break.", chapter.text)
        assertTrue(chapter.warnings.any { it.startsWith("6 words before the first chapter heading") }, chapter.warnings.toString())
        assertTrue(chapter.warnings.any { it.endsWith("under 'Chapter Two' are not part of any chapter") }, chapter.warnings.toString())
    }

    @Test
    fun `pattern split matches paragraph text`() {
        val source = DocxManuscriptSource(novel(), SplitMode.PATTERN, Regex("^Chapter (One|Two)$"))
        assertEquals(listOf("chapter-one", "chapter-two"), source.chapters().map { it.id })
        assertTrue(source.load("chapter-two").text.startsWith("In a table.\n\nChapter Three"))
    }

    @Test
    fun `preset none keeps tracked deletions as text`() {
        val source = DocxManuscriptSource(novel(), pipeline = IngestPipeline(IngestPreset.NONE))
        assertTrue("DELETED-TEXT" in source.load("chapter-one").text)
    }

    @Test
    fun `configured element rules apply to the Word paragraphs`() {
        val b = DocxBuilder()
        b.heading(1, "One")
        b.paragraph("Keep me.")
        b.paragraph("Drop this note to self.", "AuthorNote")
        val file = b.write(tmp.resolve("styled.docx"))
        val source = DocxManuscriptSource(file, pipeline = IngestPipeline(IngestPreset.DOCX, listOf(IngestRule.DropElements("p.AuthorNote"))))
        assertEquals("Keep me.", source.load("one").text)
    }

    @Test
    fun `an empty heading paragraph (a page break) starts no chapter`() {
        val b = DocxBuilder()
        b.heading(1, "Chapter One")
        b.paragraph("First body.")
        b.raw("<w:p><w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr><w:r><w:br w:type=\"page\"/></w:r></w:p>")
        b.heading(1, "Chapter Two")
        b.paragraph("Second body.")
        val source = DocxManuscriptSource(b.write(tmp.resolve("breaks.docx")))
        assertEquals(
            listOf(ChapterRef("chapter-one", "Chapter One", 1), ChapterRef("chapter-two", "Chapter Two", 2)),
            source.chapters(),
        )
        assertEquals("First body.", source.load("chapter-one").text)
        assertEquals("Second body.", source.load("chapter-two").text)
    }

    @Test
    fun `chapter titles and ids leave out tracked deletions and hidden text`() {
        val b = DocxBuilder()
        b.raw(
            "<w:p><w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr>${DocxBuilder.run("Chapter ")}" +
                "<w:del w:id=\"80\" w:author=\"A\"><w:r><w:delText>One</w:delText></w:r></w:del>" +
                "<w:ins w:id=\"81\" w:author=\"A\"><w:r><w:t>Two</w:t></w:r></w:ins>" +
                "<w:r><w:rPr><w:vanish/></w:rPr><w:t>SECRET</w:t></w:r></w:p>",
        )
        b.paragraph("Body.")
        val file = b.write(tmp.resolve("tracked.docx"))
        assertEquals(listOf(ChapterRef("chapter-two", "Chapter Two", 1)), DocxManuscriptSource(file).chapters())
        assertEquals(
            listOf("chapter-two"),
            DocxManuscriptSource(file, SplitMode.PATTERN, Regex("^Chapter Two$")).chapters().map { it.id },
            "the split pattern sees the cleaned text",
        )
    }

    @Test
    fun `a document without headings is one chapter named after the file`() {
        val file = DocxBuilder().paragraph("Only prose.").write(tmp.resolve("Flat Draft.docx"))
        val source = DocxManuscriptSource(file)
        assertEquals(listOf(ChapterRef("flat-draft", null, 1)), source.chapters())
        assertEquals("Only prose.", source.load("flat-draft").text)
    }

    @Test
    fun `missing and invalid files are errors`() {
        assertFailsWith<FileReadException> { DocxManuscriptSource(tmp.resolve("none.docx")).chapters() }
        val bogus = tmp.resolve("bogus.docx").apply { writeText("not a zip") }
        assertFailsWith<SourceException> { DocxManuscriptSource(bogus).chapters() }
        assertFailsWith<SourceException> { DocxManuscriptSource(novel()).load("nope") }
    }

    @Test
    fun `watch target is the file and any change affects every chapter`() {
        val file = novel()
        val source = DocxManuscriptSource(file)
        assertTrue(source.watchTargets().single().matches(file))
        assertNull(source.affectedChapters(file))
        assertEquals(emptySet(), source.affectedChapters(tmp.resolve("~\$novel.docx")))
    }
}
