package ie.stu.arbiter.ingest

import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.testing.TestChapters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ManuscriptChapterTest {

    private val ref = ChapterRef("ch-1", null, 1)

    @Test
    fun `single section covers the whole text`() {
        val chapter = ManuscriptChapter.singleSection(ref, "One.\n\nTwo.")

        assertEquals(1, chapter.sections.size)
        assertEquals(ManuscriptChapter.DEFAULT_SECTION_ID, chapter.sections[0].id)
        assertEquals("One.\n\nTwo.", chapter.sectionText(ManuscriptChapter.DEFAULT_SECTION_ID))
    }

    @Test
    fun `empty chapter is valid`() {
        val chapter = ManuscriptChapter.singleSection(ref, "")
        assertEquals("", chapter.sectionText("main"))
        assertEquals(0, chapter.wordCount)
    }

    @Test
    fun `sectioned chapter slices each section`() {
        val chapter = TestChapters.sectioned(listOf("sec-a" to "First scene.", "sec-b" to "Second scene."))

        assertEquals("First scene.\n\nSecond scene.", chapter.text)
        assertEquals("First scene.", chapter.sectionText("sec-a"))
        assertEquals("Second scene.", chapter.sectionText("sec-b"))
        assertNull(chapter.section("sec-c"))
        assertFailsWith<NoSuchElementException> { chapter.sectionText("sec-c") }
    }

    @Test
    fun `sections must start at zero and end at text length`() {
        assertFailsWith<IllegalArgumentException> {
            ManuscriptChapter(ref, "abc", listOf(Section("s", TextSpan(1, 3))))
        }
        assertFailsWith<IllegalArgumentException> {
            ManuscriptChapter(ref, "abc", listOf(Section("s", TextSpan(0, 2))))
        }
        assertFailsWith<IllegalArgumentException> { ManuscriptChapter(ref, "abc", emptyList()) }
    }

    @Test
    fun `gaps between sections may only be whitespace and sections may not overlap`() {
        val text = "aa\n\nbb"
        ManuscriptChapter(ref, text, listOf(Section("a", TextSpan(0, 2)), Section("b", TextSpan(4, 6))))
        ManuscriptChapter(ref, text, listOf(Section("a", TextSpan(0, 4)), Section("b", TextSpan(4, 6))))
        assertFailsWith<IllegalArgumentException> {
            ManuscriptChapter(ref, "aaXbb", listOf(Section("a", TextSpan(0, 2)), Section("b", TextSpan(3, 5))))
        }
        assertFailsWith<IllegalArgumentException> {
            ManuscriptChapter(ref, text, listOf(Section("a", TextSpan(0, 5)), Section("b", TextSpan(4, 6))))
        }
    }

    @Test
    fun `section ids must be unique and empty sections are allowed`() {
        assertFailsWith<IllegalArgumentException> {
            ManuscriptChapter(ref, "ab", listOf(Section("s", TextSpan(0, 1)), Section("s", TextSpan(1, 2))))
        }
        val withEmpty = ManuscriptChapter(ref, "ab", listOf(Section("x", TextSpan(0, 0)), Section("y", TextSpan(0, 2))))
        assertEquals("", withEmpty.sectionText("x"))
    }

    @Test
    fun `notes must refer to existing sections and lie within the text`() {
        val ok = AuthorNote(NoteKind.OUTLINE_CARD, "card", sectionId = "main")
        ManuscriptChapter.singleSection(ref, "abc", notes = listOf(ok, AuthorNote(NoteKind.PLACEHOLDER, "TK", position = 3)))
        assertFailsWith<IllegalArgumentException> {
            ManuscriptChapter.singleSection(ref, "abc", notes = listOf(AuthorNote(NoteKind.OUTLINE_CARD, "x", sectionId = "gone")))
        }
        assertFailsWith<IllegalArgumentException> {
            ManuscriptChapter.singleSection(ref, "abc", notes = listOf(AuthorNote(NoteKind.PLACEHOLDER, "x", position = 4)))
        }
    }

    @Test
    fun `word and placeholder counts`() {
        val chapter = ManuscriptChapter.singleSection(
            ref,
            "“You’re late,” said Mara — well-known.\n\n* * *\n\nDone 42.",
            notes = listOf(AuthorNote(NoteKind.PLACEHOLDER, "name?"), AuthorNote(NoteKind.OUTLINE_CARD, "card")),
        )
        // You're, late, said, Mara, well-known, Done, 42
        assertEquals(7, chapter.wordCount)
        assertEquals(1, chapter.placeholderCount)
    }

    @Test
    fun `source description defaults to the source files`() {
        val chapter = ManuscriptChapter.singleSection(ref, "x", sourceFiles = listOf(java.nio.file.Path.of("a.md")))
        assertEquals("a.md", chapter.sourceDescription)
    }

    @Test
    fun `sample text follows the text conventions`() {
        val chapter = TestChapters.chapter()
        assertEquals(false, chapter.text.lines().any { it != it.trimEnd() })
        assertEquals(true, chapter.text.contains("\n\n* * *\n\n"))
    }
}
