package ie.stu.arbiter.ingest

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.project.IngestConfig
import ie.stu.arbiter.project.IngestPreset
import ie.stu.arbiter.project.IngestRule
import ie.stu.arbiter.project.SourceConfig
import ie.stu.arbiter.project.SourceType
import ie.stu.arbiter.project.SplitMode
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ManuscriptSourcesTest {

    @TempDir
    lateinit var tmp: Path

    private val fixtures: Path = IngestFixtures.path("")

    private fun create(config: SourceConfig, ingest: IngestConfig = IngestConfig()) = ManuscriptSources.create(config, ingest, fixtures)

    @Test
    fun `every source type is created with paths relative to the project directory`() {
        val file = create(SourceConfig(SourceType.FILE, "folder/chapters/01/draft.md"))
        assertIs<SingleFileSource>(file)
        assertEquals("draft", file.chapters().single().id)

        val markdown = create(SourceConfig(SourceType.MARKDOWN, "markdown/manuscript-h1.md"))
        assertIs<MarkdownManuscriptSource>(markdown)
        assertEquals(4, markdown.chapters().size)

        val folder = create(SourceConfig(SourceType.FOLDER, "folder"))
        assertIs<FolderSource>(folder)
        assertEquals(4, folder.chapters().size)

        val neo = create(SourceConfig(SourceType.NEO, "neo-library", book = "Winter Ledger"))
        assertIs<NeoLibrarySource>(neo)
        assertEquals(3, neo.chapters().size)

        val docxFile = DocxBuilder().heading(1, "One").paragraph("A.").heading(1, "Two").paragraph("B.").write(tmp.resolve("n.docx"))
        val docx = ManuscriptSources.create(SourceConfig(SourceType.DOCX, "n.docx"), IngestConfig(), tmp)
        assertIs<DocxManuscriptSource>(docx)
        assertEquals(listOf("one", "two"), docx.chapters().map { it.id })
        assertTrue(docxFile.toString() in docx.description)
    }

    @Test
    fun `split settings reach the source`() {
        val pattern = create(SourceConfig(SourceType.MARKDOWN, "markdown/manuscript-pattern.txt", split = SplitMode.PATTERN, splitPattern = "^CHAPTER"))
        assertEquals(listOf("chapter-one", "chapter-two"), pattern.chapters().map { it.id })
        val parts = create(SourceConfig(SourceType.MARKDOWN, "markdown/manuscript-parts.md", split = SplitMode.HEADING1))
        assertEquals(listOf("part-one", "part-two"), parts.chapters().map { it.id })
    }

    @Test
    fun `the ingest preset and rules reach the source`() {
        val none = create(SourceConfig(SourceType.MARKDOWN, "markdown/manuscript-h1.md"), IngestConfig(IngestPreset.NONE))
        assertTrue("*glass*" in none.load("prologue").text)

        val rules = IngestConfig(rules = listOf(IngestRule.Replace("glass", "GLASS")))
        assertEquals("The orchard was planted the year the GLASS rain fell.", create(SourceConfig(SourceType.MARKDOWN, "markdown/manuscript-h1.md"), rules).load("prologue").text)

        val neo = create(SourceConfig(SourceType.NEO, "neo-library", book = "Winter Ledger"), IngestConfig(rules = listOf(IngestRule.Replace("Tomas", "T."))))
        assertTrue(neo.load("ch-mg7p1r1-snow").text.startsWith("T. opened"))

        val file = create(SourceConfig(SourceType.FILE, "folder/chapters/02/draft.txt"), IngestConfig(IngestPreset.MARKDOWN))
        assertEquals("Plain text chapter with asterisks kept.\n\n* * *\n\nAfter the break.", file.load("draft").text)
    }

    @Test
    fun `unusable configuration is a ConfigException`() {
        assertFailsWith<ConfigException> { create(SourceConfig(SourceType.FILE, " ")) }
        assertFailsWith<ConfigException> { create(SourceConfig(SourceType.FILE, "book.docx")) }
        assertFailsWith<ConfigException> { create(SourceConfig(SourceType.MARKDOWN, "m.md", split = SplitMode.PATTERN)) }
        assertFailsWith<ConfigException> { create(SourceConfig(SourceType.DOCX, "m.docx", split = SplitMode.PATTERN, splitPattern = "(")) }
        assertFailsWith<ConfigException> {
            create(SourceConfig(SourceType.NEO, "neo-library"), IngestConfig(rules = listOf(IngestRule.DropElements("p[["))))
        }
        assertFailsWith<ConfigException> {
            create(SourceConfig(SourceType.MARKDOWN, "m.md"), IngestConfig(rules = listOf(IngestRule.Replace("(", ""))))
        }
        assertFailsWith<ConfigException> {
            create(SourceConfig(SourceType.FOLDER, "folder"), IngestConfig(rules = listOf(IngestRule.DropBlocksMatching("["))))
        }
    }

    @Test
    fun `creating a source does no I O`() {
        val source = ManuscriptSources.create(SourceConfig(SourceType.MARKDOWN, "missing.md"), IngestConfig(), tmp)
        assertTrue(source.description.endsWith("missing.md"))
        tmp.resolve("missing.md").writeText("# A\n\nx\n\n# B\n\ny\n")
        assertEquals(listOf("a", "b"), source.chapters().map { it.id })
    }
}
