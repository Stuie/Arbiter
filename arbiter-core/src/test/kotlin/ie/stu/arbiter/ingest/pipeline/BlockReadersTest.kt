package ie.stu.arbiter.ingest.pipeline

import org.jsoup.Jsoup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BlockReadersTest {

    @Test
    fun `scene break lines`() {
        for (line in listOf("***", "* * *", "---", " - - - ", "___", "#", "⁂", "§", "*", "~~~", "•••", "· · ·")) {
            assertTrue(TextBlockParser.isSceneBreakLine(line), line)
        }
        for (line in listOf("**", "a", "# Heading", "--", "*emphasis*", "")) {
            assertFalse(TextBlockParser.isSceneBreakLine(line), line)
        }
    }

    @Test
    fun `ATX headings`() {
        assertEquals(1 to "Title", TextBlockParser.atxHeading("# Title"))
        assertEquals(2 to "Closed", TextBlockParser.atxHeading("## Closed ##"))
        assertEquals(null, TextBlockParser.atxHeading("#"), "a lone # is a scene break, not an empty heading")
        assertEquals(null, TextBlockParser.atxHeading("#hashtag"))
        assertEquals(null, TextBlockParser.atxHeading("    # indented code"))
        assertEquals(null, TextBlockParser.atxHeading("####### seven"))
    }

    @Test
    fun `front matter is stripped only at the very start`() {
        assertEquals("Body", TextBlockParser.stripFrontMatter("---\na: 1\n---\nBody"))
        assertEquals("Body", TextBlockParser.stripFrontMatter("---\n---\nBody"))
        assertEquals("Text\n---\na\n---\n", TextBlockParser.stripFrontMatter("Text\n---\na\n---\n"))
    }

    @Test
    fun `markdown and plain paragraphs`() {
        val md = TextBlockParser.parse("# H\n\n  para\n  two\n\n```\n  code\n```\n> q\n", markdown = true)
        assertEquals(
            listOf(
                Block(BlockKind.HEADING, "H", level = 1),
                Block(BlockKind.PARAGRAPH, "para\ntwo"),
            ),
            md.take(2),
        )
        assertTrue(md.any { it.text == "  code" }, "fenced code keeps its indentation: $md")
        assertEquals("q", md.last().text)

        val plain = TextBlockParser.parse("# H\n\n  para  \n", markdown = false)
        assertEquals(listOf(Block(BlockKind.PARAGRAPH, "# H"), Block(BlockKind.PARAGRAPH, "  para")), plain)
    }

    @Test
    fun `HTML blocks collapse whitespace, keep line breaks and recognise scene breaks`() {
        val body = Jsoup.parseBodyFragment(
            "<p>  Two   spaces\n here<br>next  </p><p class=\"sb\">***</p><div><p>Nested</p>loose</div>" +
                "<p>* * *</p><pre>  keep   this  </pre><h2>Title</h2><p> </p>",
        ).body()
        val blocks = ArrayList<Block>()
        HtmlBlockExtractor(sceneBreakSelector = "p.sb").extractChildren(body, null, blocks)
        assertEquals(
            listOf(
                Block(BlockKind.PARAGRAPH, "Two spaces here\nnext"),
                Block.sceneBreak(),
                Block(BlockKind.PARAGRAPH, "Nested"),
                Block(BlockKind.PARAGRAPH, "loose"),
                Block.sceneBreak(),
            ),
            blocks.take(5),
        )
        assertTrue(blocks.any { it.preformatted && it.text == "  keep   this" }, blocks.toString())
        assertEquals(Block(BlockKind.HEADING, "Title", level = 2), blocks.last())
    }
}
