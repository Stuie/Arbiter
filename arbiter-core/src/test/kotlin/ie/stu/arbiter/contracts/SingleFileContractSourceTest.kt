package ie.stu.arbiter.contracts

import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.WatchTarget
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractFormat
import ie.stu.arbiter.testing.TestChapters
import ie.stu.arbiter.testing.TestContracts
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SingleFileContractSourceTest {

    @TempDir
    lateinit var dir: Path

    private val chapter = TestChapters.chapter()

    @Test
    fun `reads contracts from one yaml file`() {
        val file = dir.resolve("contracts.yaml")
        file.writeText("must_occur:\n  - \"Renick leaves town\"\nmust_not:\n  - \"No exposition dump\"\n")

        val set = SingleFileContractSource(file).contractsFor(chapter)

        assertEquals(listOf("must_occur[0]", "must_not[0]"), set.contracts.map { it.path.value })
        assertEquals(listOf(ContractCategory.MUST_OCCUR, ContractCategory.MUST_NOT), set.contracts.map { it.category })
        assertEquals(listOf(file.toString()), set.sources)
        assertFalse(set.hasErrors)
    }

    @Test
    fun `reads a Markdown checklist by extension`() {
        val file = dir.resolve("contracts.md").apply { writeText("## Must occur\n- Renick leaves town\n") }

        val contract = SingleFileContractSource(file).contractsFor(chapter).contracts.single()

        assertEquals("must_occur[0]", contract.path.value)
        assertEquals(ContractFormat.MARKDOWN, contract.origin?.format)
    }

    @Test
    fun `the chapter key is not checked in legacy mode`() {
        val file = dir.resolve("contracts.yaml").apply { writeText("chapter: some-other-chapter\nmust_occur:\n  - \"x\"\n") }

        val set = SingleFileContractSource(file).contractsFor(chapter)

        assertEquals(1, set.contracts.size)
        assertTrue(set.warnings.isEmpty())
    }

    @Test
    fun `parse warnings are part of the set`() {
        val file = dir.resolve("contracts.yaml").apply { writeText("pacing:\n  - \"brisk\"\nmust_occur:\n  - \"x\"\n") }

        val set = SingleFileContractSource(file).contractsFor(chapter)

        assertEquals(Severity.WARNING, set.warnings.single().severity)
        assertEquals(file.toString(), set.warnings.single().file)
    }

    @Test
    fun `malformed yaml becomes an ERROR warning instead of an exception`() {
        val file = dir.resolve("contracts.yaml")
        file.writeText("must_occur:\n  - \"unterminated\nmust_not: [\n")

        val source = SingleFileContractSource(file)
        val set = source.contractsFor(chapter)

        assertTrue(set.isEmpty())
        assertTrue(set.hasErrors)
        val warning = set.warnings.single()
        assertEquals(Severity.ERROR, warning.severity)
        assertEquals(file.toString(), warning.file)
        assertEquals(listOf(warning), source.lint(listOf(chapter.ref)))
    }

    @Test
    fun `missing and non-UTF-8 files become ERROR warnings`() {
        val missing = SingleFileContractSource(dir.resolve("nope.yaml")).contractsFor(chapter)
        assertTrue(missing.hasErrors)

        val latin1 = dir.resolve("latin1.yaml").apply { writeBytes(byteArrayOf(0x6D, 0x3A, 0x20, 0xE9.toByte(), 0xFF.toByte())) }
        val bad = SingleFileContractSource(latin1).contractsFor(chapter)
        assertTrue(bad.hasErrors)
        assertTrue(bad.warnings.single().message.contains("UTF-8"))
    }

    @Test
    fun `watches the file and maps changes to every chapter`() {
        val file = dir.resolve("contracts.yaml").apply { writeText("") }
        val source = SingleFileContractSource(file)
        val refs = listOf(chapter.ref)

        assertTrue(source.watchTargets().single().matches(file))
        assertEquals(setOf(chapter.ref.id), source.affectedChapters(file, refs))
        assertEquals(emptySet(), source.affectedChapters(dir.resolve("draft.md"), refs))
        assertTrue(source.lint(refs).isEmpty())
    }

    @Test
    fun `the Phase 1 name still works`() {
        val file = dir.resolve("contracts.yaml").apply { writeText("must_occur:\n  - \"x\"\n") }
        val source: YamlFileContractSource = YamlFileContractSource(file)
        assertEquals(1, source.contractsFor(chapter).contracts.size)
    }

    @Test
    fun `default affectedChapters is null for watched files and empty otherwise`() {
        val file = dir.resolve("c.yaml")
        val source = object : ContractSource {
            override fun contractsFor(chapter: ManuscriptChapter) = ContractSet.EMPTY
            override fun watchTargets() = listOf(WatchTarget.forFile(file))
            override fun lint(chapters: List<ChapterRef>) = emptyList<ContractWarning>()
        }
        assertEquals(null, source.affectedChapters(file, emptyList()))
        assertEquals(emptySet(), source.affectedChapters(dir.resolve("other.yaml"), emptyList()))
    }

    @Test
    fun `warnings render with location and severity`() {
        assertEquals("c.yaml:3: warning: Unknown key", ContractWarning("Unknown key", Severity.WARNING, "c.yaml", 3).render())
        assertEquals("c.yaml: error: Unreadable", ContractWarning("Unreadable", Severity.ERROR, "c.yaml").render())
        assertEquals("info: Short", ContractWarning("Short", Severity.INFO).render())
    }

    @Test
    fun `contract sets concatenate`() {
        val a = ContractSet(listOf(TestContracts.contract("must_occur[0]")), emptyList(), listOf("a"))
        val b = ContractSet(emptyList(), listOf(ContractWarning("w", Severity.INFO)), listOf("b"))
        val sum = a + b
        assertEquals(1, sum.contracts.size)
        assertEquals(1, sum.warnings.size)
        assertEquals(listOf("a", "b"), sum.sources)
        assertFalse(sum.hasErrors)
        assertTrue(ContractSet.EMPTY.isEmpty())
    }
}
