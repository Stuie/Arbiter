package ie.stu.arbiter.contracts

import ie.stu.arbiter.contracts.ChapterDeclaration.MatchKind
import ie.stu.arbiter.ingest.ChapterKind
import ie.stu.arbiter.testing.TestChapters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChapterDeclarationTest {

    private val prologue = TestChapters.ref("ch-pro", null, 1, ChapterKind.PROLOGUE)
    private val storm = TestChapters.ref("ch-musykuvn-8x5a", "The Storm", 2)
    private val untitled = TestChapters.ref("ch-untitled", null, 3)
    private val numbered = TestChapters.ref("2", "Second Folder", 4)
    private val chapters = listOf(prologue, storm, untitled, numbered)

    @Test
    fun `matches by id, order number and title`() {
        assertEquals(MatchKind.ID, ChapterDeclaration("ch-musykuvn-8x5a").matchKind(storm))
        assertEquals(MatchKind.ORDER, ChapterDeclaration("2").matchKind(storm))
        assertEquals(MatchKind.ORDER, ChapterDeclaration("02").matchKind(storm))
        assertEquals(MatchKind.TITLE, ChapterDeclaration("The Storm").matchKind(storm))
        assertFalse(ChapterDeclaration("the storm").matches(storm))
        assertFalse(ChapterDeclaration("-2").matches(storm))
        assertFalse(ChapterDeclaration("2.0").matches(storm))
    }

    @Test
    fun `untitled chapters match their display name`() {
        assertTrue(ChapterDeclaration("Chapter 3").matches(untitled))
        assertTrue(ChapterDeclaration("Prologue").matches(prologue))
    }

    @Test
    fun `resolve lists every chapter the value names`() {
        assertEquals(listOf(storm, numbered), ChapterDeclaration("2").resolve(chapters))
        assertEquals(MatchKind.ID, ChapterDeclaration("2").matchKind(numbered))
        assertEquals(emptyList(), ChapterDeclaration("99").resolve(chapters))
    }

    @Test
    fun `suggests a chapter for near misses only`() {
        assertEquals(storm, ChapterDeclaration("the storm").suggestion(chapters))
        assertEquals(storm, ChapterDeclaration("The Strom").suggestion(chapters))
        assertEquals(storm, ChapterDeclaration("ch-musykuvn-8x5b").suggestion(chapters))
        assertNull(ChapterDeclaration("Something else entirely").suggestion(chapters))
    }

    @Test
    fun `describe shows id and display name`() {
        assertEquals("'ch-musykuvn-8x5a' (The Storm)", ChapterDeclaration.describe(storm))
        assertEquals("'ch-untitled' (Chapter 3)", ChapterDeclaration.describe(untitled))
    }
}
