package ie.stu.arbiter.ingest.pipeline

import ie.stu.arbiter.ingest.ChapterKind
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.project.SplitMode

/**
 * Splits a single-file manuscript (Markdown lines or Word paragraphs) into chapters (decision 0203).
 *
 * - `heading1`/`heading2`: each heading of that level starts a chapter titled by the heading. A heading of a
 *   higher level (an `#` part title when splitting on `##`) ends the chapter before it; text under it until the
 *   next chapter heading is outside any chapter.
 * - `pattern`: each unit whose text contains a match of the pattern starts a chapter titled by that unit.
 * - `none`: the whole manuscript is one chapter.
 * - `auto`: `heading2` if every level-1 heading is a part title (`Part …`, `Book …`, `Volume …`, `Act …`) and
 *   there are two or more level-2 headings; else `heading1` if there are two or more level-1 headings; else
 *   `heading2` if there are two or more level-2 headings; else `heading1` if there is one level-1 heading; else
 *   `heading2` if there is one level-2 heading; else `none`.
 *
 * Chapter headings are not part of the chapter text. Text before the first chapter heading is the preamble.
 * When a heading or pattern mode finds no chapter start, the whole manuscript is one chapter, with a warning.
 */
object ChapterSplitter {

    /**
     * One unit of a manuscript.
     *
     * @property headingLevel heading level (1–9) if the unit is a heading, else null.
     * @property text the unit's text (for patterns and titles).
     */
    data class Unit(val headingLevel: Int?, val text: String)

    /** What a [Segment] is. */
    enum class SegmentKind { PREAMBLE, CHAPTER, OUTSIDE }

    /**
     * A run of units: the body is `units[from, to)`; the heading unit that started the segment (if any) is
     * `units[from - 1]` and is not part of the body.
     */
    data class Segment(val kind: SegmentKind, val title: String?, val from: Int, val to: Int)

    /** The segments in order, plus warnings about the split itself. */
    data class Plan(val segments: List<Segment>, val warnings: List<String>) {
        /** Only the chapter segments. */
        val chapters: List<Segment> get() = segments.filter { it.kind == SegmentKind.CHAPTER }
    }

    /** Splits [units] according to [mode] ([pattern] is required for [SplitMode.PATTERN]). */
    fun plan(units: List<Unit>, mode: SplitMode, pattern: Regex?): Plan {
        val whole = Plan(listOf(Segment(SegmentKind.CHAPTER, null, 0, units.size)), emptyList())
        return when (mode) {
            SplitMode.NONE -> whole
            SplitMode.AUTO -> autoLevel(units)?.let { byHeading(units, it) } ?: whole
            SplitMode.HEADING1 -> byHeading(units, 1)
            SplitMode.HEADING2 -> byHeading(units, 2)
            SplitMode.PATTERN -> {
                requireNotNull(pattern) { "split: pattern needs a pattern" }
                byPredicate(units, "lines matching the split pattern") { u ->
                    if (pattern.containsMatchIn(u.text)) StartKind.CHAPTER else null
                }
            }
        }
    }

    /** The heading level `auto` splits on, or null for no split. */
    fun autoLevel(units: List<Unit>): Int? {
        val h1 = units.count { it.headingLevel == 1 }
        val h2 = units.count { it.headingLevel == 2 }
        val partsOnly = h1 > 0 && units.filter { it.headingLevel == 1 }.all { PART_TITLE.containsMatchIn(it.text) }
        return when {
            partsOnly && h2 >= 2 -> 2
            h1 >= 2 -> 1
            h2 >= 2 -> 2
            h1 == 1 -> 1
            h2 == 1 -> 2
            else -> null
        }
    }

