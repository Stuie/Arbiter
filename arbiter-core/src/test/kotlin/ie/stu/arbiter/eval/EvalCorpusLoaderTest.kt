package ie.stu.arbiter.eval

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.project.SourceType
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class EvalCorpusLoaderTest {

    @TempDir
    lateinit var corpus: Path

    private fun writeCase(
        name: String,
        manifest: String = "name: $name\nchapter: \"1\"\n",
        config: String? = "source:\n  type: file\n  path: chapter.md\n",
        expected: String? = "\"must_occur[0]\": satisfied\n",
    ): Path {
        val dir = corpus.resolve(name).createDirectories()
        dir.resolve("case.yaml").writeText(manifest)
        config?.let { dir.resolve("arbiter.yaml").writeText(it) }
        expected?.let { dir.resolve("expected.yaml").writeText(it) }
        return dir
    }

    @Test
    fun `discovers case folders sorted by name and ignores other folders`() {
        writeCase("b-case")
        writeCase("a-case")
        corpus.resolve("not-a-case").createDirectories()
        corpus.resolve("README.md").writeText("x")

        assertEquals(listOf("a-case", "b-case"), EvalCorpus.discover(corpus).map { it.fileName.toString() })
        assertEquals(listOf("a-case", "b-case"), EvalCorpus.loadAll(corpus).map { it.name })
    }

    @Test
    fun `loads a case's metadata, project config and expectations`() {
        writeCase(
            "alpha",
            manifest = "name: alpha\ntitle: Alpha\ndescription: A test\ntags: [x, y]\nchapter: ch-1\n",
            expected = "\"must_occur[0]\": [not_found, violated]\n",
        )
        val case = EvalCorpus.load(corpus.resolve("alpha"))

        assertEquals("alpha", case.name)
        assertEquals(corpus.resolve("alpha").toAbsolutePath().normalize(), case.dir)
        assertEquals("Alpha", case.manifest.title)
        assertEquals(listOf("x", "y"), case.manifest.tags)
        assertEquals("ch-1", case.manifest.chapter)
        assertEquals(SourceType.FILE, case.config.source.type)
        assertEquals(listOf(VerificationStatus.NOT_FOUND, VerificationStatus.VIOLATED), case.expected.single().acceptable)
    }

    @Test
    fun `loads only the named cases, in the given order`() {
        writeCase("one")
        writeCase("two")
        writeCase("three")
        assertEquals(listOf("three", "one"), EvalCorpus.loadAll(corpus, listOf("three", "one", "three")).map { it.name })
    }

    @Test
    fun `an unknown case name lists the available cases`() {
        writeCase("one")
        val e = assertFailsWith<ConfigException> { EvalCorpus.loadAll(corpus, listOf("nope")) }
        assertTrue("'nope'" in e.message!! && "Available: one" in e.message!!, e.message)
    }

    @Test
    fun `the manifest name must match the folder`() {
        writeCase("folder", manifest = "name: other\n")
        val e = assertFailsWith<ConfigException> { EvalCorpus.load(corpus.resolve("folder")) }
        assertTrue("does not match the case folder name 'folder'" in e.message!!, e.message)
    }

    @Test
    fun `a manifest without a name takes the folder name`() {
        writeCase("unnamed", manifest = "chapter: \"1\"\n")
        assertEquals("unnamed", EvalCorpus.load(corpus.resolve("unnamed")).name)
    }

    @Test
    fun `unknown manifest keys are errors`() {
        writeCase("typo", manifest = "name: typo\nchaptr: 1\n")
        val e = assertFailsWith<ConfigException> { EvalCorpus.load(corpus.resolve("typo")) }
        assertTrue("unknown key 'chaptr'" in e.message!!, e.message)
        assertEquals(2, e.line)
    }

    @Test
    fun `missing or invalid files are reported`() {
        writeCase("no-config", config = null)
        assertTrue("no project config file" in assertFailsWith<ConfigException> { EvalCorpus.load(corpus.resolve("no-config")) }.message!!)

        writeCase("no-expected", expected = null)
        assertTrue("no expected verdicts file" in assertFailsWith<ConfigException> { EvalCorpus.load(corpus.resolve("no-expected")) }.message!!)

        writeCase("empty-expected", expected = "# todo\n")
        assertTrue("lists no expected verdicts" in assertFailsWith<ConfigException> { EvalCorpus.load(corpus.resolve("empty-expected")) }.message!!)

        writeCase("bad-config", config = "source:\n  type: nowhere\n  path: x\n")
        assertFailsWith<ConfigException> { EvalCorpus.load(corpus.resolve("bad-config")) }
    }

    @Test
    fun `the expected file name can be changed in the manifest`() {
        val dir = writeCase("custom", manifest = "expected: verdicts.yaml\n", expected = null)
        dir.resolve("verdicts.yaml").writeText("\"must_not[0]\": violated\n")
        assertEquals("must_not[0]", EvalCorpus.load(dir).expected.single().path.value)
    }

    @Test
    fun `a missing corpus directory is a config error`() {
        assertFailsWith<ConfigException> { EvalCorpus.discover(corpus.resolve("missing")) }
    }

    @Test
    fun `chapter selection by id, order and title, and its errors`() {
        val chapters = listOf(
            ChapterRef("ch-a", "Arrival", 1),
            ChapterRef("ch-b", "Storm", 2),
            ChapterRef("ch-c", "storm", 3),
            ChapterRef("2", null, 4),
        )
        assertEquals("ch-a", ChapterSelector.select(chapters, "ch-a", "t").id)
        assertEquals("2", ChapterSelector.select(chapters, "2", "t").id, "an exact id wins over an order number")
        assertEquals("ch-c", ChapterSelector.select(chapters, "3", "t").id)
        assertEquals("ch-a", ChapterSelector.select(chapters, "ARRIVAL", "t").id)
        assertEquals("ch-a", ChapterSelector.select(listOf(chapters[0]), null, "t").id)
        assertTrue("matches 2 chapters" in assertFailsWith<ConfigException> { ChapterSelector.select(chapters, "STORM", "t") }.message!!)
        assertTrue("no chapter matches 'nope'" in assertFailsWith<ConfigException> { ChapterSelector.select(chapters, "nope", "t") }.message!!)
        assertTrue("must name its chapter" in assertFailsWith<ConfigException> { ChapterSelector.select(chapters, null, "t") }.message!!)
    }

    @Test
    fun `case files are read as strict UTF-8`() {
        val dir = writeCase("latin1")
        Files.write(dir.resolve("expected.yaml"), byteArrayOf(0x22, 0x61, 0x22, 0x3A, 0x20, 0xE9.toByte(), 0x0A))
        assertFailsWith<ie.stu.arbiter.FileReadException> { EvalCorpus.load(dir) }
    }

    @Test
    fun `a book case scopes its expected verdicts and takes no chapter`() {
        val dir = writeCase(
            "book-case",
            manifest = "name: book-case\nbook: true\nfinal: true\n",
            config = "source:\n  type: markdown\n  path: manuscript.md\n  split: heading1\n",
            expected = "\"book/canon[0]\": satisfied\n\"2/must_occur[0]\": not_found\n",
        )
        val case = EvalCorpus.load(dir)
        assertTrue(case.manifest.book && case.manifest.final)
        assertEquals(listOf("book/canon[0]", "2/must_occur[0]"), case.expected.map { it.key })
        assertEquals("2/must_occur[0]", case.expectationForKey("2/must_occur[0]")?.key)
        assertEquals(null, case.expectationFor(ie.stu.arbiter.model.ContractPath("must_occur[0]")), "a scoped verdict is not a chapter case's")

        writeCase("with-chapter", manifest = "book: true\nchapter: \"1\"\n", expected = "\"book/canon[0]\": satisfied\n")
        val e = assertFailsWith<ConfigException> { EvalCorpus.load(corpus.resolve("with-chapter")) }
        assertTrue("takes no 'chapter:'" in e.message!!, e.message)

        writeCase("unscoped", manifest = "book: true\n", expected = "\"canon[0]\": satisfied\n")
        assertTrue("needs a scope" in assertFailsWith<ConfigException> { EvalCorpus.load(corpus.resolve("unscoped")) }.message!!)

        writeCase("final-alone", manifest = "chapter: \"1\"\nfinal: true\n")
        assertTrue("only to book cases" in assertFailsWith<ConfigException> { EvalCorpus.load(corpus.resolve("final-alone")) }.message!!)
    }
}
