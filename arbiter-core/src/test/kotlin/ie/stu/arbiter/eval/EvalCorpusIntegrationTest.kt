package ie.stu.arbiter.eval

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.project.SourceType
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Loads every corpus case through the project's real factories ([CaseSourceFactory.PROJECT]), exactly as
 * `arbiter eval` will, and checks the result against `expected.yaml` (decision 0706).
 *
 * On a branch where `ManuscriptSources.create`/`ContractSources.create` are still the Phase 1 stand-ins (FILE
 * source and a single legacy YAML file only), a case whose source or contracts are "not supported yet" is
 * **skipped**, not failed. Once the ingest and contracts workstreams are merged these tests run, and any
 * disagreement between the real parsers and the corpus (for example a different Markdown path scheme) fails.
 */
class EvalCorpusIntegrationTest {

    @TestFactory
    fun `every case loads through the project factories and matches its expectations`(): List<DynamicTest> =
        EvalCorpus.loadAll(CorpusLocation.corpusDir).map { case -> DynamicTest.dynamicTest(case.name) { check(case) } }

    private fun check(case: EvalCase) {
        val sources = try {
            CaseSourceFactory.PROJECT.create(case)
        } catch (e: ConfigException) {
            assumeTrue(!isStandIn(e), "skipped until integration: ${e.message}")
            throw e
        }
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

    private fun isStandIn(e: ConfigException) = e.message?.contains("not supported yet") == true

    private fun normalize(s: String) = s.replace(Regex("\\s+"), " ").trim()
}
