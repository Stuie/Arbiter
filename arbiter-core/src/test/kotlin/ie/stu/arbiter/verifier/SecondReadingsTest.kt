package ie.stu.arbiter.verifier

import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.cache.InMemoryCacheStore
import ie.stu.arbiter.llm.LlmOptions
import ie.stu.arbiter.llm.LlmResponse
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.model.VerificationStatus.NOT_FOUND
import ie.stu.arbiter.model.VerificationStatus.PARTIAL
import ie.stu.arbiter.model.VerificationStatus.SATISFIED
import ie.stu.arbiter.model.VerificationStatus.VIOLATED
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.testing.TestChapters
import ie.stu.arbiter.testing.TestContracts
import ie.stu.arbiter.verifier.Replies.answer
import ie.stu.arbiter.verifier.Replies.item
import ie.stu.arbiter.verifier.Replies.results
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [DefaultChapterVerifier] reading PARTIAL and VIOLATED verdicts again at the next seed (decision 0504). */
class SecondReadingsTest {

    private val chapter = TestChapters.chapter()
    private val quote = "the forged letter folded inside his coat"

    /** A model whose answer for each contract depends on the request's seed; null leaves the contract out. */
    private fun model(answers: (path: String, seed: Int?) -> Replies.Answer?) = FakeLlmClient().respondWith { request ->
        val items = Replies.contractsIn(request).mapNotNull { (id, path) -> answers(path, request.options.seed)?.let { item(id, it) } }
        LlmResponse(text = results(*items.toTypedArray()), finishReason = LlmResponse.FINISH_STOP)
    }

    private fun partly() = answer("partially_met", quote)

    private suspend fun run(
        llm: FakeLlmClient,
        vararg contracts: Contract,
        options: VerifyOptions = VerifyOptions(),
        cache: InMemoryCacheStore? = null,
    ): List<VerificationEvent> = DefaultChapterVerifier(llm, cache).verify(chapter, TestContracts.set(*contracts), options).toList()

    private fun completed(events: List<VerificationEvent>) = assertIs<VerificationEvent.Completed>(events.last()).report

    private fun readings(events: List<VerificationEvent>) =
        events.filterIsInstance<VerificationEvent.BatchStarted>().map { b -> b.reading to b.contracts.map { it.value } }

    @Test
    fun `a partial verdict is read again at the next seed and stands when the second reading agrees`() = runTest {
        val llm = model { path, _ -> if (path == "must_occur[0]") answer("fully_met", quote) else partly() }
        val events = run(llm, TestContracts.contract("must_occur[0]"), TestContracts.contract("must_occur[1]"))

        assertEquals(listOf(1 to listOf("must_occur[0]", "must_occur[1]"), 2 to listOf("must_occur[1]")), readings(events))
        assertEquals(listOf(42, 43), llm.requests.map { it.options.seed })
        val report = completed(events)
        val (met, partial) = report.results
        assertEquals(emptyList(), met.readings, "a satisfied verdict is read once")
        assertEquals(PARTIAL, partial.status)
        assertEquals(listOf(PARTIAL, PARTIAL), partial.readings)
        assertEquals(Confidence.HIGH, partial.confidence)
        assertNull(partial.note)
        assertEquals(2, report.stats.llmCalls)
        assertEquals(listOf("must_occur[0]", "must_occur[1]"), events.filterIsInstance<VerificationEvent.ContractVerified>().map { it.result.contract.path.value })
    }

    @Test
    fun `a partial verdict the second and third readings find met is reported as met`() = runTest {
        val llm = model { _, seed -> if (seed == 42) partly() else answer("fully_met", quote) }
        val events = run(llm, TestContracts.contract("must_occur[0]"))

        assertEquals(listOf(1, 2, 3), readings(events).map { it.first })
        assertEquals(listOf(42, 43, 44), llm.requests.map { it.options.seed })
        val result = completed(events).results.single()
        assertEquals(SATISFIED, result.status)
        assertEquals(listOf(PARTIAL, SATISFIED, SATISFIED), result.readings)
        assertEquals(Confidence.MEDIUM, result.confidence)
        assertTrue(result.evidence.single().verified)
        assertTrue(result.note!!.startsWith("Arbiter: read three times (partial, satisfied, satisfied)"), result.note)
    }

    @Test
    fun `a not-found second reading agrees that there is a problem`() = runTest {
        val llm = model { _, seed -> if (seed == 42) partly() else answer("not_addressed") }
        val result = completed(run(llm, TestContracts.contract("must_occur[0]"))).results.single()

        assertEquals(2, llm.requestCount, "no third reading")
        assertEquals(PARTIAL, result.status)
        assertEquals(listOf(PARTIAL, NOT_FOUND), result.readings)
    }

    @Test
    fun `a violation the third reading confirms is reported with the first reading's evidence`() = runTest {
        val llm = model { _, seed -> if (seed == 43) answer("absent") else answer("present", "He sat down heavily.") }
        val result = completed(run(llm, TestContracts.contract("must_not[0]"))).results.single()

        assertEquals(VIOLATED, result.status)
        assertEquals(listOf(VIOLATED, SATISFIED, VIOLATED), result.readings)
        assertEquals(Confidence.MEDIUM, result.confidence)
        assertTrue(result.evidence.single().verified)
    }

    @Test
    fun `satisfied, not-found and error verdicts are never read again`() = runTest {
        val llm = model { path, _ -> if (path == "must_occur[2]") answer("not_addressed") else answer("fully_met", quote) }
        val missingSection = TestContracts.contract("must_occur[1]", scope = ContractScope.Section("no-such-section"))
        val report = completed(run(llm, TestContracts.contract("must_occur[0]"), missingSection, TestContracts.contract("must_occur[2]")))

        assertEquals(1, llm.requestCount)
        assertEquals(NOT_FOUND, report.results.single { it.contract.path.value == "must_occur[2]" }.status)
        assertTrue(report.results.all { it.readings.isEmpty() })
    }

