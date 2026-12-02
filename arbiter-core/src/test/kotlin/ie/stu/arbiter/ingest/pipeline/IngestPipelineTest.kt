package ie.stu.arbiter.ingest.pipeline

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.ingest.AuthorNote
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.NoteKind
import ie.stu.arbiter.project.IngestConfig
import ie.stu.arbiter.project.IngestPreset
import ie.stu.arbiter.project.IngestRule
import ie.stu.arbiter.project.SourceConfig
import ie.stu.arbiter.project.SourceType
import ie.stu.arbiter.testing.TestChapters
import org.jsoup.Jsoup
import java.nio.file.Path
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class IngestPipelineTest {

    private val ref = TestChapters.ref()

    private fun p(text: String, section: Int? = null) = Block(BlockKind.PARAGRAPH, text, section = section)

    private fun render(pipeline: IngestPipeline, vararg blocks: Block, notes: List<PendingNote> = emptyList(), sections: List<SectionDecl> = emptyList()) =
        pipeline.render(ref, ExtractedChapter(blocks.toList(), sections, notes), emptyList(), "test")

    private fun text(preset: IngestPreset, input: String, rules: List<IngestRule> = emptyList()): String {
        val pipeline = IngestPipeline(preset, rules)
        return pipeline.render(ref, pipeline.readText(input), emptyList(), "test").text
    }

    // --- rule types ---

    @Test
    fun `drop-elements removes matching elements with their content`() {
        val pipeline = IngestPipeline(IngestPreset.NONE, listOf(IngestRule.DropElements("span.note, aside")))
        val body = Jsoup.parseBodyFragment("<p>Keep <span class=\"note\">DROP</span>this.</p><aside>DROP</aside><p>Also.</p>").body()
        assertEquals(2, pipeline.applyElementRules(body))
        assertEquals("<p>Keep this.</p><p>Also.</p>", body.html().replace("\n", ""))
    }

    @Test
    fun `drop-elements on a text source is ignored with a warning`() {
        val pipeline = IngestPipeline(IngestPreset.MARKDOWN, listOf(IngestRule.DropElements("p.x")))
        val chapter = pipeline.render(ref, pipeline.readText("Text."), emptyList(), "test")
        assertEquals("Text.", chapter.text)
        assertEquals(listOf("Ingest rule drop-elements 'p.x' only applies to Neo and Word sources and was ignored"), chapter.warnings)
    }

    @Test
    fun `drop-blocks-matching drops whole paragraphs and headings but never scene breaks`() {
        val pipeline = IngestPipeline(IngestPreset.NONE, listOf(IngestRule.DropBlocksMatching("^TODO|NOTE:")))
        val chapter = render(
            pipeline,
            p("One."), p("TODO fix this"), Block.sceneBreak(), p("Two NOTE: here."), p("Three."),
            Block(BlockKind.HEADING, "NOTE: heading", level = 2),
        )
        assertEquals("One.\n\n* * *\n\nThree.", chapter.text)
    }

    @Test
    fun `drop-between removes text within and across blocks`() {
        val pipeline = IngestPipeline(IngestPreset.NONE, listOf(IngestRule.DropBetween("[[", "]]")))
        val chapter = render(pipeline, p("Keep [[cut]] this."), p("Start [[across"), p("whole block"), Block.sceneBreak(), p("end]] kept."), p("Last."))
        assertEquals("Keep this.\n\nStart\n\nkept.\n\nLast.", chapter.text)
        assertEquals(emptyList(), chapter.warnings)
    }

    @Test
    fun `drop-between with an unmatched start keeps the text and warns`() {
        val pipeline = IngestPipeline(IngestPreset.NONE, listOf(IngestRule.DropBetween("<<", ">>")))
        val chapter = render(pipeline, p("A <<b>> c."), p("Open << never closed."))
        assertEquals("A c.\n\nOpen << never closed.", chapter.text)
        assertEquals(
            listOf("Ingest rule drop-between: the start marker '<<' has no matching end marker '>>'; the text after it was kept"),
            chapter.warnings,
        )
    }

    @Test
    fun `replace rewrites paragraphs and headings with group references`() {
        val pipeline = IngestPipeline(IngestPreset.NONE, listOf(IngestRule.Replace("(\\w+)@(\\w+)", "$2 at $1"), IngestRule.Replace("XX", "")))
        val chapter = render(pipeline, p("mail me@home XX"), Block(BlockKind.HEADING, "XX", level = 1), p("XX"), p("ok"))
        assertEquals("mail home at me\n\nok", chapter.text)
    }

    @Test
    fun `rules run in order, preset first`() {
        val pipeline = IngestPipeline(IngestPreset.MARKDOWN, listOf(IngestRule.Replace("\\*", "STAR")))
        assertEquals(IngestPresets.MARKDOWN + IngestRule.Replace("\\*", "STAR"), pipeline.rules)
        assertEquals("a bold b", render(pipeline, p("a **bold** b")).text)
    }

    @Test
    fun `invalid rules are configuration errors`() {
        assertFailsWith<ConfigException> { IngestPipeline(IngestPreset.NONE, listOf(IngestRule.Replace("(", ""))) }
        assertFailsWith<ConfigException> { IngestPipeline(IngestPreset.NONE, listOf(IngestRule.DropBlocksMatching("[a-"))) }
        assertFailsWith<ConfigException> { IngestPipeline(IngestPreset.NONE, listOf(IngestRule.DropElements("p[["))) }
        assertFailsWith<ConfigException> { IngestPipeline(IngestPreset.NONE, listOf(IngestRule.DropElements(" "))) }
        assertFailsWith<ConfigException> { IngestPipeline(IngestPreset.NONE, listOf(IngestRule.DropBetween("", "x"))) }
    }

    @Test
    fun `replace rules whose replacement cannot work fail when the pipeline is built, not when a chapter is read`() {
        for (bad in listOf("costs $5", "lone $", "trailing \\", "\${nope}")) {
            val e = assertFailsWith<ConfigException>(bad) { IngestPipeline(IngestPreset.NONE, listOf(IngestRule.Replace("T(K)", bad))) }
            assertTrue(e.message!!.startsWith("replace: invalid replacement"), e.message)
        }
        // (?x) comments and named groups are understood.
        val ok = IngestPipeline(IngestPreset.NONE, listOf(IngestRule.Replace("(?x) T (?<k>K) # the marker", "[\${k}$1]")))
        assertEquals("a [KK] b", ok.render(ref, ExtractedChapter(listOf(p("a TK b"))), emptyList(), "test").text)
        assertEquals(null, IngestRule.Replace("(?<y>a)|b", "\${y}$1").replacementProblem(), "groups that may not take part are fine")
    }

    // --- presets ---

    @Test
    fun `preset rule lists`() {
        assertEquals(emptyList(), IngestPresets.rulesFor(IngestPreset.PLAIN))
        assertEquals(emptyList(), IngestPresets.rulesFor(IngestPreset.NONE))
        assertTrue(IngestPresets.NEO.all { it is IngestRule.DropElements })
        assertTrue(IngestRule.DropElements("del") in IngestPresets.DOCX)
        assertFailsWith<IllegalArgumentException> { IngestPresets.rulesFor(IngestPreset.AUTO) }
    }

    @Test
    fun `markdown preset strips markup and keeps prose`() {
        val input = """
            ---
            title: T
            ---
            # Heading *one*

            Some **bold**, __strong__, *em*, _em_ and `code` with a [link](http://x) and ![img](a.png).[^1]
            snake_case and 2*3*4 and \*escaped\* and a trailing break\
            next line

            > A quoted line
            > continues.

            <!-- a comment
            spanning paragraphs -->

            %% obsidian %% visible

            [//]: # (hidden comment)

            [^1]: The footnote text.

            ***

            End.
        """.trimIndent()
        assertEquals(
            listOf(
                "Heading one",
                "Some bold, strong, em, em and code with a link and .\nsnake_case and 234 and *escaped* and a trailing break\nnext line",
                "A quoted line\ncontinues.",
                "visible",
                ManuscriptChapter.SCENE_BREAK,
                "End.",
            ).joinToString("\n\n"),
            text(IngestPreset.MARKDOWN, input),
        )
    }

    @Test
    fun `plain and none presets keep markup and leading spaces`() {
        val input = "  *Indented* <!-- x -->\n\n# Not a heading"
        assertEquals("  *Indented* <!-- x -->\n\n# Not a heading", text(IngestPreset.PLAIN, input))
        assertEquals("  *Indented* <!-- x -->\n\n# Not a heading", text(IngestPreset.NONE, input))
    }

    @Test
    fun `presets resolve per source`() {
        assertEquals(IngestPreset.NEO, IngestPipeline.create(IngestConfig(), SourceConfig(SourceType.NEO, "lib")).preset)
        assertEquals(IngestPreset.DOCX, IngestPipeline.create(IngestConfig(), SourceConfig(SourceType.DOCX, "a.docx")).preset)
        assertEquals(IngestPreset.PLAIN, IngestPipeline.forTextFile(IngestConfig(), Path.of("a.TXT")).preset)
        assertEquals(IngestPreset.MARKDOWN, IngestPipeline.forTextFile(IngestConfig(), Path.of("a.md")).preset)
        assertEquals(IngestPreset.NONE, IngestPipeline.forTextFile(IngestConfig(IngestPreset.NONE), Path.of("a.md")).preset)
    }

    // --- rendering ---

    @Test
    fun `scene breaks at the edges and in a row are dropped`() {
        val pipeline = IngestPipeline(IngestPreset.NONE)
        val chapter = render(
            pipeline,
            Block.sceneBreak(0), p("A", 0), Block.sceneBreak(1), Block.sceneBreak(2), p("B", 2), Block.sceneBreak(3),
            sections = listOf(SectionDecl("s0"), SectionDecl("s1"), SectionDecl("s2"), SectionDecl("s3")),
        )
        assertEquals("A\n\n* * *\n\nB", chapter.text)
        assertEquals(listOf("s0", "s1", "s2", "s3"), chapter.sections.map { it.id })
        assertEquals(chapter.text.indexOf("* * *"), chapter.sections[2].span.start, "the kept break opens the section after it")
    }

    @Test
    fun `headings make sections when the reader declares none`() {
        val pipeline = IngestPipeline(IngestPreset.MARKDOWN)
        val chapter = pipeline.render(ref, pipeline.readText("Intro.\n\n## Part A\n\nText.\n\n## Part A\n\nMore."), emptyList(), "t")
        assertEquals(listOf("section-1", "part-a", "part-a-2"), chapter.sections.map { it.id })
        assertEquals(listOf(null, "Part A", "Part A"), chapter.sections.map { it.heading })
        assertEquals("main", pipeline.render(ref, pipeline.readText("No headings."), emptyList(), "t").sections.single().id)
    }

    @Test
    fun `anchored notes keep their positions, also when the text around them is dropped`() {
        val pipeline = IngestPipeline(IngestPreset.NONE, listOf(IngestRule.DropBetween("((", "))")))
        val a0 = NoteAnchors.anchor(0)
        val a1 = NoteAnchors.anchor(1)
        val a2 = NoteAnchors.anchor(2)
        val chapter = render(
            pipeline,
            p("Before $a0 after."), p("Cut ((x $a1 y)) here."), p(a2),
            notes = listOf(PendingNote(NoteKind.PLACEHOLDER, "one"), PendingNote(NoteKind.COMMENT, "two"), PendingNote(NoteKind.COMMENT, "three")),
        )
        assertEquals("Before after.\n\nCut here.", chapter.text)
        assertEquals(listOf(7, chapter.text.indexOf("here."), chapter.text.length), chapter.notes.map { it.position })
        assertEquals(listOf("main", "main", "main"), chapter.notes.map { it.sectionId })
    }

    @Test
    fun `every anchor in a run before a no-break space keeps its position`() {
        val a0 = NoteAnchors.anchor(0)
        val a1 = NoteAnchors.anchor(1)
        val chapter = render(
            IngestPipeline(IngestPreset.NONE),
            p("word$a0$a1\u00A0next"),
            notes = listOf(PendingNote(NoteKind.PLACEHOLDER, "flag"), PendingNote(NoteKind.COMMENT, "footnote")),
        )
        assertEquals("word next", chapter.text)
        assertEquals(listOf(4, 4), chapter.notes.map { it.position })
        assertEquals(listOf("main", "main"), chapter.notes.map { it.sectionId })
    }

    @Test
    fun `notes for unknown sections become chapter notes with a warning`() {
        val chapter = render(
            IngestPipeline(IngestPreset.NONE),
            p("A", 0),
            sections = listOf(SectionDecl("s1")),
            notes = listOf(PendingNote(NoteKind.OUTLINE_CARD, "card", "s1"), PendingNote(NoteKind.OUTLINE_CARD, "lost", "s9")),
        )
        assertEquals(listOf(AuthorNote(NoteKind.OUTLINE_CARD, "card", "s1"), AuthorNote(NoteKind.OUTLINE_CARD, "lost")), chapter.notes)
        assertEquals(1, chapter.warnings.size)
    }

    @Test
    fun `property - any blocks, sections and rules render a valid chapter`() {
        val random = Random(42)
        val words = listOf("alpha", "beta", "  ", "\n", "[[", "]]", "TODO", "“quote”", "—", "\t", "x", NoteAnchors.anchor(0), NoteAnchors.anchor(1))
        val pipeline = IngestPipeline(
            IngestPreset.NONE,
            listOf(IngestRule.DropBetween("[[", "]]"), IngestRule.DropBlocksMatching("TODO"), IngestRule.Replace("beta", "")),
        )
        repeat(500) {
            val sectionCount = random.nextInt(0, 4)
            val decls = List(sectionCount) { i -> SectionDecl(if (random.nextBoolean()) "s$i" else null) }
            var section = 0
            val blocks = List(random.nextInt(0, 8)) {
                if (sectionCount > 0 && random.nextInt(3) == 0) section = minOf(section + 1, sectionCount - 1)
                val sec = if (sectionCount == 0) null else section
                when (random.nextInt(5)) {
                    0 -> Block.sceneBreak(sec)
                    1 -> Block(BlockKind.HEADING, words.random(random) + " head", level = 2, section = sec)
                    else -> Block(BlockKind.PARAGRAPH, List(random.nextInt(0, 6)) { words.random(random) }.joinToString(" "), section = sec)
                }
            }
            val notes = listOf(PendingNote(NoteKind.COMMENT, "n0"), PendingNote(NoteKind.COMMENT, "n1", "s1"))
            // The constructor enforces every ManuscriptChapter invariant; render must never throw.
            val chapter = pipeline.render(ref, ExtractedChapter(blocks, decls, notes), emptyList(), "test")
            assertTrue(!chapter.text.startsWith("* * *") && !chapter.text.endsWith("* * *"), chapter.text)
            assertTrue(chapter.text.lines().none { it != it.trimEnd() }, "trailing whitespace in ${chapter.text}")
            assertTrue("\n\n\n" !in chapter.text, chapter.text)
            assertTrue(!NoteAnchors.hasAnchors(chapter.text))
        }
    }

    @Test
    fun `clean inline titles`() {
        val pipeline = IngestPipeline(IngestPreset.MARKDOWN)
        assertEquals("Chapter One: The Gate", pipeline.cleanInline("Chapter *One*: [The](x) `Gate`"))
        assertEquals(null, pipeline.cleanInline("  ![](img.png) "))
        assertEquals("Chapter One", pipeline.cleanInline("Chapter One <!-- rename later -->"), "drop-between applies to titles")
        assertEquals("Chapter Two", pipeline.cleanInline("Chapter %%draft%% Two"))
    }
}
