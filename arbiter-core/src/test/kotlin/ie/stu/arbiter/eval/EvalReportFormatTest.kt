package ie.stu.arbiter.eval

import ie.stu.arbiter.eval.EvalFixtures.expect
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.model.VerificationStatus.ERROR
import ie.stu.arbiter.model.VerificationStatus.NOT_FOUND
import ie.stu.arbiter.model.VerificationStatus.PARTIAL
import ie.stu.arbiter.model.VerificationStatus.SATISFIED
import ie.stu.arbiter.model.VerificationStatus.VIOLATED
import ie.stu.arbiter.testing.TestChapters
import ie.stu.arbiter.testing.TestContracts
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EvalReportFormatTest {

    private val chapter = TestChapters.chapter()
    private val contracts = TestContracts.set(
        TestContracts.contract("must_occur[0]", "Renick reaches the tavern"),
        TestContracts.contract("must_occur[1]", "A dragon attacks the caravan"),
        TestContracts.contract("must_not[0]", "No exposition dump"),
        TestContracts.contract("must_achieve[0].voice", "Wry narrator"),
        TestContracts.contract("state_after[0]", "Renick is on the north road"),
    )
    private val case = EvalFixtures.case(
        "tavern",
        expect("must_occur[0]", SATISFIED, tags = listOf("opening")),
        expect("must_occur[1]", NOT_FOUND, tags = listOf("trap")),
        expect("must_not[0]", SATISFIED, tags = listOf("must-not-absent")),
        expect("must_achieve[0].voice", SATISFIED, PARTIAL, tags = listOf("craft")),
        expect("state_after[9]", SATISFIED, tags = listOf("ending")),
    )

    /** Two runs: the trap fails in run 2, the craft contract errors in run 2, one expectation has no contract. */
    private suspend fun sampleReport(): EvalReport {
        val verifier = ScriptedVerifier(durationMs = 1_500) { c, run ->
            when (c.path.value) {
                "must_occur[0]" -> ScriptedVerifier.result(c, SATISFIED, listOf(Evidence.located("Renick Val", TextSpan(0, 10))))
                "must_occur[1]" -> ScriptedVerifier.result(c, if (run == 1) NOT_FOUND else SATISFIED, listOf(Evidence.unverified("a dragon")))
                "must_achieve[0].voice" -> ScriptedVerifier.result(c, if (run == 1) PARTIAL else ERROR)
                "state_after[0]" -> ScriptedVerifier.result(c, VIOLATED)
                else -> ScriptedVerifier.result(c, SATISFIED)
            }
        }
        return EvalRunner(verifier, MemorySources(listOf(chapter), contracts))
            .runToReport(listOf(case), EvalOptions(repeat = 2), corpus = "eval/corpus")
    }

    @Test
    fun `text shows the summary, tables, matrix, statistics, agreement, failures and warnings`() = runTest {
        val report = sampleReport()
        val text = EvalReportFormat.text(report)

        assertTrue(text.startsWith("Arbiter eval: 1 case, repeat 2\n"), text)
        assertTrue("Corpus:  eval/corpus" in text)
        assertTrue("Model:   scripted-model (scripted), prompt test" in text)
        assertTrue("Overall: 6/10 passed (60.0%), 2 failed, 2 missing; 1 ERROR result\n" in text, text)
        for (heading in listOf("Cases", "By category", "By tag", "Confusion", "Evidence", "Time and tokens", "Agreement across 2 runs", "Failed and missing", "Warnings")) {
            assertTrue("\n$heading" in text, "no section '$heading' in:\n$text")
        }
        assertTrue(Regex("tavern\\s+6/10\\s+60\\.0%\\s+3\\.0s").containsMatchIn(text), text)
        assertTrue(Regex("must_occur\\s+3/4\\s+75\\.0%").containsMatchIn(text), text)
        assertTrue(Regex("state_after\\s+0/2\\s+0\\.0%\\s+\\(2 missing\\)").containsMatchIn(text), text)
        assertTrue(Regex("trap\\s+1/2\\s+50\\.0%").containsMatchIn(text), text)
        assertTrue(Regex("satisfied\\s+partial\\s+not_found\\s+violated\\s+error\\s+missing").containsMatchIn(text), text)
        assertTrue("quotes located in the text:      2/4 (50.0%)" in text, text)
        assertTrue("3/5 contracts unanimous (60.0%)" in text, text)
        assertTrue("tavern must_occur[1]: not_found, satisfied" in text, text)
        assertTrue("FAIL tavern [run 2] must_occur[1]: expected not_found, got satisfied (high)" in text, text)
        assertTrue("MISS tavern [run 1] state_after[9]: expected satisfied, got missing" in text, text)
        assertTrue("why missing: no contract with this path" in text, text)
        assertTrue("error: scripted error" in text, text)
        assertTrue("must_achieve[0].voice: expected satisfied|partial, got error\n" in text, "an ERROR has no confidence to show:\n$text")
        assertTrue("tags: trap" in text)
        assertFalse("ok   tavern" in text, "passing trials are hidden by default")
        assertTrue("ok   tavern [run 1] must_occur[0]" in EvalReportFormat.text(report, showPassing = true))
        assertTrue("expected.yaml names 'state_after[9]'" in text)
        assertTrue("contract 'state_after[0]' has no expected verdict" in text)
        assertTrue(text.endsWith("\n") && !text.endsWith("\n\n"))
    }

    @Test
    fun `second readings are scored against the first reading`() = runTest {
        // A missed event rescued, a trap lost, a partial confirmed; the rest read once (decision 0504).
        val verifier = ScriptedVerifier { c, _ ->
            when (c.path.value) {
                "must_occur[0]", "must_occur[1]" -> ScriptedVerifier.result(c, SATISFIED).copy(readings = listOf(NOT_FOUND, SATISFIED, SATISFIED))
                "must_achieve[0].voice" -> ScriptedVerifier.result(c, PARTIAL).copy(readings = listOf(PARTIAL, PARTIAL))
                else -> ScriptedVerifier.result(c, SATISFIED)
            }
        }
        val report = EvalRunner(verifier, MemorySources(listOf(chapter), contracts)).runToReport(listOf(case), EvalOptions())

        assertEquals(SecondReadingStats(reread = 3, thirdReadings = 2, changed = 2, fixed = 1, broken = 1, trials = 5, passedFirstReadings = 3, passed = 3), report.secondReadings)
        val text = EvalReportFormat.text(report)
        assertTrue("\nSecond readings: what reading possible problems again changed\n" in text, text)
        assertTrue("  3 verdicts read again; 2 needed a third reading; 2 changed\n" in text, text)
        assertTrue("  first readings alone: 3/5 passed; reported: 3/5 (1 fixed, 1 broken)\n" in text, text)
        assertTrue("FAIL tavern must_occur[1]: expected not_found, got satisfied" in text, text)
        assertTrue("       readings: not_found, satisfied, satisfied\n" in text, text)
        assertEquals(report, EvalReportFormat.fromJson(EvalReportFormat.json(report)))

        val once = EvalRunner(ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, SATISFIED) }, MemorySources(listOf(chapter), contracts))
            .runToReport(listOf(case), EvalOptions())
        assertEquals(null, once.secondReadings)
        assertFalse("Second readings" in EvalReportFormat.text(once))
    }

    @Test
    fun `text marks an aborted run and a case that could not run`() {
        val report = EvalScoring.report(
            outcomes = listOf(CaseOutcome(case, null, null, null, listOf(RunOutcome(1, null, "boom")), error = "boom")),
            repeat = 1, wallMs = 5, corpus = null, aborted = "the LLM backend became unavailable", includeRawReports = true,
        )
        val text = EvalReportFormat.text(report)
        assertTrue("ABORTED: the LLM backend became unavailable" in text, text)
        assertTrue("ERROR: boom" in text, text)
        assertTrue("Model:   - (-), prompt -" in text, text)
        assertTrue("Overall: 0/5 passed (0.0%), 0 failed, 5 missing; 0 ERROR results" in text, text)
        assertFalse("Agreement" in text)
    }

    @Test
    fun `JSON round-trips and has the documented top-level shape`() = runTest {
        val report = sampleReport()
        val json = EvalReportFormat.json(report)

        assertEquals(report, EvalReportFormat.fromJson(json))
        val obj = Json.parseToJsonElement(json).jsonObject
        assertEquals(EvalReport.SCHEMA_VERSION, obj.getValue("schemaVersion").jsonPrimitive.int)
        for (key in listOf("overall", "byCategory", "byTag", "confusion", "errors", "evidence", "timing", "tokens", "agreement", "cases", "warnings")) {
            assertTrue(key in obj, "no '$key'")
        }
        val trial = obj.getValue("cases").jsonArray[0].jsonObject.getValue("runs").jsonArray[0].jsonObject
            .getValue("trials").jsonArray[1].jsonObject
        assertEquals("must_occur[1]", trial.getValue("path").jsonPrimitive.content)
        assertEquals("NOT_FOUND", trial.getValue("actual").jsonPrimitive.content)
        assertEquals("PASS", trial.getValue("outcome").jsonPrimitive.content)
    }

    @Test
    fun `reading JSON ignores keys a newer version added`() = runTest {
        val json = EvalReportFormat.json(sampleReport()).replaceFirst("{", "{\n  \"futureField\": 1,")
        assertEquals(2, EvalReportFormat.fromJson(json).repeat)
    }

    @Test
    fun `percentages and durations`() {
        assertEquals("-", EvalReportFormat.pct(null))
        assertEquals("85.7%", EvalReportFormat.pct(6.0 / 7))
        assertEquals("100.0%", EvalReportFormat.pct(1.0))
        assertEquals("450ms", EvalReportFormat.duration(450))
        assertEquals("12.3s", EvalReportFormat.duration(12_345))
        assertEquals("3m 05s", EvalReportFormat.duration(185_000))
    }
}
