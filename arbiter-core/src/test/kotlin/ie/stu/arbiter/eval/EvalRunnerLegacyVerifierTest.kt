package ie.stu.arbiter.eval

import ie.stu.arbiter.llm.LlmResponse
import ie.stu.arbiter.project.SourceType
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.verifier.SimpleChapterVerifier
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Runs the committed corpus end to end through a real [ie.stu.arbiter.verifier.ChapterVerifier] and a
 * [FakeLlmClient] that answers like a perfect model: each reply carries the expected status and, as evidence,
 * the passage `expected.yaml` quotes. This exercises corpus loading, the verifier's prompt/parse/quote-location
 * path and the runner's scoring together.
 *
 * It uses the Phase 1 stand-in [SimpleChapterVerifier] (its v1 prompt names each contract with a `- Path:` line)
 * and the test-side [SpecContractReader] for contracts. **At integration:** switch it to the real verifier and
 * [CaseSourceFactory.PROJECT], adapting [pathOf] to the new prompt, or delete it (decision 0706).
 */
class EvalRunnerLegacyVerifierTest {

    private val pathLine = Regex("^- Path: (.+)$", RegexOption.MULTILINE)

    private fun pathOf(prompt: String): String = requireNotNull(pathLine.find(prompt)) { "no path in prompt" }.groupValues[1].trim()

    @Test
    fun `a perfect model scores 100 percent on every file case with located evidence`() = runTest {
        val cases = EvalCorpus.loadAll(CorpusLocation.corpusDir).filter { it.config.source.type == SourceType.FILE }
        for (case in cases) {
            val llm = FakeLlmClient().respondWith { request ->
                val expected = requireNotNull(case.expectationFor(ie.stu.arbiter.model.ContractPath(pathOf(request.user))))
                val reply = buildJsonObject {
                    put("status", JsonPrimitive(expected.preferred.name.lowercase()))
                    put("confidence", JsonPrimitive("high"))
                    put("evidence", expected.quotes.firstOrNull()?.let(::JsonPrimitive) ?: JsonNull)
                    put("note", JsonNull)
                }
                LlmResponse(reply.toString(), promptTokens = 1_000, outputTokens = 50)
            }

            val report = EvalRunner(SimpleChapterVerifier(llm), SpecContractReader.SOURCES).runToReport(listOf(case))

            assertEquals(Metrics.of(case.expected.size, 0, 0), report.overall, "${case.name}: ${EvalReportFormat.text(report)}")
            assertEquals(case.expected.size, llm.requestCount, case.name)
            assertEquals(1_000L * case.expected.size, report.tokens.promptTokens)
            assertEquals("fake-model", report.model)
            val quoted = case.expected.count { it.quotes.isNotEmpty() }
            assertTrue(quoted > 0, case.name)
            assertEquals(quoted, report.evidence.quotes, case.name)
            assertEquals(quoted, report.evidence.verifiedQuotes, "${case.name}: every expected quote is found in the ingested text")
        }
    }
}
