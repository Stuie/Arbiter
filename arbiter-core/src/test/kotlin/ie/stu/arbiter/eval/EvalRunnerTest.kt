package ie.stu.arbiter.eval

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.LlmResponseException
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.eval.EvalFixtures.expect
import ie.stu.arbiter.llm.LlmResponse
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.model.VerificationStatus.ERROR
import ie.stu.arbiter.model.VerificationStatus.NOT_FOUND
import ie.stu.arbiter.model.VerificationStatus.PARTIAL
import ie.stu.arbiter.model.VerificationStatus.SATISFIED
import ie.stu.arbiter.model.VerificationStatus.VIOLATED
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.testing.TestChapters
import ie.stu.arbiter.testing.TestContracts
import ie.stu.arbiter.verifier.VerificationEvent
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EvalRunnerTest {

    private val chapter = TestChapters.chapter()
    private val contracts = TestContracts.set(
        TestContracts.contract("must_occur[0]", "Renick reaches the tavern"),
        TestContracts.contract("must_occur[1]", "A dragon attacks the caravan"),
        TestContracts.contract("must_not[0]", "No exposition dump"),
        TestContracts.contract("must_achieve[0].voice", "Wry narrator"),
    )
    private val case = EvalFixtures.case(
        "tavern",
        expect("must_occur[0]", SATISFIED, tags = listOf("opening")),
        expect("must_occur[1]", NOT_FOUND, tags = listOf("trap")),
        expect("must_not[0]", SATISFIED, tags = listOf("must-not-absent")),
        expect("must_achieve[0].voice", SATISFIED, PARTIAL, tags = listOf("craft")),
    )

    @Test
    fun `scores each contract against its acceptable set`() = runTest {
        val answers = mapOf("must_occur[0]" to SATISFIED, "must_occur[1]" to SATISFIED, "must_not[0]" to SATISFIED, "must_achieve[0].voice" to PARTIAL)
        val verifier = ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, answers.getValue(c.path.value)) }

        val report = EvalRunner(verifier, MemorySources(listOf(chapter), contracts)).runToReport(listOf(case), corpus = "test")

        assertEquals(Metrics.of(3, 1, 0), report.overall)
        assertEquals("test", report.corpus)
        assertEquals(1, report.repeat)
        assertNull(report.agreement)
        val trials = report.cases.single().runs.single().trials
        assertEquals(listOf(TrialOutcome.PASS, TrialOutcome.FAIL, TrialOutcome.PASS, TrialOutcome.PASS), trials.map { it.outcome })
        assertEquals("A dragon attacks the caravan", trials[1].description)
        assertEquals(Metrics.of(1, 1, 0), report.byCategory.getValue("must_occur"))
        assertEquals(Metrics.of(0, 1, 0), report.byTag.getValue("trap"))
        assertEquals(listOf("must_occur", "must_achieve", "must_not"), report.byCategory.keys.toList(), "category order")
        assertEquals(1, report.confusion.count("not_found", "satisfied"))
        assertEquals(2, report.confusion.count("satisfied", "satisfied"))
        assertEquals(1, report.confusion.count("satisfied", "partial"), "rows use the preferred status")
        assertEquals("scripted-model", report.model)
        assertEquals(listOf("test"), report.promptVersions)
        assertEquals(chapter.ref, report.cases.single().chapter)
        assertEquals(4, report.cases.single().contracts)
        assertNotNull(report.cases.single().runs.single().report, "raw reports are kept by default")
    }

    @Test
    fun `emits started, run events with passed-through verifier events, and one completed`() = runTest {
        val verifier = ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, SATISFIED) }
        val events = EvalRunner(verifier, MemorySources(listOf(chapter), contracts))
            .run(listOf(case), EvalOptions(repeat = 2)).toList()

        assertIs<EvalEvent.Started>(events.first())
        assertEquals(listOf("tavern"), (events.first() as EvalEvent.Started).cases)
        assertIs<EvalEvent.Completed>(events.last())
        assertEquals(1, events.count { it is EvalEvent.Completed })
        val runStarts = events.filterIsInstance<EvalEvent.RunStarted>()
        assertEquals(listOf(1, 2), runStarts.map { it.run })
        assertTrue(runStarts.all { it.contracts == 4 && it.chapter == chapter.ref && it.repeat == 2 })
        val wrapped = events.filterIsInstance<EvalEvent.Verification>()
        assertEquals(2 * (1 + 4 + 1), wrapped.size, "Started + 4 ContractVerified + Completed per run")
        assertTrue(wrapped.first().event is VerificationEvent.Started)
        assertEquals(listOf(1, 2), events.filterIsInstance<EvalEvent.RunFinished>().map { it.run })
        // run 1's events all come before run 2 starts
        val secondStart = events.indexOf(runStarts[1])
        assertTrue(events.subList(0, secondStart).filterIsInstance<EvalEvent.Verification>().all { it.run == 1 })
    }

    @Test
    fun `repeat measures agreement between runs`() = runTest {
        // the craft contract flips between runs; everything else is stable
        val verifier = ScriptedVerifier { c, run ->
            val status = if (c.path.value == "must_achieve[0].voice") (if (run == 1) SATISFIED else VIOLATED) else SATISFIED
            ScriptedVerifier.result(c, status)
        }
        val report = EvalRunner(verifier, MemorySources(listOf(chapter), contracts))
            .runToReport(listOf(case), EvalOptions(repeat = 3))

        val agreement = assertNotNull(report.agreement)
        assertEquals(3, agreement.runs)
        assertEquals(4, agreement.contracts)
        assertEquals(3, agreement.unanimous)
        assertEquals(0.75, agreement.rate)
        assertEquals(listOf(Disagreement("tavern", "must_achieve[0].voice", listOf(SATISFIED, VIOLATED, VIOLATED))), agreement.disagreements)
        assertEquals(12, report.overall.trials, "4 expectations x 3 runs")
        assertEquals(3, report.cases.single().runs.size)
        assertEquals(agreement, report.cases.single().agreement)
    }

    @Test
    fun `expected paths without a contract are missing and unexpected contracts are unscored`() = runTest {
        val odd = EvalFixtures.case(
            "odd",
            expect("must_occur[0]", SATISFIED),
            expect("must_occur[9]", NOT_FOUND),
        )
        val verifier = ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, SATISFIED) }
        val report = EvalRunner(verifier, MemorySources(listOf(chapter), contracts)).runToReport(listOf(odd))

        assertEquals(Metrics.of(1, 0, 1), report.overall)
        val caseReport = report.cases.single()
        assertEquals(listOf("must_occur[9]"), caseReport.unmatched)
        assertEquals(listOf("must_occur[1]", "must_not[0]", "must_achieve[0].voice"), caseReport.unscored)
        val missing = caseReport.runs.single().trials.single { it.outcome == TrialOutcome.MISSING }
        assertEquals("no contract with this path", missing.missingReason)
        assertEquals("must_occur", missing.category)
        assertEquals(1, report.confusion.count("not_found", "missing"))
        assertTrue(report.warnings.any { "must_occur[9]" in it && "no such contract" in it })
        assertTrue(report.warnings.any { "must_not[0]" in it && "not scored" in it })
    }

    @Test
    fun `ERROR results fail and are counted`() = runTest {
        val verifier = ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, if (c.path.value == "must_occur[0]") ERROR else SATISFIED) }
        val report = EvalRunner(verifier, MemorySources(listOf(chapter), contracts)).runToReport(listOf(case))

        assertEquals(1, report.errors)
        val trial = report.cases.single().runs.single().trials.first()
        assertEquals(TrialOutcome.FAIL, trial.outcome)
        assertEquals("scripted error", trial.error)
        assertEquals(1, report.confusion.count("satisfied", "error"))
    }

    @Test
    fun `evidence statistics count located quotes and verdicts that need them`() = runTest {
        val verifier = ScriptedVerifier { c, _ ->
            when (c.path.value) {
                "must_occur[0]" -> ScriptedVerifier.result(
                    c, SATISFIED, listOf(Evidence.located("q1", TextSpan(0, 2)), Evidence.unverified("q2")),
                )
                "must_occur[1]" -> ScriptedVerifier.result(c, NOT_FOUND)
                "must_not[0]" -> ScriptedVerifier.result(c, SATISFIED) // an absent anti-pattern needs no quote
                else -> ScriptedVerifier.result(c, PARTIAL, listOf(Evidence.unverified("q3")))
            }
        }
        val report = EvalRunner(verifier, MemorySources(listOf(chapter), contracts)).runToReport(listOf(case))

        val e = report.evidence
        assertEquals(3, e.quotes)
        assertEquals(1, e.verifiedQuotes)
        assertEquals(2, e.verdictsNeedingEvidence)
        assertEquals(1, e.verdictsWithVerifiedEvidence)
        assertEquals(0.5, e.verdictVerifiedRate)
        val first = report.cases.single().runs.single().trials.first()
        assertEquals(2, first.evidenceQuotes)
        assertEquals(1, first.evidenceVerified)
    }

    @Test
    fun `tokens, calls and timing come from a FakeLlmClient-backed verifier`() = runTest {
        val llm = FakeLlmClient().respondWith { req ->
            val status = when {
                "must_occur[1]" in req.user -> "not_found"
                else -> "satisfied"
            }
            LlmResponse(status, promptTokens = 100, outputTokens = 5)
        }
        val report = EvalRunner(OneLineLlmVerifier(llm), MemorySources(listOf(chapter), contracts))
            .runToReport(listOf(case), EvalOptions(repeat = 2))

        assertEquals(8, llm.requestCount)
        assertEquals(Metrics.of(8, 0, 0), report.overall)
        assertEquals(TokenStats(llmCalls = 8, cacheHits = 0, promptTokens = 800, outputTokens = 40), report.tokens)
        assertEquals(80, report.timing.verifyMs, "two runs of 4 contracts at 10 ms each")
        assertEquals(8, report.timing.results)
        assertEquals(10.0, report.timing.meanPerContractMs)
        assertEquals("fake", report.backend)
        assertEquals("fake-model", report.model)
        assertEquals(1.0, report.agreement?.rate)
        assertTrue(llm.requests.all { it.options.temperature == 1.0 }, "the eval passes the verify options' LLM options")
    }

    @Test
    fun `a model that answers ERROR-worthy replies keeps the eval going`() = runTest {
        val llm = FakeLlmClient()
            .enqueueText("satisfied")
            .enqueueError(LlmResponseException("garbled"))
            .respondWith { LlmResponse("satisfied") }
        val report = EvalRunner(OneLineLlmVerifier(llm), MemorySources(listOf(chapter), contracts)).runToReport(listOf(case))

        assertEquals(1, report.errors)
        assertNull(report.aborted)
        assertEquals(Metrics.of(3, 1, 0), report.overall)
    }

    @Test
    fun `a backend failure aborts the eval and leaves the rest missing`() = runTest {
        val second = EvalFixtures.case("second", expect("must_occur[0]", SATISFIED))
        val llm = FakeLlmClient()
            .enqueueText("satisfied")
            .enqueueError(LlmConnectionException("Ollama is not running"))
        val events = EvalRunner(OneLineLlmVerifier(llm), MemorySources(listOf(chapter), contracts))
            .run(listOf(case, second), EvalOptions(repeat = 2)).toList()
        val report = (events.last() as EvalEvent.Completed).report

        val aborted = assertNotNull(report.aborted)
        assertTrue("Ollama is not running" in aborted && "tavern run 1" in aborted, aborted)
        assertEquals(2, llm.requestCount, "nothing is asked after the backend went away")
        val first = report.cases[0]
        assertEquals(2, first.runs.size)
        assertTrue(first.runs[0].error!!.startsWith("verification failed"))
        assertEquals(listOf(TrialOutcome.PASS, TrialOutcome.MISSING, TrialOutcome.MISSING, TrialOutcome.MISSING), first.runs[0].trials.map { it.outcome })
        assertNotNull(first.runs[0].report, "the partial report is kept")
        assertTrue(first.runs[1].error!!.startsWith("not run"))
        assertTrue(report.cases[1].runs.all { r -> r.error!!.startsWith("not run") && r.trials.all { it.outcome == TrialOutcome.MISSING } })
        assertEquals(Metrics.of(1, 0, 9), report.overall)
        assertEquals(1, events.count { it is EvalEvent.RunFinished && it.error != null })
    }

    @Test
    fun `without stopOnBackendFailure every case is still attempted`() = runTest {
        val second = EvalFixtures.case("second", expect("must_occur[0]", SATISFIED))
        val llm = FakeLlmClient().enqueueError(LlmConnectionException("blip")).respondWith { LlmResponse("satisfied") }
        val report = EvalRunner(OneLineLlmVerifier(llm), MemorySources(listOf(chapter), contracts))
            .runToReport(listOf(case, second), EvalOptions(stopOnBackendFailure = false))

        assertNull(report.aborted)
        assertEquals(Metrics.of(0, 0, 4), report.cases[0].metrics)
        assertEquals(Metrics.of(1, 0, 0), report.cases[1].metrics)
    }

    @Test
    fun `a case that cannot be loaded is reported before any verification and the others still run`() = runTest {
        val broken = EvalFixtures.case("broken", expect("must_occur[0]", SATISFIED))
        val sources = CaseSourceFactory { c ->
            if (c.name == "broken") throw ConfigException("Source type 'neo' is not supported yet")
            MemorySources(listOf(chapter), contracts).create(c)
        }
        val verifier = ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, SATISFIED) }
        val events = EvalRunner(verifier, sources).run(listOf(broken, case)).toList()

        val failed = events.filterIsInstance<EvalEvent.CaseFailed>().single()
        assertEquals("broken", failed.case)
        assertTrue(events.indexOf(failed) < events.indexOfFirst { it is EvalEvent.RunStarted }, "loading happens first")
        val report = (events.last() as EvalEvent.Completed).report
        assertEquals("Source type 'neo' is not supported yet", report.cases[0].error)
        assertEquals(Metrics.of(0, 0, 1), report.cases[0].metrics)
        assertEquals("Source type 'neo' is not supported yet", report.cases[0].runs.single().trials.single().missingReason)
        assertEquals(Metrics.of(3, 1, 0), report.cases[1].metrics)
        assertTrue(report.warnings.any { it.startsWith("broken: could not run") })
    }

    @Test
    fun `a verifier that throws instead of emitting Failed costs only that run`() = runTest {
        val second = EvalFixtures.case("second", expect("must_occur[0]", SATISFIED))
        var calls = 0
        val verifier = ScriptedVerifier { c, _ ->
            if (++calls == 2) throw IllegalStateException("verifier bug")
            ScriptedVerifier.result(c, SATISFIED)
        }
        val report = EvalRunner(verifier, MemorySources(listOf(chapter), contracts)).runToReport(listOf(case, second))

        assertNull(report.aborted)
        assertEquals("the verifier threw IllegalStateException: verifier bug", report.cases[0].runs.single().error)
        assertEquals(Metrics.of(0, 0, 4), report.cases[0].metrics, "no terminal event, so no report")
        assertEquals(Metrics.of(1, 0, 0), report.cases[1].metrics)
    }

    @Test
    fun `a backend exception thrown by the verifier still aborts`() = runTest {
        val verifier = object : ie.stu.arbiter.verifier.ChapterVerifier {
            override fun verify(
                chapter: ie.stu.arbiter.ingest.ManuscriptChapter,
                contracts: ie.stu.arbiter.contracts.ContractSet,
                options: ie.stu.arbiter.verifier.VerifyOptions,
            ) = kotlinx.coroutines.flow.flow<VerificationEvent> { throw LlmConnectionException("down") }
        }
        val report = EvalRunner(verifier, MemorySources(listOf(chapter), contracts)).runToReport(listOf(case, case.copy(name = "again")))

        assertTrue(report.aborted!!.contains("down"))
        assertEquals("verification failed: down", report.cases[0].runs.single().error)
        assertTrue(report.cases[1].runs.single().error!!.startsWith("not run"))
    }

    @Test
    fun `an exception from the collector is not swallowed`() = runTest {
        val verifier = ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, SATISFIED) }
        val e = kotlin.test.assertFailsWith<IllegalStateException> {
            EvalRunner(verifier, MemorySources(listOf(chapter), contracts)).run(listOf(case)).collect { event ->
                if (event is EvalEvent.Verification) error("consumer failed")
            }
        }
        assertEquals("consumer failed", e.message)
    }

    @Test
    fun `an unexpected exception from a source is recorded as a case error`() = runTest {
        val sources = CaseSourceFactory { error("boom") }
        val report = EvalRunner(ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, SATISFIED) }, sources)
            .runToReport(listOf(case))

        assertEquals("internal error: IllegalStateException: boom", report.cases.single().error)
    }

    @Test
    fun `the case's chapter selector picks the chapter to verify`() = runTest {
        val one = TestChapters.chapter("One.", id = "ch-one", order = 1, title = "Arrival")
        val two = TestChapters.chapter("Two.", id = "ch-two", order = 2, title = "Departure")
        val selected = mutableListOf<String>()
        val verifier = ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, SATISFIED) }
        val runner = EvalRunner(verifier, MemorySources(listOf(one, two), contracts))
        for (selector in listOf("ch-two", "2", "departure")) {
            val c = EvalFixtures.case("pick", expect("must_occur[0]", SATISFIED), chapter = selector)
            selected += runner.runToReport(listOf(c)).cases.single().chapter!!.id
        }
        assertEquals(listOf("ch-two", "ch-two", "ch-two"), selected)

        val unnamed = EvalFixtures.case("pick", expect("must_occur[0]", SATISFIED))
        val error = runner.runToReport(listOf(unnamed)).cases.single().error!!
        assertTrue("must name its chapter" in error, error)
    }

    @Test
    fun `warnings raised while verifying, such as retries, are listed per run`() = runTest {
        val scripted = ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, SATISFIED) }
        val retrying = object : ie.stu.arbiter.verifier.ChapterVerifier {
            override fun verify(
                chapter: ie.stu.arbiter.ingest.ManuscriptChapter,
                contracts: ie.stu.arbiter.contracts.ContractSet,
                options: ie.stu.arbiter.verifier.VerifyOptions,
            ) = scripted.verify(chapter, contracts, options).map { e ->
                if (e is VerificationEvent.Completed) {
                    VerificationEvent.Completed(e.chapter, e.report.copy(warnings = e.report.warnings + "A reply was cut off"))
                } else {
                    e
                }
            }
        }
        val report = EvalRunner(retrying, MemorySources(listOf(chapter), contracts)).runToReport(listOf(case), EvalOptions(repeat = 2))

        assertEquals(listOf("run 1: A reply was cut off", "run 2: A reply was cut off"), report.cases.single().warnings)
        assertTrue(report.warnings.contains("tavern: run 2: A reply was cut off"), report.warnings.toString())
    }

    @Test
    fun `chapter and contract warnings reach the case report`() = runTest {
        val warned = TestChapters.chapter(warnings = listOf("chapter file was empty"))
        val set = contracts.copy(warnings = listOf(ContractWarning("unknown key 'must_ocur'", Severity.WARNING, "c.yaml", 3)))
        val report = EvalRunner(ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, SATISFIED) }, MemorySources(listOf(warned), set))
            .runToReport(listOf(case))

        assertEquals(listOf("chapter file was empty", "c.yaml:3: warning: unknown key 'must_ocur'"), report.cases.single().warnings)
        assertTrue(report.warnings.contains("tavern: c.yaml:3: warning: unknown key 'must_ocur'"))
    }

    @Test
    fun `raw reports can be left out`() = runTest {
        val report = EvalRunner(ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, SATISFIED) }, MemorySources(listOf(chapter), contracts))
            .runToReport(listOf(case), EvalOptions(includeRawReports = false))
        assertNull(report.cases.single().runs.single().report)
        assertEquals(100, report.cases.single().runs.single().durationMs, "stats are still summarised")
    }

    @Test
    fun `the eval disables the verifier cache by default`() {
        assertEquals(false, EvalOptions().verifyOptions.useCache)
    }

    @Test
    fun `categories come from the contract, or from the path when the contract is missing`() {
        assertEquals(ContractCategory.MUST_NOT.key, EvalScoring.inferCategory(ie.stu.arbiter.model.ContractPath("must_not[2].dump")))
        assertEquals("outline", EvalScoring.inferCategory(ie.stu.arbiter.model.ContractPath("outline.sec-1")))
        assertEquals("custom", EvalScoring.inferCategory(ie.stu.arbiter.model.ContractPath("custom.thing")))
    }
}
