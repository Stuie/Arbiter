package ie.stu.arbiter.eval

import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.text.TolerantQuoteLocator
import ie.stu.arbiter.text.TypographicNormalizer
import ie.stu.arbiter.verifier.DefaultChapterVerifier
import ie.stu.arbiter.verifier.Replies
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Runs the committed corpus end to end through the production [DefaultChapterVerifier] (prompt v2, batching,
 * reply parsing, evidence location) and [CaseSourceFactory.PROJECT] (the real ingest and contract sources), with a
 * [FakeLlmClient] that answers like a perfect model: every contract gets its expected verdict and, as evidence,
 * the passage `expected.yaml` quotes.
 *
 * This replaces EVL's Phase 1 test against the deleted `SimpleChapterVerifier` stand-in (decisions 0706, 0801).
 */
class EvalRunnerDefaultVerifierTest {

    @Test
    fun `a perfect model scores 100 percent on every case with located evidence`() = runTest {
        val cases = EvalCorpus.loadAll(CorpusLocation.corpusDir)
        assertEquals(6, cases.size, "corpus cases: ${cases.map { it.name }}")
        for (case in cases) {
            val llm = FakeLlmClient().respondWith(
                Replies.answering { path ->
                    val expected = requireNotNull(case.expectationFor(ContractPath(path))) { "${case.name}: unexpected $path" }
                    Replies.Answer(verdictFor(path, expected.preferred), expected.quotes.take(1))
                },
            )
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

    /** The prompt-v2 verdict a perfect model gives for [status], in the vocabulary of the contract's polarity. */
    private fun verdictFor(path: String, status: VerificationStatus): String =
        if (path.startsWith("must_not")) {
            when (status) {
                VerificationStatus.SATISFIED -> "absent"
                VerificationStatus.PARTIAL -> "borderline"
                VerificationStatus.VIOLATED -> "present"
                else -> error("$path: a must_not contract cannot expect $status")
            }
        } else {
            when (status) {
                VerificationStatus.SATISFIED -> "fully_met"
                VerificationStatus.PARTIAL -> "partially_met"
                VerificationStatus.NOT_FOUND -> "not_addressed"
                VerificationStatus.VIOLATED -> "contradicted"
                VerificationStatus.ERROR -> error("ERROR is never expected")
            }
        }
}
