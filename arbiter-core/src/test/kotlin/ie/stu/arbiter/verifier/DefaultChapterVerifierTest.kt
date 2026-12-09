package ie.stu.arbiter.verifier

import ie.stu.arbiter.ContextWindowExceededException
import ie.stu.arbiter.LlmAuthException
import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.LlmOutputTruncatedException
import ie.stu.arbiter.LlmResponseException
import ie.stu.arbiter.ModelNotFoundException
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.llm.LlmOptions
import ie.stu.arbiter.llm.LlmResponse
import ie.stu.arbiter.llm.ReasoningEffort
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.testing.TestChapters
import ie.stu.arbiter.testing.TestContracts
import ie.stu.arbiter.verifier.Replies.answer
import ie.stu.arbiter.verifier.Replies.item
import ie.stu.arbiter.verifier.Replies.results
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultChapterVerifierTest {

    private val chapter = TestChapters.chapter()
    private val quote = "the forged letter folded inside his coat"

    private fun contract(path: String, category: ContractCategory? = null, scope: ContractScope = ContractScope.Chapter): Contract =
        if (category == null) TestContracts.contract(path, scope = scope) else TestContracts.contract(path, category = category, scope = scope)

    private fun satisfiedEverything(path: String): Replies.Answer =
        if (path.startsWith("must_not")) answer("absent") else answer("fully_met", quote)

    private suspend fun run(
        llm: FakeLlmClient,
        vararg contracts: Contract,
        options: VerifyOptions = VerifyOptions(),
        ch: ie.stu.arbiter.ingest.ManuscriptChapter = chapter,
    ): List<VerificationEvent> = DefaultChapterVerifier(llm).verify(ch, TestContracts.set(*contracts), options).toList()

    private fun names(events: List<VerificationEvent>) = events.map { it::class.simpleName }

    /** Without second readings (decision 0504), for tests about something else that script exactly one reply. */
    private val ONE_READING = VerifyOptions(recheck = false)

    private fun completed(events: List<VerificationEvent>) = assertIs<VerificationEvent.Completed>(events.last()).report

    private fun batches(events: List<VerificationEvent>) =
        events.filterIsInstance<VerificationEvent.BatchStarted>().map { b -> b.contracts.map { it.value } }

    // ------------------------------------------------------------------ unwritten chapters (decision 0915)

    @Test
    fun `a chapter with no text skips every contract without asking the model`() = runTest {
        val llm = FakeLlmClient().respondWith(Replies.answering(::satisfiedEverything))
        val empty = TestChapters.chapter(text = "", warnings = listOf("Chapter 'Chapter 4' has no prose yet"))
        val events = run(llm, contract("must_occur[0]"), contract("must_not[0]"), contract("outline.chapter"), ch = empty)

        assertEquals(0, llm.requestCount)
        assertEquals(listOf("Started", "ContractVerified", "ContractVerified", "ContractVerified", "Completed"), names(events))
        val report = completed(events)
        assertEquals(listOf(VerificationStatus.SKIPPED), report.results.map { it.status }.distinct())
        assertEquals(3, report.summary.skipped)
        assertEquals(0, report.summary.problems)
        assertEquals(0, report.stats.cacheMisses)
        assertEquals(0, report.stats.llmCalls)
        assertTrue(report.results.all { it.note == ie.stu.arbiter.model.VerificationResult.SKIPPED_NOTE && it.evidence.isEmpty() })
        assertTrue("Chapter 'Chapter 4' has no prose yet" in report.warnings)
    }

    @Test
    fun `whitespace alone counts as no text`() = runTest {
        val llm = FakeLlmClient().respondWith(Replies.answering(::satisfiedEverything))
        val report = completed(run(llm, contract("must_occur[0]"), ch = TestChapters.chapter(text = "  \n\n ")))
        assertEquals(0, llm.requestCount)
        assertEquals(VerificationStatus.SKIPPED, report.results.single().status)
    }

    @Test
    fun `skipped is not a problem for any fail-on threshold`() {
        assertTrue(!VerificationStatus.SKIPPED.isProblem)
        ie.stu.arbiter.project.FailOn.entries.forEach { assertTrue(!it.isTriggeredBy(VerificationStatus.SKIPPED), "$it") }
        assertTrue(VerificationStatus.SKIPPED.severity < VerificationStatus.PARTIAL.severity)
        assertTrue(VerificationStatus.SKIPPED.severity > VerificationStatus.SATISFIED.severity)
    }

    // ------------------------------------------------------------------ batching and tiering

    @Test
    fun `batches by reasoning tier with at most maxBatchSize contracts per call`() = runTest {
        val llm = FakeLlmClient().respondWith(Replies.answering(::satisfiedEverything))
        val contracts = arrayOf(
            contract("must_occur[0]"), contract("must_not[0]"), contract("must_occur[1]"), contract("must_establish.name"),
            contract("must_achieve[0]"), contract("state_after.renick.mood"), contract("outline.chapter"), contract("must_not[1]"),
        )

        val events = run(llm, *contracts, options = VerifyOptions(maxBatchSize = 3))

        assertEquals(
            listOf(
                listOf("must_occur[0]", "must_occur[1]", "must_establish.name"),
                listOf("state_after.renick.mood", "outline.chapter"),
                listOf("must_not[0]", "must_achieve[0]", "must_not[1]"),
            ),
            batches(events),
        )
        assertEquals(batches(events), llm.requests.map(Replies::pathsIn))
        assertEquals(
            listOf(ReasoningEffort.LOW, ReasoningEffort.LOW, ReasoningEffort.MEDIUM),
            llm.requests.map { it.options.reasoning },
        )
        assertEquals(listOf("c1", "c2", "c3"), Replies.schemaIds(llm.requests[0]))
        assertTrue(Replies.schemaVerdicts(llm.requests[2]).containsAll(listOf("present", "borderline", "absent")))
        assertTrue(llm.requests.all { it.system == PromptBuilder.SYSTEM && it.responseSchema != null })

        val report = completed(events)
        assertEquals(contracts.map { it.path }, report.results.map { it.contract.path }, "report in contract-set order")
        assertTrue(report.results.all { it.status == VerificationStatus.SATISFIED })
        assertEquals(3, report.stats.llmCalls)
    }

    @Test
    fun `single strategy makes one call per contract`() = runTest {
        val llm = FakeLlmClient().respondWith(Replies.answering(::satisfiedEverything))
        val events = run(
            llm, contract("must_occur[0]"), contract("must_not[0]"), contract("must_occur[1]"),
            options = VerifyOptions(strategy = VerificationStrategy.SINGLE),
        )

        assertEquals(listOf(listOf("must_occur[0]"), listOf("must_not[0]"), listOf("must_occur[1]")), batches(events))
        assertEquals(3, llm.requestCount)
        assertEquals(listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.LOW), llm.requests.map { it.options.reasoning })
    }

    @Test
    fun `base llm options flow into requests with the tier effort and an output budget`() = runTest {
        val llm = FakeLlmClient().respondWith(Replies.answering(::satisfiedEverything))
        val base = LlmOptions(temperature = 0.2, seed = 7, contextTokens = 16384, reasoning = ReasoningEffort.HIGH)

        run(llm, contract("must_occur[0]"), options = VerifyOptions(llmOptions = base))
        run(llm, contract("must_occur[0]"), options = VerifyOptions(reasoning = ReasoningEffort.HIGH, llmOptions = base))
        run(llm, contract("must_occur[0]"), options = VerifyOptions(reasoning = ReasoningEffort.HIGH, reasoningOff = true, llmOptions = base))
        run(llm, contract("must_occur[0]"), options = VerifyOptions(llmOptions = base.copy(maxOutputTokens = 999)))

        val budget = OutputBudget.forCall(1, ReasoningEffort.LOW)
        assertEquals(base.copy(reasoning = ReasoningEffort.LOW, maxOutputTokens = budget), llm.requests[0].options)
        assertEquals(ReasoningEffort.HIGH, llm.requests[1].options.reasoning)
        assertNull(llm.requests[2].options.reasoning)
        assertEquals(999, llm.requests[3].options.maxOutputTokens)
    }

    // ------------------------------------------------------------------ retries and errors

    @Test
    fun `contracts missing from a batch reply are retried alone once`() = runTest {
        val llm = FakeLlmClient().enqueueText(
            results(item("c1", "fully_met", quote), item("c3", "not_addressed")),
            results(item("c1", "partially_met", quote)),
        )

        val events = run(llm, contract("must_occur[0]"), contract("must_occur[1]"), contract("must_occur[2]"), options = ONE_READING)

        assertEquals(listOf(listOf("must_occur[0]", "must_occur[1]", "must_occur[2]"), listOf("must_occur[1]")), batches(events))
        assertEquals(
            listOf("Started", "BatchStarted", "ContractVerified", "ContractVerified", "BatchStarted", "ContractVerified", "Completed"),
            names(events),
        )
        val verified = events.filterIsInstance<VerificationEvent.ContractVerified>()
        assertEquals(listOf("must_occur[0]", "must_occur[2]", "must_occur[1]"), verified.map { it.result.contract.path.value })
        assertEquals(listOf(1, 2, 3), verified.map { it.index })

        val report = completed(events)
        assertEquals(
            listOf(VerificationStatus.SATISFIED, VerificationStatus.PARTIAL, VerificationStatus.NOT_FOUND),
            report.results.map { it.status },
        )
        assertEquals(2, report.stats.llmCalls)
    }

    @Test
    fun `a contract still unusable after its retry becomes an ERROR, never NOT_FOUND`() = runTest {
        val llm = FakeLlmClient().enqueueText(
            results(item("c1", "fully_met", quote)),
            "Sorry, I cannot help with that.",
        )

        val report = completed(run(llm, contract("must_occur[0]"), contract("must_occur[1]")))

        val error = report.results[1]
        assertEquals(VerificationStatus.ERROR, error.status)
        assertEquals("The model's reply was not valid JSON.", error.error)
        assertEquals(Confidence.LOW, error.confidence)
        assertEquals(1, report.summary.errors)
    }

    @Test
    fun `a verdict from the wrong vocabulary is retried alone`() = runTest {
        val llm = FakeLlmClient().enqueueText(
            results(item("c1", "fully_met", quote), item("c2", "satisfied")),
            results(item("c1", "absent")),
        )

        val report = completed(run(llm, contract("must_achieve[0]"), contract("must_not[0]")))

        assertEquals(listOf(VerificationStatus.SATISFIED, VerificationStatus.SATISFIED), report.results.map { it.status })
        assertEquals(listOf("present", "borderline", "absent"), Replies.schemaVerdicts(llm.requests[1]))
    }

    @Test
    fun `an unparseable batch reply retries every contract alone`() = runTest {
        val llm = FakeLlmClient().enqueueText("not json at all").respondWith(Replies.answering(::satisfiedEverything))

        val events = run(llm, contract("must_occur[0]"), contract("must_occur[1]"))

        assertEquals(listOf(listOf("must_occur[0]", "must_occur[1]"), listOf("must_occur[0]"), listOf("must_occur[1]")), batches(events))
        assertTrue(completed(events).results.all { it.status == VerificationStatus.SATISFIED })
    }

    @Test
    fun `a single-contract call with an unusable reply is an ERROR without a retry`() = runTest {
        val llm = FakeLlmClient().enqueueText("{}")

        val report = completed(run(llm, contract("must_occur[0]")))

        assertEquals(VerificationStatus.ERROR, report.results.single().status)
        assertEquals(1, llm.requestCount)
    }

    @Test
    fun `non-backend LLM failures become ERROR results for the whole call and the run continues`() = runTest {
        val llm = FakeLlmClient()
            .enqueueError(ContextWindowExceededException(requiredTokens = 200_000, availableTokens = 131_072))
            .enqueueError(LlmResponseException("Ollama returned status 400 Bad Request"))
            .respondWith(Replies.answering(::satisfiedEverything))
        val options = VerifyOptions(maxBatchSize = 2)

        val report = completed(
            run(
                llm, contract("must_occur[0]"), contract("must_occur[1]"), contract("must_not[0]"), contract("must_achieve[0]"),
                contract("must_occur[2]"), options = options,
            )
        )

        assertEquals(
            listOf(
                VerificationStatus.ERROR, VerificationStatus.ERROR, VerificationStatus.SATISFIED,
                VerificationStatus.SATISFIED, VerificationStatus.ERROR,
            ),
            report.results.map { it.status },
        )
        assertTrue(report.results[0].error!!.contains("200000"))
        assertTrue(report.results[2].error == null)
        assertTrue(report.results[4].error!!.contains("400"))
        assertEquals(3, llm.requestCount, "no retries for call failures")
    }

    @Test
    fun `a truncated reply is retried once with double the output budget and the next seed`() = runTest {
        val llm = FakeLlmClient()
            .enqueueError(LlmOutputTruncatedException(partialText = "{\"results\":[", outputTokens = 100, promptTokens = 900))
            .enqueue(LlmResponse(results(item("c1", "fully_met", quote)), promptTokens = 900, outputTokens = 50))

        val report = completed(run(llm, contract("must_occur[0]")))

        assertEquals(VerificationStatus.SATISFIED, report.results.single().status)
        assertEquals(2, llm.requestCount)
        assertEquals(2 * llm.requests[0].options.maxOutputTokens!!, llm.requests[1].options.maxOutputTokens)
        assertEquals(llm.requests[0].user, llm.requests[1].user)
        assertEquals(listOf(42, 43), llm.requests.map { it.options.seed }, "a reasoning loop is not replayed with the same sampling")
        assertEquals(150L, report.stats.outputTokens)
        assertEquals(1800L, report.stats.promptTokens, "the truncated call's prompt tokens count too")
        assertEquals(2, report.stats.llmCalls)
        assertTrue(report.warnings.any { "cut off" in it }, report.warnings.toString())
    }

    @Test
    fun `a single contract truncated twice is an ERROR`() = runTest {
        val llm = FakeLlmClient()
            .enqueueError(LlmOutputTruncatedException())
            .enqueueError(LlmOutputTruncatedException())

        val report = completed(run(llm, contract("must_occur[0]"), options = VerifyOptions(llmOptions = LlmOptions(maxOutputTokens = 1000))))

        assertEquals(VerificationStatus.ERROR, report.results.single().status)
        assertTrue(report.results[0].error!!.contains("2000 tokens"))
        assertEquals(listOf(1000, 2000), llm.requests.map { it.options.maxOutputTokens })
    }

    @Test
    fun `a batch truncated twice is checked one contract at a time`() = runTest {
        val llm = FakeLlmClient()
            .enqueueError(LlmOutputTruncatedException())
            .enqueueError(LlmOutputTruncatedException())
            .enqueueText(results(item("c1", "fully_met", quote)))
            .enqueueError(LlmOutputTruncatedException())
            .enqueueError(LlmOutputTruncatedException())

        val events = run(llm, contract("must_occur[0]"), contract("must_occur[1]"), options = VerifyOptions(llmOptions = LlmOptions(maxOutputTokens = 1000)))
        val report = completed(events)

        assertEquals(listOf(listOf("must_occur[0]", "must_occur[1]"), listOf("must_occur[0]"), listOf("must_occur[1]")), batches(events))
        assertEquals(listOf(VerificationStatus.SATISFIED, VerificationStatus.ERROR), report.results.map { it.status })
        assertTrue(report.results[1].error!!.contains("2000 tokens"))
        assertEquals(listOf(1000, 2000, 1000, 1000, 2000), llm.requests.map { it.options.maxOutputTokens })
        assertTrue(report.warnings.any { "one at a time" in it }, report.warnings.toString())
    }

    @Test
    fun `backend unavailable ends the run with Failed and a partial report`() = runTest {
        for (error in listOf(LlmConnectionException("down"), LlmAuthException(), ModelNotFoundException("m", "fake"))) {
            val llm = FakeLlmClient()
                .enqueueText(results(item("c1", "fully_met", quote), item("c2", "fully_met", quote)))
                .enqueueError(error)

            val events = run(llm, contract("must_occur[0]"), contract("must_not[0]"), contract("must_occur[1]"))

            val failed = assertIs<VerificationEvent.Failed>(events.last())
            assertEquals(error, failed.error)
            assertEquals(listOf("must_occur[0]", "must_occur[1]"), failed.partialReport!!.results.map { it.contract.path.value })
            assertEquals(2, failed.partialReport!!.summary.total)
            assertEquals(2, llm.requestCount)
            assertTrue(events.none { it is VerificationEvent.Completed })
            assertEquals(1, events.count { it is VerificationEvent.Failed })
        }
    }

    @Test
    fun `backend failure during a missing-item retry also ends the run`() = runTest {
        val llm = FakeLlmClient()
            .enqueueText(results(item("c1", "fully_met", quote)))
            .enqueueError(LlmConnectionException("down"))

        val events = run(llm, contract("must_occur[0]"), contract("must_occur[1]"), contract("must_occur[2]"))

        val failed = assertIs<VerificationEvent.Failed>(events.last())
        assertEquals(listOf("must_occur[0]"), failed.partialReport!!.results.map { it.contract.path.value })
        assertEquals(2, llm.requestCount, "no further retries once the backend is down")
    }

    @Test
    fun `failure before any result has no partial report`() = runTest {
        val llm = FakeLlmClient().enqueueError(LlmConnectionException("down"))
        val events = run(llm, contract("must_occur[0]"))

        assertEquals(listOf("Started", "BatchStarted", "Failed"), names(events))
        assertNull(assertIs<VerificationEvent.Failed>(events.last()).partialReport)
    }

    @Test
    fun `non-Arbiter exceptions propagate`() = runTest {
        val llm = FakeLlmClient().enqueueError(IllegalStateException("bug"))
        assertFailsWith<IllegalStateException> { run(llm, contract("must_occur[0]")) }
    }

    // ------------------------------------------------------------------ polarity and evidence

    @Test
    fun `must_not polarity is handled in code`() = runTest {
        val llm = FakeLlmClient().enqueueText(
            results(
                item("c1", "present", "He sat down heavily."),
                item("c2", "absent"),
                item("c3", "borderline", "He sat down heavily."),
                item("c4", "not_addressed"),
            )
        )
        val report = completed(
            run(
                llm,
                contract("must_not[0]"), contract("must_not[1]"), contract("must_not[2]"), contract("must_achieve[0]"),
                options = ONE_READING,
            )
        )

        assertEquals(
            listOf(VerificationStatus.VIOLATED, VerificationStatus.SATISFIED, VerificationStatus.PARTIAL, VerificationStatus.NOT_FOUND),
            report.results.map { it.status },
        )
        assertEquals(Confidence.HIGH, report.results[1].confidence, "absent needs no quote")
        assertNull(report.results[1].note)
    }

    @Test
    fun `evidence is verified against the text and unsupported verdicts are downgraded`() = runTest {
        val llm = FakeLlmClient().enqueueText(
            results(
                item("c1", "fully_met", "you're late,"),
                item("c2", "fully_met", "a dragon descended from the sky"),
                item("c3", "contradicted"),
            )
        )

        val report = completed(run(llm, contract("must_occur[0]"), contract("must_occur[1]"), contract("must_occur[2]"), options = ONE_READING))

        val located = report.results[0]
        assertEquals(Confidence.HIGH, located.confidence)
        assertEquals("You’re late,", located.evidence.single().span!!.substringOf(chapter.text))

        val invented = report.results[1]
        assertEquals(VerificationStatus.SATISFIED, invented.status)
        assertEquals(Confidence.LOW, invented.confidence)
        assertTrue(invented.note!!.contains("none of the quoted evidence was found"))
        assertEquals(false, invented.evidence.single().verified)

        assertEquals(Confidence.LOW, report.results[2].confidence)
    }

    // ------------------------------------------------------------------ sections

    @Test
    fun `section-scoped contracts see the whole tagged chapter and reference their section`() = runTest {
        val sectioned = TestChapters.sectioned(listOf("sec-a" to "Alpha scene text here.", "sec-b" to "Beta scene text here."))
        val llm = FakeLlmClient().enqueueText(results(item("c1", "fully_met", "Beta scene text"), item("c2", "fully_met", "Alpha scene text")))

        val events = run(
            llm,
            contract("outline.sec-b", ContractCategory.OUTLINE, ContractScope.Section("sec-b")),
            contract("outline.sec-z", ContractCategory.OUTLINE, ContractScope.Section("sec-z")),
            contract("outline.chapter", ContractCategory.OUTLINE),
            ch = sectioned,
        )

        val prompt = llm.requests.single().user
        assertTrue("<section id=\"sec-a\">\nAlpha scene text here.\n</section>" in prompt)
        assertTrue("scope=\"section\" section=\"sec-b\"" in prompt)
        assertTrue("outline.sec-z" !in prompt, "contracts naming a missing section are not sent")

        val verified = events.filterIsInstance<VerificationEvent.ContractVerified>()
        assertEquals("outline.sec-z", verified.first().result.contract.path.value, "missing-section errors come before any call")
        assertTrue(events.indexOf(verified.first()) < events.indexOfFirst { it is VerificationEvent.BatchStarted })

        val report = completed(events)
        assertEquals(VerificationStatus.ERROR, report.results[1].status)
        assertTrue(report.results[1].error!!.contains("sec-z"))
        assertEquals(TestChapters.spanOf(sectioned, "Beta scene text"), report.results[0].evidence.single().span)
    }

    // ------------------------------------------------------------------ events, warnings, stats

    @Test
    fun `event order, indices and totals follow the ChapterVerifier contract`() = runTest {
        val llm = FakeLlmClient().respondWith(Replies.answering(::satisfiedEverything))
        val contracts = arrayOf(contract("must_not[0]"), contract("must_occur[0]"), contract("must_achieve[0]"), contract("must_occur[1]"))

        val events = run(llm, *contracts, options = VerifyOptions(maxBatchSize = 1))

        assertIs<VerificationEvent.Started>(events.first())
        assertEquals(4, (events.first() as VerificationEvent.Started).contractCount)
        assertIs<VerificationEvent.Completed>(events.last())
        assertEquals(1, events.count { it is VerificationEvent.Started })
        assertTrue(events.all { it.chapter == chapter.ref })
        val verified = events.filterIsInstance<VerificationEvent.ContractVerified>()
        assertEquals((1..4).toList(), verified.map { it.index })
        assertTrue(verified.all { it.total == 4 })
        // Every ContractVerified is preceded by the BatchStarted naming its contract.
        for (v in verified) {
            val batch = events.subList(0, events.indexOf(v)).filterIsInstance<VerificationEvent.BatchStarted>().last()
            assertTrue(v.result.contract.path in batch.contracts)
        }
        assertEquals(contracts.map { it.path }, completed(events).results.map { it.contract.path })
    }

    @Test
    fun `an empty contract set completes without calling the model`() = runTest {
        val llm = FakeLlmClient()
        val events = run(llm)

        assertEquals(listOf("Started", "Completed"), names(events))
        assertEquals(0, llm.requestCount)
        assertEquals(0, completed(events).summary.total)
    }

    @Test
    fun `report carries chapter, contract and run warnings in that order, without duplicates`() = runTest {
        val warned = TestChapters.chapter(warnings = listOf("Chapter file was empty"))
        val llm = FakeLlmClient().respondWith { request ->
            Replies.answering(::satisfiedEverything)(request).copy(warnings = listOf("reasoning not supported by fake-model; ignored"))
        }
        val contracts = TestContracts.set(
            contract("must_occur[0]"), contract("must_not[0]"),
            warnings = listOf(ContractWarning("Unknown key 'pacing'", Severity.WARNING, "c.yaml", 4)),
        )

        val events = DefaultChapterVerifier(llm).verify(warned, contracts).toList()

        assertEquals(1, events.count { it is VerificationEvent.Warning })
        assertEquals(
            listOf("Chapter file was empty", "c.yaml:4: warning: Unknown key 'pacing'", "reasoning not supported by fake-model; ignored"),
            completed(events).warnings,
        )
    }

    @Test
    fun `stats count calls, tokens and the prompt version`() = runTest {
        val llm = FakeLlmClient().enqueue(
            LlmResponse(results(item("c1", "fully_met", quote)), promptTokens = 1000, outputTokens = 20),
            LlmResponse(results(item("c1", "absent")), promptTokens = 1100, outputTokens = 10),
        )

        val report = completed(run(llm, contract("must_occur[0]"), contract("must_not[0]")))

        with(report.stats) {
            assertEquals(2, llmCalls)
            assertEquals(2100L, promptTokens)
            assertEquals(30L, outputTokens)
            assertEquals(0, cacheHits)
            assertEquals(2, cacheMisses)
            assertEquals("fake", backend)
            assertEquals("fake-model", model)
            assertEquals(PromptBuilder.PROMPT_VERSION, promptVersion)
        }
        assertEquals(chapter.sourceDescription, report.source)
        assertEquals(listOf("test"), report.contractSources)
        assertTrue(report.results.all { it.durationMs != null && !it.fromCache })
    }

    @Test
    fun `token totals stay null when the backend reports none`() = runTest {
        val llm = FakeLlmClient().enqueueText(results(item("c1", "fully_met", quote)))
        val stats = completed(run(llm, contract("must_occur[0]"))).stats
        assertNull(stats.promptTokens)
        assertNull(stats.outputTokens)
    }

    // ------------------------------------------------------------------ cancellation

    @Test
    fun `a collector that stops early gets no terminal event and no further calls`() = runTest {
        val llm = FakeLlmClient().respondWith(Replies.answering(::satisfiedEverything))
        val contracts = TestContracts.set(contract("must_occur[0]"), contract("must_not[0]"))

        val events = DefaultChapterVerifier(llm).verify(chapter, contracts).take(3).toList()

        assertEquals(listOf("Started", "BatchStarted", "ContractVerified"), names(events))
        assertEquals(1, llm.requestCount)
    }

    @Test
    fun `cancelling during an LLM call emits no terminal event`() = runTest {
        val llm = FakeLlmClient().respondWith(Replies.answering(::satisfiedEverything))
        llm.latency = 10.seconds
        val events = mutableListOf<VerificationEvent>()
        val contracts = TestContracts.set(contract("must_occur[0]"), contract("must_not[0]"))

        val job = launch { DefaultChapterVerifier(llm).verify(chapter, contracts).collect { events += it } }
        advanceTimeBy(15.seconds)
        runCurrent()
        job.cancel()
        job.join()

        assertEquals(listOf("Started", "BatchStarted", "ContractVerified", "BatchStarted"), names(events))
        assertEquals(2, llm.requestCount, "the second call started and was cancelled")
    }

    @Test
    fun `the flow is cold`() = runTest {
        val llm = FakeLlmClient().respondWith(Replies.answering(::satisfiedEverything))
        val flow = DefaultChapterVerifier(llm).verify(chapter, TestContracts.set(contract("must_occur[0]")))
        assertEquals(0, llm.requestCount)
        flow.toList()
        flow.toList()
        assertEquals(2, llm.requestCount)
    }
}
