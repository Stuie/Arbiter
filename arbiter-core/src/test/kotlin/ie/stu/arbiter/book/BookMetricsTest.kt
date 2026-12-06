package ie.stu.arbiter.book

import ie.stu.arbiter.ingest.ChapterKind
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.testing.TestChapters
import ie.stu.arbiter.text.TypographicNormalizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookMetricsTest {

    private fun counts(id: String, order: Int, words: Int, placeholders: Int = 0, kind: ChapterKind = ChapterKind.CHAPTER, phrases: Map<String, Int> = emptyMap()) =
        BookMetrics.ChapterCounts(TestChapters.ref(id, id.replaceFirstChar { it.uppercase() }, order, kind), words, placeholders, words == 0, phrases)

    private fun book(vararg targets: BookTarget) = BookContractSet(emptyList(), targets.toList(), emptyList(), false, emptyList(), listOf("contracts/book.md"))

    private val draft = listOf(
        counts("pro", 1, 800, kind = ChapterKind.PROLOGUE),
        counts("one", 2, 4_000, placeholders = 2, phrases = mapOf("suddenly" to 3)),
        counts("two", 3, 7_000, phrases = mapOf("suddenly" to 9)),
        counts("three", 4, 0),
    )

    private fun result(results: List<BookResult>, path: String) = results.single { it.path == path }

    @Test
    fun `phrases count whole words, ignoring case and typography`() {
        val text = TypographicNormalizer().normalize("Suddenly it’s dark. It's suddenly cold, unsuddenly; SUDDENLY—again. A beaten path, a beat.").normalized
        assertEquals(3, BookMetrics.occurrences(text, "suddenly"))
        assertEquals(2, BookMetrics.occurrences(text, "it's"))
        assertEquals(1, BookMetrics.occurrences(text, "a beat"))
        assertEquals(1, BookMetrics.occurrences(text, "it’s   dark"))
    }

    @Test
    fun `chapters count their words, placeholders and phrases, and unwritten ones count nothing`() {
        val written = BookMetrics.count(TestChapters.chapter("Suddenly, the ferry. Suddenly!", id = "a"), listOf("suddenly", "ferry"))
        assertEquals(4, written.words)
        assertEquals(mapOf("suddenly" to 2, "ferry" to 1), written.phrases)
        assertTrue(!written.unwritten)

        val blank = BookMetrics.count(TestChapters.chapter("  ", id = "b"), listOf("suddenly"))
        assertTrue(blank.unwritten)
        assertEquals(0, blank.words)
        assertEquals(mapOf("suddenly" to 0), blank.phrases)
    }

    @Test
    fun `progress sums the draft by kind`() {
        val (progress, results) = BookMetrics.evaluate(book(), draft, final = false)
        assertEquals(11_800, progress.words)
        assertEquals(3, progress.chapters)
        assertEquals(1, progress.prologues)
        assertEquals(2, progress.placeholders)
        assertEquals(listOf("three"), progress.unwritten.map { it.id })
        assertTrue(results.isEmpty())
    }

    @Test
    fun `while drafting, a total under its minimum is progress and over its maximum fails`() {
        val words = BookTarget(TargetKind.WORDS, CountRange(80_000, 95_000))
        val (progress, results) = BookMetrics.evaluate(book(words, BookTarget(TargetKind.CHAPTERS, CountRange(max = 2))), draft, final = false)
        assertEquals(CountRange(80_000, 95_000), progress.wordsTarget)
        assertTrue(results.none { it.path == "targets.words" })
        val chapters = result(results, "targets.chapters")
        assertEquals(VerificationStatus.VIOLATED, chapters.status)
        assertEquals("3 chapters plus a prologue, 1 over", chapters.note)
    }

    @Test
    fun `with final, a total under its minimum fails`() {
        val words = BookTarget(TargetKind.WORDS, CountRange(80_000, 95_000))
        val (_, results) = BookMetrics.evaluate(book(words), draft, final = true)
        val r = result(results, "targets.words")
        assertEquals(VerificationStatus.VIOLATED, r.status)
        assertEquals("11,800 words, 68,200 short", r.note)
    }

    @Test
    fun `chapter words fail for chapters over the maximum, and under the minimum only with final`() {
        val target = BookTarget(TargetKind.CHAPTER_WORDS, CountRange(1_000, 6_000))
        val (progress, drafting) = BookMetrics.evaluate(book(target), draft, final = false)
        val r = result(drafting, "targets.chapter_words")
        assertEquals(VerificationStatus.VIOLATED, r.status)
        assertEquals("1 chapter over 6,000", r.note)
        assertEquals(listOf("two"), r.parts.map { it.chapter.id })
        assertEquals(listOf("pro"), progress.short.map { it.id })

        val (_, final) = BookMetrics.evaluate(book(target), draft, final = true)
        val f = result(final, "targets.chapter_words")
        assertEquals("1 chapter over 6,000; 1 chapter under 1,000", f.note)
        assertEquals(listOf("pro", "two"), f.parts.map { it.chapter.id })

        val (_, fine) = BookMetrics.evaluate(book(BookTarget(TargetKind.CHAPTER_WORDS, CountRange(max = 8_000))), draft, final = false)
        assertEquals(VerificationStatus.SATISFIED, result(fine, "targets.chapter_words").status)
    }

    @Test
    fun `a phrase over its limit names the chapters that use it most`() {
        val target = BookTarget(TargetKind.PHRASE, CountRange(max = 10), "suddenly")
        val (_, results) = BookMetrics.evaluate(book(target), draft, final = false)
        val r = result(results, "targets.phrases.suddenly")
        assertEquals(VerificationStatus.VIOLATED, r.status)
        assertEquals("used 12 times, 2 too many", r.note)
        assertEquals(listOf("two" to "9 times", "one" to "3 times"), r.parts.map { it.chapter.id to it.note })

        val (_, fine) = BookMetrics.evaluate(book(BookTarget(TargetKind.PHRASE, CountRange(max = 20), "suddenly")), draft, final = false)
        assertEquals("used 12 times", result(fine, "targets.phrases.suddenly").note)
    }

    @Test
    fun `final adds the finishing checks`() {
        val (_, drafting) = BookMetrics.evaluate(book(), draft, final = false)
        assertTrue(drafting.isEmpty())

        val (_, results) = BookMetrics.evaluate(book(), draft, final = true)
        val placeholders = result(results, BookMetrics.FINAL_PLACEHOLDERS)
        assertEquals(VerificationStatus.VIOLATED, placeholders.status)
        assertEquals("2 placeholders in 1 chapter", placeholders.note)
        val written = result(results, BookMetrics.FINAL_WRITTEN)
        assertEquals(VerificationStatus.VIOLATED, written.status)
        assertEquals(listOf("three"), written.parts.map { it.chapter.id })

        val done = listOf(counts("one", 1, 100), counts("two", 2, 200))
        val (_, clean) = BookMetrics.evaluate(book(), done, final = true)
        assertTrue(clean.all { it.status == VerificationStatus.SATISFIED })
        assertNull(clean.firstOrNull { it.status.isProblem })
    }
}
