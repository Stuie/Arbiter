package ie.stu.arbiter

import ie.stu.arbiter.ingest.ChapterKind
import ie.stu.arbiter.testing.TestChapters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChapterSelectorsTest {

    private val prologue = TestChapters.ref("prologue", null, 1, ChapterKind.PROLOGUE)
    private val one = TestChapters.ref("01", null, 2)
    private val ferry = TestChapters.ref("ch-ferry", "The Ferry", 3)
    private val ferry2 = TestChapters.ref("ch-ferry-2", "The Ferry", 4)
    private val tide = TestChapters.ref("Tide", "Tide", 5)
    private val all = listOf(prologue, one, ferry, ferry2, tide)

    @Test
    fun `no selectors means every chapter`() {
        assertEquals(all, ChapterSelectors.select(all, emptyList()))
    }

    @Test
    fun `ids win, then ids ignoring case, then order numbers, then titles`() {
        assertEquals(one, ChapterSelectors.resolve(all, "01"))
        assertEquals(one, ChapterSelectors.resolve(all, "2"), "order number")
        assertEquals(tide, ChapterSelectors.resolve(all, "tide"), "id ignoring case")
        assertEquals(prologue, ChapterSelectors.resolve(all, " Prologue "), "display name")
        assertEquals(ferry, ChapterSelectors.resolve(all, "CH-FERRY"))
    }

    @Test
    fun `results are in reading order without duplicates`() {
        assertEquals(listOf(prologue, one, tide), ChapterSelectors.select(all, listOf("Tide", "1", "01", "2")))
    }

    @Test
    fun `ambiguous and unknown selectors are ConfigExceptions listing the chapters`() {
        val ambiguous = assertFailsWith<ConfigException> { ChapterSelectors.resolve(all, "the ferry") }
        assertTrue(ambiguous.message!!.contains("ch-ferry-2"), ambiguous.message)
        val unknown = assertFailsWith<ConfigException> { ChapterSelectors.resolve(all, "Epilogue") }
        assertTrue(unknown.message!!.contains("5: Tide (Tide)"), unknown.message)
        assertFailsWith<ConfigException> { ChapterSelectors.resolve(all, "  ") }
        assertFailsWith<ConfigException> { ChapterSelectors.resolve(emptyList(), "1") }
    }
}
