package ie.stu.arbiter.ingest

import ie.stu.arbiter.FileReadException
import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.pipeline.IngestPipeline
import ie.stu.arbiter.project.IngestConfig
import ie.stu.arbiter.project.IngestPreset
import ie.stu.arbiter.project.IngestRule
import ie.stu.arbiter.project.SplitMode
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarkdownManuscriptSourceTest {

    @TempDir
    lateinit var tmp: Path

    private val dir = IngestFixtures.path("markdown")

    @Test
    fun `level-1 headings split the manuscript, with titles, kinds and unique ids`() {
        val source = MarkdownManuscriptSource(dir.resolve("manuscript-h1.md"))
        assertEquals(
            listOf(
                ChapterRef("prologue", "Prologue", 1, ChapterKind.PROLOGUE),
                ChapterRef("chapter-one-arrival", "Chapter One: Arrival", 2, ChapterKind.CHAPTER),
                ChapterRef("chapter-one-arrival-2", "Chapter One: Arrival", 3, ChapterKind.CHAPTER),
                ChapterRef("epilogue", "Epilogue", 4, ChapterKind.EPILOGUE),
            ),
            source.chapters(),
        )
    }

    @Test
    fun `front matter, comments across paragraphs and markup are cleaned, the preamble is reported`() {
        val source = MarkdownManuscriptSource(dir.resolve("manuscript-h1.md"))
        val prologue = source.load("prologue")
        assertEquals("The orchard was planted the year the glass rain fell.", prologue.text)
        assertEquals(listOf("9 words before the first chapter heading are not part of any chapter"), prologue.warnings)

        val one = source.load("chapter-one-arrival")
        assertEquals(
            listOf(
                "Wren reached the gate at noon. The keeper was asleep.",
                "The Keeper's House",
                "“Who’s there?” called a voice—thin, like wind through a keyhole…",
                ManuscriptChapter.SCENE_BREAK,
                "She did not answer.",
            ).joinToString(ManuscriptChapter.PARAGRAPH_SEPARATOR),
            one.text,
        )
        assertEquals(listOf("section-1", "the-keeper-s-house"), one.sections.map { it.id })
        assertEquals("The Keeper's House", one.sections[1].heading)
        assertEquals(emptyList(), one.warnings)

        assertEquals("The glass rain never came again, said the old map.", source.load("epilogue").text)
    }

    @Test
    fun `auto splits on level-2 headings under a single title and reports the text under it`() {
        val source = MarkdownManuscriptSource(dir.resolve("manuscript-h2.md"))
        assertEquals(listOf("one", "two"), source.chapters().map { it.id })
        val one = source.load("one")
        assertEquals("The first chapter.", one.text)
        assertEquals(listOf("3 words under 'The Salt Almanac' are not part of any chapter"), one.warnings)
        assertEquals(emptyList(), source.load("two").warnings)
    }

    @Test
    fun `auto treats level-1 part titles as parts and splits on level-2 chapters`() {
        val source = MarkdownManuscriptSource(dir.resolve("manuscript-parts.md"))
        assertEquals(listOf("arrival", "departure", "return"), source.chapters().map { it.id })
        val departure = source.load("departure")
        assertEquals("Text two.\n\n## Not a heading inside a code fence", departure.text)
        assertEquals(
            listOf("7 words under 'Part Two' are not part of any chapter"),
            source.load("return").warnings,
        )

        val byParts = MarkdownManuscriptSource(dir.resolve("manuscript-parts.md"), SplitMode.HEADING1)
        assertEquals(listOf("part-one", "part-two"), byParts.chapters().map { it.id })
        assertEquals(listOf("arrival", "departure"), byParts.load("part-one").sections.map { it.id })
    }

    @Test
    fun `pattern split on a plain-text manuscript keeps asterisks and normalizes scene breaks`() {
        val file = dir.resolve("manuscript-pattern.txt")
        val source = MarkdownManuscriptSource(
            file,
            SplitMode.PATTERN,
            Regex("^CHAPTER [A-Z]+$"),
            IngestPipeline.forTextFile(IngestConfig(), file),
        )
        assertEquals(listOf(ChapterRef("chapter-one", "CHAPTER ONE", 1), ChapterRef("chapter-two", "CHAPTER TWO", 2)), source.chapters())
        assertEquals("It was a *dark* night.\n\n* * *\n\nThe end of the scene.", source.load("chapter-one").text)
    }

    @Test
    fun `split none makes one chapter named after the file`() {
        val source = MarkdownManuscriptSource(dir.resolve("manuscript-pattern.txt"), SplitMode.NONE)
        val ref = source.chapters().single()
        assertEquals(ChapterRef("manuscript-pattern", null, 1), ref)
        assertTrue(source.load(ref.id).text.startsWith("CHAPTER ONE\n\nIt was a *dark* night."))
    }

    @Test
    fun `a heading split that finds no headings warns and keeps the whole file`() {
        val file = tmp.resolve("flat.md").apply { writeText("Just prose.\n\nMore prose.\n") }
        val source = MarkdownManuscriptSource(file, SplitMode.HEADING1)
        val chapter = source.load(source.chapters().single().id)
        assertEquals("Just prose.\n\nMore prose.", chapter.text)
        assertEquals(listOf("No level-1 headings found; the whole manuscript is one chapter"), chapter.warnings)
    }

    @Test
    fun `headings inside code fences and comments do not split`() {
        val file = tmp.resolve("m.md")
        file.writeText("# One\n\nText.\n\n```\n# Not one\n```\n\n<!--\n# Hidden\n-->\n\n%%\n# Also hidden\n%%\n\n# Two\n\nMore.\n")
        val source = MarkdownManuscriptSource(file)
        assertEquals(listOf("one", "two"), source.chapters().map { it.id })
        assertEquals("Text.\n\n# Not one", source.load("one").text)
    }

    @Test
    fun `chapter titles are cleaned of inline markup`() {
        val file = tmp.resolve("t.md").apply { writeText("# Chapter *One*: [The](x.md) `Gate`\n\nA.\n\n# Two\n\nB.\n") }
        assertEquals("Chapter One: The Gate", MarkdownManuscriptSource(file).chapters().first().title)
    }

    @Test
    fun `comments in a heading never reach the chapter title or id`() {
        val file = tmp.resolve("c.md").apply { writeText("# Chapter One <!-- rename later -->\n\nA.\n\n# Two %%draft%%\n\nB.\n") }
        assertEquals(
            listOf(ChapterRef("chapter-one", "Chapter One", 1), ChapterRef("two", "Two", 2)),
            MarkdownManuscriptSource(file).chapters(),
        )
    }

    @Test
    fun `configured rules run after the preset`() {
        val file = dir.resolve("manuscript-h1.md")
        val source = MarkdownManuscriptSource(
            file,
            pipeline = IngestPipeline(IngestPreset.MARKDOWN, listOf(IngestRule.DropBlocksMatching("^She did not"))),
        )
        assertTrue(source.load("chapter-one-arrival").text.endsWith("keyhole…"), "trailing scene break dropped with the paragraph")
    }

    @Test
    fun `watch target is the file and any change affects every chapter`() {
        val file = dir.resolve("manuscript-h1.md")
        val source = MarkdownManuscriptSource(file)
        assertTrue(source.watchTargets().single().matches(file))
        assertNull(source.affectedChapters(file))
        assertEquals(emptySet(), source.affectedChapters(dir.resolve("other.md")))
        assertTrue(source.description.startsWith("markdown: "))
    }

    @Test
    fun `missing file and unknown chapter are errors`() {
        assertFailsWith<FileReadException> { MarkdownManuscriptSource(tmp.resolve("none.md")).chapters() }
        assertFailsWith<SourceException> { MarkdownManuscriptSource(dir.resolve("manuscript-h1.md")).load("nope") }
    }
}
