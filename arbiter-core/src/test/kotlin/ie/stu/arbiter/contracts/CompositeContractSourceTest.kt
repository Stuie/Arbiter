package ie.stu.arbiter.contracts

import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.WatchTarget
import ie.stu.arbiter.model.ContractFormat
import ie.stu.arbiter.model.ContractOrigin
import ie.stu.arbiter.testing.TestChapters
import ie.stu.arbiter.testing.TestContracts
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompositeContractSourceTest {

    private val chapter = TestChapters.chapter()
    private val refs = listOf(chapter.ref)

    private class Fixed(
        private val set: ContractSet,
        private val lint: List<ContractWarning> = emptyList(),
        private val targets: List<WatchTarget> = emptyList(),
        private val affected: Set<String>? = emptySet(),
    ) : ContractSource {
        override fun contractsFor(chapter: ManuscriptChapter) = set
        override fun watchTargets() = targets
        override fun lint(chapters: List<ChapterRef>) = lint
        override fun affectedChapters(changedFile: Path, chapters: List<ChapterRef>) = affected
    }

    @Test
    fun `paths stay unique across sources - the earlier source wins`() {
        val a = Fixed(
            TestContracts.set(
                TestContracts.contract("outline.chapter", "From the YAML file", origin = ContractOrigin(ContractFormat.YAML, "c.yaml", 4)),
                sources = listOf("c.yaml"),
            )
        )
        val b = Fixed(
            TestContracts.set(
                TestContracts.contract("outline.chapter", "From the outline card", origin = ContractOrigin(ContractFormat.OUTLINE_CARD)),
                TestContracts.contract("outline.sec-1", "Another card", origin = ContractOrigin(ContractFormat.OUTLINE_CARD)),
                sources = listOf("outline cards"),
            )
        )

        val set = CompositeContractSource(listOf(a, b), linter = null).contractsFor(chapter)

        assertEquals(listOf("From the YAML file", "Another card"), set.contracts.map { it.description })
        assertEquals(listOf("c.yaml", "outline cards"), set.sources)
        val note = set.warnings.single()
        assertEquals(Severity.INFO, note.severity, "a contract file overriding an outline card is intended (decision 0305)")
        assertTrue("overridden" in note.message && "c.yaml:4" in note.message, note.message)
        assertTrue(!set.hasErrors)
    }

    @Test
    fun `the same path in two contract files is still an ERROR`() {
        val a = Fixed(TestContracts.set(TestContracts.contract("must_occur[0]", "First", origin = ContractOrigin(ContractFormat.YAML, "a.yaml", 2))))
        val b = Fixed(TestContracts.set(TestContracts.contract("must_occur[0]", "Second", origin = ContractOrigin(ContractFormat.MARKDOWN, "b.md", 3))))

        val set = CompositeContractSource(listOf(a, b), linter = null).contractsFor(chapter)

        assertEquals(listOf("First"), set.contracts.map { it.description })
        val error = set.warnings.single()
        assertEquals(Severity.ERROR, error.severity)
        assertTrue("a.yaml:2" in error.message && error.file == "b.md", error.message)
    }

    @Test
    fun `the linter adds its warnings after the sources' warnings`() {
        val parseWarning = ContractWarning("Unknown key", Severity.WARNING, "c.yaml", 1)
        val source = Fixed(TestContracts.set(TestContracts.contract("must_occur[0]", "Short"), warnings = listOf(parseWarning)))

        val set = CompositeContractSource(listOf(source)).contractsFor(chapter)

        assertEquals(listOf(Severity.WARNING, Severity.INFO), set.warnings.map { it.severity })
        assertEquals(parseWarning, set.warnings.first())
    }

    @Test
    fun `lint and watch targets concatenate, affected chapters are a union unless one source cannot tell`() {
        val w1 = ContractWarning("one", Severity.WARNING)
        val w2 = ContractWarning("two", Severity.ERROR)
        val t1 = WatchTarget(Path.of("a"), recursive = false)
        val t2 = WatchTarget(Path.of("b"), recursive = true)
        val a = Fixed(ContractSet.EMPTY, listOf(w1), listOf(t1), setOf("ch-1"))
        val b = Fixed(ContractSet.EMPTY, listOf(w2), listOf(t2), setOf("ch-2"))
        val unknown = Fixed(ContractSet.EMPTY, affected = null)

        assertEquals(listOf(w1, w2), CompositeContractSource(listOf(a, b)).lint(refs))
        assertEquals(listOf(t1, t2), CompositeContractSource(listOf(a, b)).watchTargets())
        assertEquals(setOf("ch-1", "ch-2"), CompositeContractSource(listOf(a, b)).affectedChapters(Path.of("x"), refs))
        assertNull(CompositeContractSource(listOf(a, unknown)).affectedChapters(Path.of("x"), refs))
        assertEquals(ContractSet.EMPTY, CompositeContractSource(emptyList()).contractsFor(chapter))
    }
}