    /**
     * Chapter refs for [titles] (null = untitled whole-file chapter): ids are slugified titles made unique with
     * `-2`, `-3`, …; an untitled chapter uses [fallbackId]. Titles starting with "Prologue"/"Epilogue" set the kind.
     */
    fun refs(titles: List<String?>, fallbackId: String): List<ChapterRef> {
        val used = HashSet<String>()
        return titles.mapIndexed { n, title ->
            val base = if (title == null) fallbackId else ChapterRef.slugify(title, fallback = "chapter-${n + 1}")
            var id = base
            var k = 2
            while (!used.add(id)) id = "$base-${k++}"
            ChapterRef(id = id, title = title, order = n + 1, kind = kindFor(title))
        }
    }

    /**
     * Warnings for prose outside any chapter (the preamble, text under a part heading), for [chapter]: each
     * non-chapter segment is reported on the chapter after it, or on the last chapter when no chapter follows.
     *
     * @param words counts the prose words of a segment's body.
     */
    fun outsideTextWarnings(plan: Plan, chapter: Segment, words: (Segment) -> Int): List<String> {
        val segments = plan.segments
        val chapterPos = segments.indexOf(chapter)
        val lastChapterPos = segments.indexOfLast { it.kind == SegmentKind.CHAPTER }
        return segments.withIndex().filter { (i, seg) ->
            if (seg.kind == SegmentKind.CHAPTER) return@filter false
            val next = (i + 1 until segments.size).firstOrNull { segments[it].kind == SegmentKind.CHAPTER }
            next == chapterPos || (next == null && chapterPos == lastChapterPos)
        }.mapNotNull { (_, seg) ->
            val count = words(seg)
            when {
                count == 0 -> null
                seg.kind == SegmentKind.PREAMBLE -> "$count words before the first chapter heading are not part of any chapter"
                else -> "$count words under '${seg.title}' are not part of any chapter"
            }
        }
    }

    /** [ChapterKind.PROLOGUE]/[ChapterKind.EPILOGUE] when [title] starts with that word, else [ChapterKind.CHAPTER]. */
    fun kindFor(title: String?): ChapterKind = when {
        title == null -> ChapterKind.CHAPTER
        PROLOGUE.containsMatchIn(title) -> ChapterKind.PROLOGUE
        EPILOGUE.containsMatchIn(title) -> ChapterKind.EPILOGUE
        else -> ChapterKind.CHAPTER
    }

    private val PART_TITLE = Regex("^\\W*(?:part|book|volume|act)\\b", RegexOption.IGNORE_CASE)
    private val PROLOGUE = Regex("^\\W*prologue\\b", RegexOption.IGNORE_CASE)
    private val EPILOGUE = Regex("^\\W*epilogue\\b", RegexOption.IGNORE_CASE)

    private enum class StartKind { CHAPTER, OUTSIDE }

    private fun byHeading(units: List<Unit>, level: Int): Plan = byPredicate(units, "level-$level headings") { u ->
        val l = u.headingLevel
        when {
            l == null -> null
            l == level -> StartKind.CHAPTER
            l < level -> StartKind.OUTSIDE
            else -> null
        }
    }

    private fun byPredicate(units: List<Unit>, what: String, start: (Unit) -> StartKind?): Plan {
        val segments = ArrayList<Segment>()
        var kind = SegmentKind.PREAMBLE
        var title: String? = null
        var from = 0
        units.forEachIndexed { i, unit ->
            val s = start(unit) ?: return@forEachIndexed
            segments += Segment(kind, title, from, i)
            kind = if (s == StartKind.CHAPTER) SegmentKind.CHAPTER else SegmentKind.OUTSIDE
            title = unit.text.trim()
            from = i + 1
        }
        segments += Segment(kind, title, from, units.size)
        if (segments.none { it.kind == SegmentKind.CHAPTER }) {
            return Plan(
                listOf(Segment(SegmentKind.CHAPTER, null, 0, units.size)),
                listOf("No $what found; the whole manuscript is one chapter"),
            )
        }
        return Plan(segments.filter { it.kind != SegmentKind.PREAMBLE || it.to > it.from }, emptyList())
    }
}
