package ie.stu.arbiter.verifier

import ie.stu.arbiter.ContextWindowExceededException
import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.llm.LlmOptions
import ie.stu.arbiter.llm.LlmResponse
import ie.stu.arbiter.llm.ReasoningEffort
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.testing.TestChapters
import ie.stu.arbiter.testing.TestContracts
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SimpleChapterVerifierTest {

    private val chapter = TestChapters.chapter()

    private fun reply(status: String, evidence: String? = null) =
        """{"status":"$status","confidence":"high","evidence":${evidence?.let { "\"$it\"" } ?: "null"},"note":null}"""

    @Test
    fun `emits started, batch, verified per contract, then completed with a full report`() = runTest {
        val llm = FakeLlmClient().enqueue(
            LlmResponse(reply("satisfied", "Renick Val wiped the sweat"), promptTokens = 100, outputTokens = 20),
            LlmResponse(reply("not_found"), promptTokens = 110, outputTokens = 10),
        )
        val contracts = TestContracts.set(
            TestContracts.contract("must_establish.name", "Renick is named"),
            TestContracts.contract("must_occur[0]", "A dragon attacks"),
        )

        val events = SimpleChapterVerifier(llm).verify(chapter, contracts).toList()

        assertEquals(
            listOf("Started", "BatchStarted", "ContractVerified", "BatchStarted", "ContractVerified", "Completed"),
            events.map { it::class.simpleName },
        )
        assertTrue(events.all { it.chapter == chapter.ref })
        val verified = events.filterIsInstance<VerificationEvent.ContractVerified>()
        assertEquals(listOf(1, 2), verified.map { it.index })
        assertEquals(listOf(2, 2), verified.map { it.total })

        val report = (events.last() as VerificationEvent.Completed).report
        assertEquals(listOf(VerificationStatus.SATISFIED, VerificationStatus.NOT_FOUND), report.results.map { it.status })
        assertEquals(1, report.summary.satisfied)
        assertEquals(chapter.sourceDescription, report.source)
        assertEquals(listOf("test"), report.contractSources)
        assertEquals(2, report.stats.llmCalls)
        assertEquals(210L, report.stats.promptTokens)
        assertEquals(30L, report.stats.outputTokens)
        assertEquals("fake", report.stats.backend)
        assertEquals(SimpleChapterVerifier.PROMPT_VERSION, report.stats.promptVersion)
        assertTrue(report.results.all { it.durationMs != null && !it.fromCache })
    }

    @Test
    fun `evidence quotes are located in the chapter text`() = runTest {
        val llm = FakeLlmClient().enqueueText(
            reply("satisfied", "you're late,"),     // straight apostrophe vs the text's curly one
        )
        val contracts = TestContracts.set(TestContracts.contract("must_occur[0]", "Mara scolds Renick"))

        val report = SimpleChapterVerifier(llm).verify(chapter, contracts).toList()
            .filterIsInstance<VerificationEvent.Completed>().single().report

        val evidence = report.results.single().evidence.single()
        assertTrue(evidence.verified)
        assertEquals("You’re late,", evidence.span!!.substringOf(chapter.text))
    }

    @Test
    fun `unlocatable quotes stay unverified`() = runTest {
        val llm = FakeLlmClient().enqueueText(reply("satisfied", "a sentence that is not there"))
        val contracts = TestContracts.set(TestContracts.contract("must_occur[0]"))

        val result = SimpleChapterVerifier(llm).verify(chapter, contracts).toList()
            .filterIsInstance<VerificationEvent.ContractVerified>().single().result

        assertEquals(false, result.evidence.single().verified)
        assertNull(result.evidence.single().span)
    }

    @Test
    fun `unusable replies and non-backend errors become ERROR results and the run continues`() = runTest {
        val llm = FakeLlmClient()
            .enqueueText("I think it's fine")
            .enqueueError(ContextWindowExceededException(requiredTokens = 200_000, availableTokens = 131_072))
            .enqueueText(reply("satisfied"))
        val contracts = TestContracts.set(
            TestContracts.contract("must_occur[0]"),
            TestContracts.contract("must_occur[1]"),
            TestContracts.contract("must_occur[2]"),
        )

        val events = SimpleChapterVerifier(llm).verify(chapter, contracts).toList()

        val report = assertIs<VerificationEvent.Completed>(events.last()).report
        assertEquals(
            listOf(VerificationStatus.ERROR, VerificationStatus.ERROR, VerificationStatus.SATISFIED),
            report.results.map { it.status },
        )
        assertTrue(report.results[1].error!!.contains("200000"))
        assertEquals(2, report.summary.errors)
    }

    @Test
    fun `backend unavailable ends the run with Failed and a partial report`() = runTest {
        val llm = FakeLlmClient()
            .enqueueText(reply("satisfied"))
            .enqueueError(LlmConnectionException("Ollama is not running"))
        val contracts = TestContracts.set(
            TestContracts.contract("must_occur[0]"),
            TestContracts.contract("must_occur[1]"),
            TestContracts.contract("must_occur[2]"),
        )

        val events = SimpleChapterVerifier(llm).verify(chapter, contracts).toList()

        val failed = assertIs<VerificationEvent.Failed>(events.last())
        assertIs<LlmConnectionException>(failed.error)
        assertEquals(listOf("must_occur[0]"), failed.partialReport!!.results.map { it.contract.path.value })
        assertEquals(2, llm.requestCount, "no calls after the failure")
        assertTrue(events.none { it is VerificationEvent.Completed })
    }

    @Test
    fun `failure before any result has no partial report`() = runTest {
        val llm = FakeLlmClient().enqueueError(LlmConnectionException("down"))
        val events = SimpleChapterVerifier(llm).verify(chapter, TestContracts.set(TestContracts.contract("must_occur[0]"))).toList()
        assertNull(assertIs<VerificationEvent.Failed>(events.last()).partialReport)
    }

    @Test
    fun `section-scoped contracts are judged on the section and missing sections are ERROR`() = runTest {
        val sectioned = TestChapters.sectioned(listOf("sec-a" to "Alpha scene text.", "sec-b" to "Beta scene text."))
        val llm = FakeLlmClient().enqueueText(reply("satisfied"))
        val contracts = TestContracts.set(
            TestContracts.contract("outline.sec-b", "Beta happens", ContractCategory.OUTLINE, ContractScope.Section("sec-b")),
            TestContracts.contract("outline.sec-z", "Zeta happens", ContractCategory.OUTLINE, ContractScope.Section("sec-z")),
        )

        val report = SimpleChapterVerifier(llm).verify(sectioned, contracts).toList()
            .filterIsInstance<VerificationEvent.Completed>().single().report

        val prompt = llm.requests.single().user
        assertTrue("Beta scene text." in prompt && "Alpha scene text." !in prompt)
        assertEquals(VerificationStatus.ERROR, report.results[1].status)
        assertTrue(report.results[1].error!!.contains("sec-z"))
    }

    @Test
    fun `empty contract set completes without calling the model`() = runTest {
        val llm = FakeLlmClient()
        val events = SimpleChapterVerifier(llm).verify(chapter, TestContracts.set()).toList()

        assertEquals(listOf("Started", "Completed"), events.map { it::class.simpleName })
        assertEquals(0, llm.requestCount)
    }

    @Test
    fun `base llm options and reasoning flow into requests`() = runTest {
        val llm = FakeLlmClient().respondWith { LlmResponse(reply("satisfied")) }
        val contracts = TestContracts.set(TestContracts.contract("must_occur[0]"))
        val base = LlmOptions(temperature = 0.2, seed = 7, contextTokens = 16384)

        SimpleChapterVerifier(llm).verify(chapter, contracts, VerifyOptions(reasoning = ReasoningEffort.HIGH, llmOptions = base)).toList()
        SimpleChapterVerifier(llm).verify(chapter, contracts, VerifyOptions(reasoning = ReasoningEffort.HIGH, reasoningOff = true, llmOptions = base)).toList()

        assertEquals(base.copy(reasoning = ReasoningEffort.HIGH), llm.requests[0].options)
        assertEquals(base.copy(reasoning = null), llm.requests[1].options)
    }

    @Test
    fun `chapter and contract warnings are copied into the report`() = runTest {
        val warned = TestChapters.chapter(warnings = listOf("Chapter file was empty"))
        val contracts = TestContracts.set(warnings = listOf(ContractWarning("Unknown key 'pacing'", Severity.WARNING, "c.yaml", 4)))

        val report = SimpleChapterVerifier(FakeLlmClient()).verify(warned, contracts).toList()
            .filterIsInstance<VerificationEvent.Completed>().single().report

        assertEquals(listOf("Chapter file was empty", "c.yaml:4: warning: Unknown key 'pacing'"), report.warnings)
    }
}
