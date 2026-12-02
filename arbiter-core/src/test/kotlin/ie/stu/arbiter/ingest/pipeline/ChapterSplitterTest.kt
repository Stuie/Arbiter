package ie.stu.arbiter.ingest.pipeline

import ie.stu.arbiter.ingest.ChapterKind
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.pipeline.ChapterSplitter.Segment
import ie.stu.arbiter.ingest.pipeline.ChapterSplitter.SegmentKind
import ie.stu.arbiter.ingest.pipeline.ChapterSplitter.Unit
import ie.stu.arbiter.project.SplitMode
import kotlin.test.Test
import kotlin.test.assertEquals

class ChapterSplitterTest {

    private fun h(level: Int, text: String) = Unit(level, text)
    private fun t(text: String) = Unit(null, text)

    @Test
    fun `auto picks the chapter heading level`() {
        assertEquals(1, ChapterSplitter.autoLevel(listOf(h(1, "A"), h(2, "a"), h(1, "B"))))
        assertEquals(2, ChapterSplitter.autoLevel(listOf(h(1, "Title"), h(2, "a"), h(2, "b"))))
        assertEquals(2, ChapterSplitter.autoLevel(listOf(h(1, "Part One"), h(2, "a"), h(2, "b"), h(1, "Part Two"), h(2, "c"))))
        assertEquals(1, ChapterSplitter.autoLevel(listOf(h(1, "Part One"), h(2, "a"), h(1, "Chapter"), h(2, "b"))))
        assertEquals(1, ChapterSplitter.autoLevel(listOf(h(1, "Only"), h(3, "x"))))
        assertEquals(2, ChapterSplitter.autoLevel(listOf(h(2, "Only"))))
        assertEquals(null, ChapterSplitter.autoLevel(listOf(t("x"), h(3, "y"))))
    }

    @Test
    fun `heading split segments preamble, chapters and text under higher headings`() {
        val units = listOf(t("pre"), h(1, "Part"), t("epigraph"), h(2, " One "), t("a"), h(3, "scene"), t("b"), h(2, "Two"), t("c"))
        val plan = ChapterSplitter.plan(units, SplitMode.HEADING2, null)
        assertEquals(
            listOf(
                Segment(SegmentKind.PREAMBLE, null, 0, 1),
                Segment(SegmentKind.OUTSIDE, "Part", 2, 3),
                Segment(SegmentKind.CHAPTER, "One", 4, 7),
                Segment(SegmentKind.CHAPTER, "Two", 8, 9),
            ),
            plan.segments,
        )
        assertEquals(emptyList(), plan.warnings)
    }

    @Test
    fun `pattern and none splits`() {
        val units = listOf(t("CHAPTER 1"), t("a"), t("CHAPTER 2"), t("b"))
        assertEquals(listOf("CHAPTER 1", "CHAPTER 2"), ChapterSplitter.plan(units, SplitMode.PATTERN, Regex("^CHAPTER \\d")).chapters.map { it.title })
        assertEquals(listOf(Segment(SegmentKind.CHAPTER, null, 0, 4)), ChapterSplitter.plan(units, SplitMode.NONE, null).segments)
        val nothing = ChapterSplitter.plan(units, SplitMode.HEADING1, null)
        assertEquals(listOf(Segment(SegmentKind.CHAPTER, null, 0, 4)), nothing.segments)
        assertEquals(listOf("No level-1 headings found; the whole manuscript is one chapter"), nothing.warnings)
    }

    @Test
    fun `refs are unique slugs with kinds from the title`() {
        assertEquals(
            listOf(
                ChapterRef("prologue-the-fall", "Prologue: The Fall", 1, ChapterKind.PROLOGUE),
                ChapterRef("one", "One", 2),
                ChapterRef("one-2", "One", 3),
                ChapterRef("chapter-4", "!!!", 4),
                ChapterRef("epilogue", "Epilogue", 5, ChapterKind.EPILOGUE),
            ),
            ChapterSplitter.refs(listOf("Prologue: The Fall", "One", "One", "!!!", "Epilogue"), "book"),
        )
        assertEquals(listOf(ChapterRef("book", null, 1)), ChapterSplitter.refs(listOf(null), "book"))
    }

    @Test
    fun `outside text is reported on the following chapter or the last`() {
        val plan = ChapterSplitter.Plan(
            listOf(
                Segment(SegmentKind.PREAMBLE, null, 0, 1),
                Segment(SegmentKind.CHAPTER, "A", 2, 3),
                Segment(SegmentKind.OUTSIDE, "Part", 4, 5),
                Segment(SegmentKind.CHAPTER, "B", 6, 7),
                Segment(SegmentKind.OUTSIDE, "Appendix", 8, 9),
            ),
            emptyList(),
        )
        val chapters = plan.chapters
        assertEquals(
            listOf("2 words before the first chapter heading are not part of any chapter"),
            ChapterSplitter.outsideTextWarnings(plan, chapters[0]) { 2 },
        )
        assertEquals(
            listOf("2 words under 'Part' are not part of any chapter", "2 words under 'Appendix' are not part of any chapter"),
            ChapterSplitter.outsideTextWarnings(plan, chapters[1]) { 2 },
        )
        assertEquals(emptyList(), ChapterSplitter.outsideTextWarnings(plan, chapters[1]) { 0 })
    }
}
