package ie.stu.arbiter.book

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookSyntaxTest {

    private fun range(text: String): CountRange = assertIs<BookSyntax.Parsed.Ok<CountRange>>(BookSyntax.range(text)).value

    private fun bad(text: String): String = assertIs<BookSyntax.Parsed.Bad>(BookSyntax.range(text)).message

    @Test
    fun `ranges in every written form`() {
        assertEquals(CountRange(80_000, 95_000), range("80000..95000"))
        assertEquals(CountRange(80_000, 95_000), range("80,000 to 95,000"))
        assertEquals(CountRange(80_000, 95_000), range("80k-95k"))
        assertEquals(CountRange(80_000, 95_000), range("80k – 95k"))
        assertEquals(CountRange(1_500, 2_000), range("1.5k to 2k"))
        assertEquals(CountRange(max = 6_000), range("..6000"))
        assertEquals(CountRange(max = 6_000), range("at most 6,000"))
        assertEquals(CountRange(max = 10), range("up to 10"))
        assertEquals(CountRange(max = 10), range("no more than 10"))
        assertEquals(CountRange(max = 3), range("3 or fewer"))
        assertEquals(CountRange(min = 2_000), range("2000.."))
        assertEquals(CountRange(min = 2_000), range("at least 2,000"))
        assertEquals(CountRange(min = 4), range("4 or more"))
        assertEquals(CountRange(22, 22), range("22"))
        assertEquals(CountRange(22, 22), range("exactly 22"))
        assertEquals(CountRange(max = 10), range("At most 10."))
    }

    @Test
    fun `bad ranges say what to write`() {
        assertTrue("is not a count" in bad("lots"))
        assertTrue("minimum above its maximum" in bad("95,000 to 80,000"))
        assertTrue("is not a count" in bad("1.5 to 2"))
    }

    @Test
    fun `ranges describe themselves for people`() {
        assertEquals("80,000 to 95,000", CountRange(80_000, 95_000).describe())
        assertEquals("80,000–95,000", CountRange(80_000, 95_000).compact())
        assertEquals("at most 6,000", CountRange(max = 6_000).describe())
        assertEquals("at least 2,000", CountRange(min = 2_000).describe())
        assertEquals("exactly 22", CountRange(22, 22).describe())
        assertTrue(CountRange(min = 10).meetsMin(10))
        assertTrue(!CountRange(max = 10).withinMax(11))
    }

    @Test
    fun `placement headings`() {
        assertEquals(Placement.EVERYWHERE, BookSyntax.placementHeading("Everywhere"))
        assertEquals(Placement.EVERYWHERE, BookSyntax.placementHeading("In every chapter"))
        assertEquals(Placement.Each(ChapterSelection("2 and 4")), BookSyntax.placementHeading("In 2 and 4"))
        assertEquals(Placement.Each(ChapterSelection("act 2")), BookSyntax.placementHeading("Only in act 2:"))
        assertEquals(Placement.Somewhere(ChapterSelection("10 to 14")), BookSyntax.placementHeading("Somewhere in 10 to 14"))
        assertEquals(Placement.Somewhere(ChapterSelection.ALL), BookSyntax.placementHeading("Somewhere"))
        assertEquals(Placement.FirstIn(ChapterSelection("\"The Reckoning\"")), BookSyntax.placementHeading("First in \"The Reckoning\""))
        assertEquals(Placement.Each(ChapterSelection("Before 18")), BookSyntax.placementHeading("Before 18"))
        assertEquals(Placement.AtLeast(4, ChapterSelection.ALL), BookSyntax.placementHeading("In at least 4 chapters"))
        assertEquals(Placement.AtLeast(2, ChapterSelection("act 2")), BookSyntax.placementHeading("In at least 2 of act 2"))
        assertEquals(Placement.AtMost(1, ChapterSelection.ALL), BookSyntax.placementHeading("In at most 1 chapter"))
        assertEquals(Placement.Every(3, ChapterSelection("act 2 and act 3")), BookSyntax.placementHeading("Every 3 chapters in act 2 and act 3"))
        assertNull(BookSyntax.placementHeading("Renick"))
        assertNull(BookSyntax.placementHeading("Protagonist"))
    }

    @Test
    fun `placements describe themselves`() {
        assertEquals("every chapter", Placement.EVERYWHERE.describe())
        assertEquals("in 2 and 4", Placement.Each(ChapterSelection("2 and 4")).describe())
        assertEquals("before 18", Placement.Each(ChapterSelection("before 18")).describe())
        assertEquals("somewhere in act 2", Placement.Somewhere(ChapterSelection("act 2")).describe())
        assertEquals("in at most 1 chapter", Placement.AtMost(1, ChapterSelection.ALL).describe())
        assertEquals("every 3 chapters in act 2", Placement.Every(3, ChapterSelection("act 2")).describe())
    }

    @Test
    fun `yaml placement keys`() {
        fun ok(vararg options: Pair<String, String>) = assertIs<BookSyntax.Parsed.Ok<Placement>>(BookSyntax.placementKeys(mapOf(*options))).value
        fun bad(vararg options: Pair<String, String>) = assertIs<BookSyntax.Parsed.Bad>(BookSyntax.placementKeys(mapOf(*options))).message

        assertEquals(Placement.EVERYWHERE, ok())
        assertEquals(Placement.Each(ChapterSelection("2, 4")), ok("in" to "2, 4"))
        assertEquals(Placement.Each(ChapterSelection("before 18")), ok("before" to "18"))
        assertEquals(Placement.Somewhere(ChapterSelection("act2")), ok("somewhere_in" to "act2"))
        assertEquals(Placement.FirstIn(ChapterSelection("The Reckoning")), ok("first_in" to "The Reckoning"))
        assertEquals(Placement.AtLeast(2, ChapterSelection("act2")), ok("at_least" to "2", "in" to "act2"))
        assertEquals(Placement.AtMost(1, ChapterSelection.ALL), ok("at_most" to "1"))
        assertEquals(Placement.Every(3, ChapterSelection.ALL), ok("every" to "3"))

        assertTrue("only one of 'in', 'before' and 'after'" in bad("in" to "2", "before" to "3"))
        assertTrue("only one of" in bad("at_least" to "2", "every" to "3"))
        assertTrue("names its own chapters" in bad("somewhere_in" to "act2", "in" to "2"))
        assertTrue("whole number" in bad("at_most" to "none"))
        assertTrue("whole number" in bad("every" to "0"))
    }

    @Test
    fun `target names`() {
        assertEquals(TargetKind.WORDS, BookSyntax.targetKind("Words"))
        assertEquals(TargetKind.WORDS, BookSyntax.targetKind("word count"))
        assertEquals(TargetKind.CHAPTERS, BookSyntax.targetKind("chapters"))
        assertEquals(TargetKind.CHAPTER_WORDS, BookSyntax.targetKind("chapter words"))
        assertEquals(TargetKind.CHAPTER_WORDS, BookSyntax.targetKind("chapter_words"))
        assertEquals(TargetKind.CHAPTER_WORDS, BookSyntax.targetKind("words per chapter"))
        assertNull(BookSyntax.targetKind("pages"))
    }

    @Test
    fun `targets have paths and descriptions`() {
        assertEquals("targets.words", BookTarget(TargetKind.WORDS, CountRange(80_000, 95_000)).path)
        assertEquals("Words: 80,000 to 95,000", BookTarget(TargetKind.WORDS, CountRange(80_000, 95_000)).description)
        val phrase = BookTarget(TargetKind.PHRASE, CountRange(max = 10), "it's as if")
        assertEquals("targets.phrases.it_s_as_if", phrase.path)
        assertEquals("\"it's as if\": at most 10", phrase.description)
    }
}
