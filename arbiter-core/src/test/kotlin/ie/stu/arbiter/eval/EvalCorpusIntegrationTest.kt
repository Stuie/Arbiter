package ie.stu.arbiter.eval

import ie.stu.arbiter.ChapterSelectors
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.project.SourceType
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Loads every corpus case through the project's real factories ([CaseSourceFactory.PROJECT]), exactly as
 * `arbiter eval` will, and checks the result against `expected.yaml` (decision 0706).
 *
 * A book case (decision 0707) runs end to end through the real facade with oracles: each chapter's contracts get
 * their preferred expected verdicts, and so do the comparisons. Every result must then be listed, every listed
 * result produced, and the Book section's verdicts, which the facade combines from the chapters' shares and counts
 * from the real text, must be the expected ones.
 *
 * Any disagreement between the real ingest and contract parsers and the corpus (for example a different Markdown
 * path scheme) fails. Before integration these cases were skipped while the Phase 1 stand-ins rejected contract
 * directories and Neo sources; that escape hatch was removed at integration (decision 0800).
 */
class EvalCorpusIntegrationTest {

    @TestFactory
    fun `every case loads through the project factories and matches its expectations`(): List<DynamicTest> =
        EvalCorpus.loadAll(CorpusLocation.corpusDir).map { case -> DynamicTest.dynamicTest(case.name) { check(case) } }

    private fun check(case: EvalCase) {
        if (case.manifest.book) return checkBook(case)
        val sources = CaseSourceFactory.PROJECT.create(case)
        val ref = ChapterSelector.select(sources.manuscript.chapters(), case.manifest.chapter, case.name)
        val chapter = sources.manuscript.load(ref.id)
        val contracts = sources.contracts.contractsFor(chapter)

        assertFalse(contracts.warnings.any { it.severity == Severity.ERROR }, "${case.name}: ${contracts.warnings.map { it.render() }}")
        assertEquals(
            case.expected.map { it.path.value }.sorted(),
            contracts.contracts.map { it.path.value }.sorted(),
            "${case.name}: expected.yaml paths vs the contract set built by ContractSources",
        )

        val text = normalize(chapter.text)
        for (e in case.expected) {
            for (q in e.quotes) assertTrue(normalize(q) in text, "${case.name} ${e.path}: quote not in ingested text: $q")
            for (a in e.absent) assertFalse(text.contains(a, ignoreCase = true), "${case.name} ${e.path}: '$a' in ingested text")
        }
        if (case.config.source.type == SourceType.NEO) {
            assertFalse("⚑" in chapter.text, "placeholder marks are not prose")
            assertEquals(2, chapter.placeholderCount)
            val outlineNotes = contracts.contracts.filter { it.path.value.startsWith("outline.") }
            assertEquals(5, outlineNotes.size)
            for (note in outlineNotes) {
                assertFalse(normalize(note.description) in text, "outline note leaked into the text: ${note.description}")
            }
            assertTrue(ManuscriptChapter.SCENE_BREAK in chapter.text)
        }

        // the whole pipeline scores perfectly with an oracle verifier
        runTest {
            val report = EvalRunner(
                ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, case.expectationFor(c.path)!!.preferred) },
            ).runToReport(listOf(case))
            assertEquals(Metrics.of(case.expected.size, 0, 0), report.overall, "${case.name}: ${report.warnings}")
        }
    }

    private fun checkBook(case: EvalCase) {
        val sources = CaseSourceFactory.PROJECT.create(case)
        val chapters = sources.manuscript.chapters()
        val texts = chapters.associate { it.id to normalize(sources.manuscript.load(it.id).text) }
        for (ref in chapters) {
            val set = sources.contracts.contractsFor(sources.manuscript.load(ref.id))
            assertFalse(set.warnings.any { it.severity == Severity.ERROR }, "${case.name} ${ref.displayName}: ${set.warnings.map { it.render() }}")
        }
        assertFalse(sources.contracts.lint(chapters).any { it.severity == Severity.ERROR }, "${case.name}: book file lint errors")

        for (e in case.expected) {
            val text = if (e.isBookScope) texts.values.joinToString(" ") else texts.getValue(ChapterSelectors.resolve(chapters, e.scope!!).id)
            for (q in e.quotes) assertTrue(normalize(q) in text, "${case.name} ${e.key}: quote not in ingested text: $q")
            for (a in e.absent) assertFalse(text.contains(a, ignoreCase = true), "${case.name} ${e.key}: '$a' in ingested text")
        }

        runTest {
            val verifier = BookOracleVerifier.of(case, chapters)
            val oracle = BookOracle.of(case, sources)
            val report = EvalRunner(verifier, llm = oracle.llm).runToReport(listOf(case))
            val run = report.cases.single().runs.single()
            assertEquals(null, run.error, case.name)
            val failed = run.trials.filter { it.outcome != TrialOutcome.PASS }
                .map { "${it.path}: expected ${it.acceptable}, got ${it.actual ?: it.missingReason} (${it.note.orEmpty()})" }
            assertEquals(emptyList(), failed, "${case.name}: results that differ from expected.yaml")
            assertEquals(Metrics.of(case.expected.size, 0, 0), report.overall, "${case.name}: ${report.warnings}")
            assertTrue(report.warnings.isEmpty(), "${case.name}: ${report.warnings}")
            assertTrue(run.stepCalls > 0 && run.stepCalls == oracle.llm.requests.size, "the comparison steps are counted")
        }
    }

    private fun normalize(s: String) = s.replace(Regex("\\s+"), " ").trim()
}
