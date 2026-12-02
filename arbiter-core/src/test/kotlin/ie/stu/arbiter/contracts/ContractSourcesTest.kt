package ie.stu.arbiter.contracts

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.ingest.AuthorNote
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.NoteKind
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.project.ContractsConfig
import ie.stu.arbiter.project.SourceConfig
import ie.stu.arbiter.project.SourceType
import ie.stu.arbiter.testing.TestChapters
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ContractSourcesTest {

    @TempDir
    lateinit var project: Path

    private fun write(relative: String, text: String): Path =
        project.resolve(relative).also { it.parent.createDirectories(); it.writeText(text) }

    private val card = AuthorNote(NoteKind.OUTLINE_CARD, "Renick leaves before dawn")

    @Test
    fun `legacy mode reads exactly the given YAML file and adds outline cards and lint`() {
        val legacy = write("contracts.yaml", "must_occur:\n  - \"Renick leaves town\"\n  - \"Short\"\n")
        write("contracts/other.yaml", "chapter: ch-1\nmust_occur:\n  - \"Must not be read in legacy mode\"\n")
        val chapter = TestChapters.chapter(notes = listOf(card))

        val source = ContractSources.create(ContractsConfig(), project, legacyFile = legacy)
        val set = source.contractsFor(chapter)

        assertEquals(listOf("must_occur[0]", "must_occur[1]", "outline.chapter"), set.contracts.map { it.path.value })
        assertEquals(listOf(legacy.toString(), "outline cards: test: ch-1"), set.sources)
        assertEquals(listOf(Severity.INFO), set.warnings.map { it.severity })   // "Short" is very short
        assertEquals(listOf(legacy.toAbsolutePath().normalize().parent), source.watchTargets().map { it.directory })
        assertTrue(source.lint(listOf(chapter.ref)).isEmpty())
    }

    @Test
    fun `legacy mode accepts a Markdown checklist`() {
        val legacy = write("contracts.md", "## Must occur\n- Renick leaves town\n")

        val set = ContractSources.create(ContractsConfig(), project, legacyFile = legacy).contractsFor(TestChapters.chapter())

        assertEquals(listOf("must_occur[0]"), set.contracts.map { it.path.value })
    }

    @Test
    fun `legacy CLAUDE md example parses through the factory with unique paths`() {
        val legacy = write("contracts.yaml", resource("contracts/claude-md-example.yaml"))

        val set = ContractSources.create(ContractsConfig(), project, legacyFile = legacy).contractsFor(TestChapters.chapter())

        assertEquals(12, set.contracts.size)
        assertEquals(12, set.contracts.map { it.path }.toSet().size)
        assertFalse(set.hasErrors)
    }

    @Test
    fun `project mode reads the contracts directory by chapter`() {
        write("contracts/ch1.md", "---\nchapter: ch-1\n---\n## Must occur\n- Renick finds the letter\n")
        write("contracts/ch2.yaml", "chapter: 2\nmust_occur:\n  - \"The storm breaks over the town\"\n")

        val source = ContractSources.create(ContractsConfig(), project)

        assertEquals(listOf("Renick finds the letter"), source.contractsFor(TestChapters.chapter()).contracts.map { it.description })
        assertEquals(
            listOf("The storm breaks over the town"),
            source.contractsFor(TestChapters.chapter(id = "ch-2", order = 2)).contracts.map { it.description },
        )
        assertEquals(1, source.watchTargets().size)
        val unknown = source.lint(listOf(TestChapters.ref()))
        assertEquals("contracts/ch2.yaml", unknown.single().file)
    }

    @Test
    fun `project mode honours a custom contracts dir and reports a missing one`() {
        write("plans/ch1.yaml", "chapter: ch-1\nmust_occur:\n  - \"Renick finds the letter\"\n")

        val custom = ContractSources.create(ContractsConfig(dir = "plans"), project)
        assertEquals(1, custom.contractsFor(TestChapters.chapter()).contracts.size)

        val missing = ContractSources.create(ContractsConfig(), project)
        assertTrue(missing.contractsFor(TestChapters.chapter()).isEmpty())
        assertEquals(Severity.INFO, missing.lint(listOf(TestChapters.ref())).single().severity)
    }

    @Test
    fun `folder sources combine per-folder files with the contracts directory`() {
        val draft = write("chapters/01/draft.md", "Prose.")
        write("chapters/01/contracts.yaml", "must_occur:\n  - \"Renick leaves town\"\n")
        write("contracts/extra.md", "---\nchapter: 01\n---\n## Must achieve\n- hook: First line earns the second\n")
        val folder = SourceConfig(SourceType.FOLDER, "chapters")
        val chapter = ManuscriptChapter.singleSection(TestChapters.ref("01", null, 1), "Prose.", sourceFiles = listOf(draft))

        val source = ContractSources.create(ContractsConfig(), project, source = folder)
        val set = source.contractsFor(chapter)

        assertEquals(listOf("must_occur[0]", "must_achieve[0].hook"), set.contracts.map { it.path.value })
        assertEquals(listOf("chapters/01/contracts.yaml", "contracts/extra.md"), set.sources)
        assertEquals(2, source.watchTargets().size)
    }

    @Test
    fun `folder sources do not report a missing contracts directory`() {
        write("chapters/01/contracts.yaml", "must_occur:\n  - \"Renick leaves town\"\n")

        val source = ContractSources.create(ContractsConfig(), project, source = SourceConfig(SourceType.FOLDER, "chapters"))

        assertTrue(source.lint(listOf(TestChapters.ref("01", null, 1))).isEmpty())
    }

    @Test
    fun `outline cards follow the config switch`() {
        val chapter = TestChapters.sectioned(
            listOf("sec-a" to "Scene one.", "sec-b" to "Scene two."),
            notes = listOf(card, AuthorNote(NoteKind.OUTLINE_CARD, "Mara refuses to help him", "sec-b")),
        )

        val on = ContractSources.create(ContractsConfig(), project).contractsFor(chapter)
        val off = ContractSources.create(ContractsConfig(outlineCards = false), project).contractsFor(chapter)

        assertEquals(listOf("outline.chapter", "outline.sec-b"), on.contracts.map { it.path.value })
        assertEquals(ContractScope.Section("sec-b"), on.contracts[1].scope)
        assertTrue(off.isEmpty())
    }

    @Test
    fun `a contract file path that collides with an outline card keeps the file's contract`() {
        write("contracts/ch1.yaml", "chapter: ch-1\noutline:\n  chapter: \"From the file, written out in full\"\n")

        val set = ContractSources.create(ContractsConfig(), project).contractsFor(TestChapters.chapter(notes = listOf(card)))

        assertEquals(listOf("From the file, written out in full"), set.contracts.map { it.description })
        assertFalse(set.hasErrors, "overriding a card is intended (decision 0905)")
        assertTrue(set.warnings.single { it.severity == Severity.INFO && "overridden" in it.message }.message.contains("ch1.yaml"))
    }

    @Test
    fun `sources never throw for file problems`() {
        write("contracts/bad.yaml", "chapter: ch-1\nmust_occur: [\n")
        write("contracts/list.yaml", "- just a list\n")
        project.resolve("contracts").resolve("latin1.md").writeBytes(byteArrayOf(0xE9.toByte()))
        project.resolve("contracts").resolve("dir.yaml").createDirectories()
        val legacyMissing = ContractSources.create(ContractsConfig(), project, legacyFile = project.resolve("gone.yaml"))
        val dirSource = ContractSources.create(ContractsConfig(), project)
        val chapter = TestChapters.chapter()

        for (source in listOf(legacyMissing, dirSource)) {
            val set = source.contractsFor(chapter)
            assertTrue(set.hasErrors)
            assertTrue(source.lint(listOf(chapter.ref)).any { it.severity == Severity.ERROR })
            source.affectedChapters(project.resolve("contracts").resolve("bad.yaml"), listOf(chapter.ref))
        }
    }

    @Test
    fun `configuration problems are ConfigExceptions`() {
        assertFailsWith<ConfigException> { ContractSources.create(ContractsConfig(dir = " "), project) }
        assertFailsWith<ConfigException> { ContractSources.create(ContractsConfig(dir = "bad\u0000name"), project) }
    }

    @Test
    fun `the factory returns a composite`() {
        assertIs<CompositeContractSource>(ContractSources.create(ContractsConfig(), project))
    }
}
