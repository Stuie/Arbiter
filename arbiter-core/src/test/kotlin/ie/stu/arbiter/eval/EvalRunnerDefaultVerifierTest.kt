package ie.stu.arbiter.eval

import ie.stu.arbiter.FacadeFixtures
import ie.stu.arbiter.text.TolerantQuoteLocator
import ie.stu.arbiter.text.TypographicNormalizer
import ie.stu.arbiter.verifier.DefaultChapterVerifier
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Runs the committed corpus end to end through the production [DefaultChapterVerifier] (prompt v2, batching,
 * reply parsing, evidence location) and [CaseSourceFactory.PROJECT] (the real ingest and contract sources), with a
 * fake model that answers like a perfect one: every contract gets its expected verdict and, as evidence, the
 * passage `expected.yaml` quotes. Book cases run through the facade instead; `EvalCorpusIntegrationTest` checks
 * them with oracles.
 *
 * This replaces EVL's Phase 1 test against the deleted `SimpleChapterVerifier` stand-in (decisions 0706, 0800).
 */
class EvalRunnerDefaultVerifierTest {

    @Test
    fun `a perfect model scores 100 percent on every case with located evidence`() = runTest {
        val cases = EvalCorpus.loadAll(CorpusLocation.corpusDir).filter { !it.manifest.book }
        assertEquals(6, cases.size, "chapter cases: ${cases.map { it.name }}")
        for (case in cases) {
            val llm = FacadeFixtures.perfectModel(case)
            val verifier = DefaultChapterVerifier(llm, normalizer = TypographicNormalizer(), quoteLocator = TolerantQuoteLocator())

            val report = EvalRunner(verifier).runToReport(listOf(case))

            assertEquals(Metrics.of(case.expected.size, 0, 0), report.overall, "${case.name}: ${EvalReportFormat.text(report)}")
            assertEquals(0, report.errors, case.name)
            assertTrue(llm.requestCount in 1 until case.expected.size, "${case.name}: batched, ${llm.requestCount} calls")
            assertEquals("fake-model", report.model)
            val quoted = case.expected.count { it.quotes.isNotEmpty() }
            assertTrue(quoted > 0, case.name)
            assertEquals(quoted, report.evidence.quotes, case.name)
            assertEquals(quoted, report.evidence.verifiedQuotes, "${case.name}: every expected quote is found in the ingested text")
        }
    }
}
