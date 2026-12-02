package ie.stu.arbiter.watch

import ie.stu.arbiter.testing.TestChapters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AffectedChaptersTest {

    private val all = AffectedChapters.All
    private fun only(vararg ids: String) = AffectedChapters.Only(ids.toSet())

    @Test
    fun `of maps a source's null to All and a set to Only`() {
        assertEquals(all, AffectedChapters.of(null))
        assertEquals(only("a", "b"), AffectedChapters.of(listOf("a", "b", "a")))
        assertTrue(AffectedChapters.of(emptySet()).isEmpty())
    }

    @Test
    fun `plus is a union in which All absorbs everything`() {
        assertEquals(only("a", "b"), only("a") + only("b"))
        assertEquals(only("a"), only("a") + AffectedChapters.NONE)
        assertEquals(all, only("a") + all)
        assertEquals(all, all + only("a"))
        assertEquals(all, AffectedChapters.NONE + all)
    }

    @Test
    fun `contains and isEmpty`() {
        assertTrue("x" in all)
        assertFalse(all.isEmpty())
        assertTrue("a" in only("a"))
        assertFalse("b" in only("a"))
        assertTrue(AffectedChapters.NONE.isEmpty())
    }

    @Test
    fun `select keeps reading order and drops chapters that no longer exist`() {
        val chapters = listOf(TestChapters.ref("one", order = 1), TestChapters.ref("two", order = 2), TestChapters.ref("three", order = 3))
        assertEquals(chapters, all.select(chapters))
        assertEquals(listOf(chapters[0], chapters[2]), only("three", "one", "deleted").select(chapters))
        assertEquals(emptyList(), AffectedChapters.NONE.select(chapters))
    }
}
