package ie.stu.arbiter.contracts

import ie.stu.arbiter.ingest.AuthorNote
import ie.stu.arbiter.ingest.NoteKind
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractFormat
import ie.stu.arbiter.model.ContractOrigin
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.testing.TestChapters
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OutlineCardContractSourceTest {

    private val source = OutlineCardContractSource()

    private fun card(text: String, sectionId: String? = null) = AuthorNote(NoteKind.OUTLINE_CARD, text, sectionId)

    @Test
    fun `chapter and section notes become scoped OUTLINE contracts`() {
        val chapter = TestChapters.sectioned(
            listOf("sec-ab12" to "Renick reads the letter.", "sec-cd34" to "He rides north."),
            notes = listOf(
                card("He discovers the forgery", "sec-ab12"),
                card("  Renick decides to leave  "),
                card("He leaves before dawn", "sec-cd34"),
            ),
        )

        val set = source.contractsFor(chapter)

        assertEquals(
            listOf("outline.chapter", "outline.sec-ab12", "outline.sec-cd34"),
            set.contracts.map { it.path.value },
        )
        assertEquals(
            listOf(ContractScope.Chapter, ContractScope.Section("sec-ab12"), ContractScope.Section("sec-cd34")),
            set.contracts.map { it.scope },
        )
        assertEquals("Renick decides to leave", set.contracts.first().description)
        assertTrue(set.contracts.all { it.category == ContractCategory.OUTLINE })
        assertTrue(set.contracts.all { it.origin == ContractOrigin(ContractFormat.OUTLINE_CARD, null, null) })
        assertEquals(listOf("outline cards: test: ch-1"), set.sources)
        assertTrue(set.warnings.isEmpty())
    }

    @Test
    fun `blank notes and other note kinds are skipped`() {
        val chapter = TestChapters.chapter(
            notes = listOf(
                card("   "),
                AuthorNote(NoteKind.PLACEHOLDER, "TK name", position = 0),
                AuthorNote(NoteKind.COMMENT, "fix later"),
            ),
        )

        assertEquals(ContractSet.EMPTY, source.contractsFor(chapter))
    }

    @Test
    fun `several notes for one target get indexed paths`() {
        val chapter = TestChapters.chapter(notes = listOf(card("First"), card("Second"), card("Third", "main"), card("Fourth", "main")))

        assertEquals(
            listOf("outline.chapter", "outline.chapter[1]", "outline.main", "outline.main[1]"),
            source.contractsFor(chapter).contracts.map { it.path.value },
        )
    }

    @Test
    fun `book json among the source files becomes the origin file`() {
        val bookJson = Path.of("library", "book-abc", "book.json")
        val chapter = TestChapters.chapter(notes = listOf(card("Arrive"))).copy(
            sourceFiles = listOf(Path.of("library", "book-abc", "chapters", "ch-1.html"), bookJson),
        )

        val set = source.contractsFor(chapter)

        assertEquals(bookJson.toString(), set.contracts.single().origin?.file)
        assertEquals(listOf("outline cards: $bookJson"), set.sources)
    }

    @Test
    fun `watches nothing and lints nothing`() {
        assertTrue(source.watchTargets().isEmpty())
        assertTrue(source.lint(emptyList()).isEmpty())
        assertEquals(emptySet(), source.affectedChapters(Path.of("book.json"), emptyList()))
    }
}
