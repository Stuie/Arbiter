package ie.stu.arbiter.book

import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.ingest.ChapterKind
import ie.stu.arbiter.testing.TestChapters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChapterSelectionTest {

    // 1 Prologue, 2 The Ferry, 3 Salt and Iron, 4 The Lost Pages, 5 Interlude (other), 6 Chapter 4, 7 Epilogue
    private val chapters = listOf(
        TestChapters.ref("pro", "Prologue", 1, ChapterKind.PROLOGUE),
        TestChapters.ref("ferry", "The Ferry", 2),
        TestChapters.ref("salt", "Salt and Iron", 3),
        TestChapters.ref("lost", "The Lost Pages", 4),
        TestChapters.ref("inter", "Interlude", 5, ChapterKind.OTHER),
        TestChapters.ref("ch4", "Chapter 4", 6),
        TestChapters.ref("epi", null, 7, ChapterKind.EPILOGUE),
    )

    private fun ids(text: String, groups: Map<String, ChapterSelection> = emptyMap()): List<String> =
        ChapterSelection(text).resolve(chapters, groups).chapters.map { it.id }

    private fun problems(text: String, groups: Map<String, ChapterSelection> = emptyMap()) =
        ChapterSelection(text).resolve(chapters, groups).problems

    @Test
    fun `numbers are positions in reading order, the prologue included`() {
        assertEquals(listOf("ferry"), ids("2"))
        assertEquals(listOf("ferry", "lost"), ids("2 and 4"))
        assertEquals(listOf("ferry", "lost"), ids("2, 4"))
        assertEquals(listOf("ferry", "lost"), ids("4 & 2"))
    }

    @Test
    fun `ids and titles match exactly, then ignoring case`() {
        assertEquals(listOf("salt"), ids("salt"))
        assertEquals(listOf("ferry"), ids("The Ferry"))
        assertEquals(listOf("ferry"), ids("the ferry"))
        assertEquals(listOf("epi"), ids("Epilogue"))
    }

    @Test
    fun `a title containing and is read as one title before the list is split`() {
        assertEquals(listOf("salt"), ids("Salt and Iron"))
        assertEquals(listOf("ferry", "salt"), ids("\"Salt and Iron\" and The Ferry"))
    }

    @Test
    fun `ranges of numbers or titles, open ranges, and before and after`() {
        assertEquals(listOf("ferry", "salt", "lost"), ids("2 to 4"))
        assertEquals(listOf("ferry", "salt", "lost"), ids("2..4"))
        assertEquals(listOf("ferry", "salt", "lost"), ids("2-4"))
        assertEquals(listOf("ferry", "salt", "lost"), ids("chapters 2 to 4"))
        assertEquals(listOf("salt", "lost", "inter", "ch4", "epi"), ids("3.."))
        assertEquals(listOf("pro", "ferry"), ids("..2"))
        assertEquals(listOf("ferry", "salt", "lost"), ids("\"The Ferry\" to The Lost Pages"))
        assertEquals(listOf("pro", "ferry"), ids("before Salt and Iron"))
        assertEquals(listOf("inter", "ch4", "epi"), ids("after 4"))
    }

    @Test
    fun `kinds, all, and every chapter`() {
        assertEquals(listOf("pro"), ids("prologue"))
        assertEquals(listOf("pro", "epi"), ids("prologue and the epilogue"))
        assertEquals(chapters.map { it.id }, ids("all"))
        assertEquals(chapters.map { it.id }, ids("every chapter"))
        assertTrue(ChapterSelection("Everywhere").isAll)
    }

    @Test
    fun `groups by name ignoring spaces and case, nested, and a cycle is reported`() {
        val groups = mapOf("act 1" to ChapterSelection("1 to 3"), "Act2" to ChapterSelection("4..5"), "book" to ChapterSelection("act 1, act 2"))
        assertEquals(listOf("pro", "ferry", "salt"), ids("act1", groups))
        assertEquals(listOf("pro", "ferry", "salt", "lost", "inter"), ids("Act 1 and act 2", groups))
        assertEquals(listOf("pro", "ferry", "salt", "lost", "inter"), ids("book", groups))

        val looping = mapOf("a" to ChapterSelection("1 and b"), "b" to ChapterSelection("a"))
        assertEquals(listOf("pro"), ids("a", looping))
        assertTrue(problems("a", looping).any { "includes itself" in it.message })
    }

    @Test
    fun `parts that match nothing are warnings with a did-you-mean and select nothing`() {
        assertEquals(listOf("ferry"), ids("2 and The Lost Page"))
        val problem = problems("2 and The Lost Page").single()
        assertEquals(Severity.WARNING, problem.severity)
        assertTrue("did you mean 'The Lost Pages'" in problem.message, problem.message)

        assertEquals(emptyList(), ids("4 to 2"))
        assertTrue(problems("4 to 2").any { "runs backwards" in it.message && it.severity == Severity.WARNING })
        assertEquals(emptyList(), ids("12"))
    }

    @Test
    fun `a number that may have drifted from a Chapter N title is noted`() {
        // Position 4 is The Lost Pages, while the chapter titled "Chapter 4" is position 6.
        val drift = problems("4").single()
        assertEquals(Severity.INFO, drift.severity)
        assertTrue("position 6" in drift.message, drift.message)
        // Position 6 lands on a chapter titled "Chapter 4".
        assertEquals(Severity.INFO, problems("6").single().severity)
        assertEquals(emptyList(), problems("2"))
        // The title itself is not a number, so it resolves without a note.
        assertEquals(listOf("ch4"), ids("Chapter 4"))
        assertEquals(emptyList(), problems("Chapter 4"))
    }

    @Test
    fun `chapter N falls back to the position when no chapter has that title`() {
        assertEquals(listOf("salt"), ids("chapter 3"))
    }

    @Test
    fun `lists keep quoted items whole`() {
        assertEquals(listOf("a", "\"b, c\"", "d"), ChapterSelection.splitList("a, \"b, c\" and d"))
        assertEquals("2, \"Salt and Iron\"", BookSyntax.joinList(listOf("2", "Salt and Iron")))
    }
}