    @Test
    fun `a cached not-found verdict is reused as it is`() = runTest {
        val llm = model { _, _ -> answer("not_addressed") }
        val cache = InMemoryCacheStore()
        run(llm, TestContracts.contract("must_occur[0]"), cache = cache)
        val report = completed(run(llm, TestContracts.contract("must_occur[0]"), cache = cache))

        assertEquals(1, llm.requestCount)
        assertEquals(1, report.stats.cacheHits)
        assertEquals(emptyList(), report.results.single().readings)
    }

    @Test
    fun `with recheck off a problem is read once`() = runTest {
        val llm = model { _, _ -> partly() }
        val result = completed(run(llm, TestContracts.contract("must_occur[0]"), options = VerifyOptions(recheck = false))).results.single()

        assertEquals(1, llm.requestCount)
        assertEquals(emptyList(), result.readings)
    }

    @Test
    fun `without a seed every reading is sent without one`() = runTest {
        val llm = model { _, _ -> partly() }
        run(llm, TestContracts.contract("must_occur[0]"), options = VerifyOptions(llmOptions = LlmOptions(seed = null)))
        assertEquals(listOf(null, null), llm.requests.map { it.options.seed })
    }

    @Test
    fun `problems are re-read together, by reasoning tier`() = runTest {
        val llm = model { path, _ -> if (path.startsWith("must_not")) answer("present", "He sat down heavily.") else partly() }
        val events = run(
            llm,
            TestContracts.contract("must_occur[0]"), TestContracts.contract("must_not[0]"), TestContracts.contract("must_occur[1]"),
        )
        assertEquals(
            listOf(
                1 to listOf("must_occur[0]", "must_occur[1]"), 1 to listOf("must_not[0]"),
                2 to listOf("must_occur[0]", "must_occur[1]"), 2 to listOf("must_not[0]"),
            ),
            readings(events),
        )
    }

    @Test
    fun `a second reading that cannot be had keeps the first, and the next run tries again`() = runTest {
        // The second reading leaves the contract out of its reply.
        var secondAnswers = false
        val llm = model { _, seed -> if (seed == 42 || secondAnswers) partly() else null }
        val cache = InMemoryCacheStore()
        val events = run(llm, TestContracts.contract("must_occur[0]"), cache = cache)

        val report = completed(events)
        assertEquals(PARTIAL, report.results.single().status)
        assertEquals(emptyList(), report.results.single().readings)
        assertTrue(report.warnings.any { it.startsWith("Arbiter could not read 1 possible problem again,") }, report.warnings.toString())
        assertEquals(emptyList(), cache.snapshot(chapter.ref.id)!!.entries.getValue("must_occur[0]").readings)

        // The next run reads only the second time, at the next seed, on top of the cached first reading.
        secondAnswers = true
        val before = llm.requestCount
        val again = run(llm, TestContracts.contract("must_occur[0]"), cache = cache)
        assertEquals(listOf(2), readings(again).map { it.first })
        assertEquals(listOf(43), llm.requests.drop(before).map { it.options.seed })
        val result = completed(again).results.single()
        assertEquals(listOf(PARTIAL, PARTIAL), result.readings)
        assertEquals(listOf(PARTIAL, PARTIAL), cache.snapshot(chapter.ref.id)!!.entries.getValue("must_occur[0]").readings)
    }

    @Test
    fun `a verdict read again is cached with its readings and reused as it is`() = runTest {
        val llm = model { _, seed -> if (seed == 42) partly() else answer("fully_met", quote) }
        val cache = InMemoryCacheStore()
        run(llm, TestContracts.contract("must_occur[0]"), cache = cache)
        val calls = llm.requestCount

        val report = completed(run(llm, TestContracts.contract("must_occur[0]"), cache = cache))
        assertEquals(calls, llm.requestCount)
        val result = report.results.single()
        assertTrue(result.fromCache)
        assertEquals(listOf(PARTIAL, SATISFIED, SATISFIED), result.readings)
        assertEquals(1, report.stats.cacheHits)
    }

    @Test
    fun `a cached problem is reused without asking when recheck is off`() = runTest {
        val llm = model { _, _ -> partly() }
        val cache = InMemoryCacheStore()
        run(llm, TestContracts.contract("must_occur[0]"), options = VerifyOptions(recheck = false), cache = cache)
        val report = completed(run(llm, TestContracts.contract("must_occur[0]"), options = VerifyOptions(recheck = false), cache = cache))
        assertEquals(1, llm.requestCount)
        assertEquals(1, report.stats.cacheHits)
    }

    @Test
    fun `when the backend goes down during the second reading the first readings are reported`() = runTest {
        val llm = model { path, seed ->
            if (seed == 43) throw LlmConnectionException("Ollama stopped")
            if (path == "must_occur[0]") answer("fully_met", quote) else partly()
        }
        val cache = InMemoryCacheStore()
        val events = run(llm, TestContracts.contract("must_occur[0]"), TestContracts.contract("must_occur[1]"), cache = cache)

        val failed = assertIs<VerificationEvent.Failed>(events.last())
        val partial = failed.partialReport!!
        assertEquals(listOf(SATISFIED, PARTIAL), partial.results.map { it.status })
        assertEquals(emptyList(), partial.results[1].readings)
        assertEquals(2, events.filterIsInstance<VerificationEvent.ContractVerified>().size)
        assertEquals(emptyList(), cache.snapshot(chapter.ref.id)!!.entries.getValue("must_occur[1]").readings, "read again next run")
    }
}
