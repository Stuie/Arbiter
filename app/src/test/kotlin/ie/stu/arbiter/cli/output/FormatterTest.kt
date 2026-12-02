package ie.stu.arbiter.cli.output

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.project.FailOn
import ie.stu.arbiter.testing.TestReports
import ie.stu.arbiter.testing.TestReports.result
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.charset.Charset
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FormatterTest {

    private val lenient = Json { ignoreUnknownKeys = true }

    private fun detailedReport(): ChapterVerificationReport = TestReports.report(
        result(
            "must_establish.protagonist.name", VerificationStatus.SATISFIED,
            evidence = listOf(
                Evidence.located("Renick Val wiped the sweat", TextSpan(0, 26)),
                Evidence.located("“My dear Mr. Bennet,” said his lady", TextSpan(0, 26)),
            ),
            category = ContractCategory.MUST_ESTABLISH, description = "Renick's name",
        ),
        result(
            "must_occur[0]", VerificationStatus.PARTIAL, Confidence.MEDIUM,
            evidence = listOf(Evidence.unverified("Something happened"), Evidence.located("Mara found", TextSpan(30, 40))),
            note = "Implied but not explicit", fromCache = true,
        ),
        result("must_not[0]", VerificationStatus.VIOLATED, evidence = listOf(Evidence.unverified("Three paragraphs of history")), durationMs = 1200),
        result("must_achieve[0].hook", VerificationStatus.NOT_FOUND, Confidence.LOW),
        result("state_after.renick.location", VerificationStatus.ERROR, note = "The reply was cut off"),
        chapter = ChapterRef("ch-02", "The Letter", 2),
        source = "neo: Book (C:/lib/book-a)",
        warnings = listOf("Chapter file chapters/x.html is missing"),
    )

    @Test
    fun `text shows every quote as found or not, errors, cached marks and warnings, worst first`() {
        val text = TextFormatter().format(detailedReport(), placeholders = 0)

        assertContains(text, "Chapter:   The Letter [id: ch-02]")
        assertContains(text, "Source:    neo: Book (C:/lib/book-a)")
        assertContains(text, "Evidence: \"Renick Val wiped the sweat\"")
        assertContains(text, "Evidence (not found in the text): \"Something happened\"")
        assertContains(text, "Evidence: \"Mara found\"")
        assertContains(text, "Evidence: “My dear Mr. Bennet,” said his lady", message = "dialogue is not wrapped in a second pair of marks")
        assertContains(text, "[??] must_occur[0]: partial, medium confidence (cached)")
        assertContains(text, "[ER] state_after.renick.location: error")
        assertContains(text, "Error: The reply was cut off")
        assertContains(text, "Must not: Requirement for must_not[0]")
        assertContains(text, "Requirement: Renick's name")
        assertContains(text, "Warnings:\n  - Chapter file chapters/x.html is missing")
        assertContains(text, "Summary: 1/5 satisfied, 1 partial, 1 not found, 1 violated, 1 error")
        assertFalse(text.contains("Reminder"))
        val order = listOf("[ER]", "[!!]", "[--]", "[??]", "[OK]").map { text.indexOf(it) }
        assertEquals(order.sorted(), order, "results are sorted worst first")
    }

    @Test
    fun `timings add durations and the statistics line`() {
        val text = TextFormatter(showTimings = true).format(detailedReport())
        assertContains(text, "[!!] must_not[0]: violated, high confidence (1.2s)")
        assertContains(text, "Time: ")
        assertContains(text, "model call")
    }

    @Test
    fun `problems-only hides satisfied results and says so when nothing is left`() {
        val text = TextFormatter(problemsOnly = true).format(detailedReport())
        assertFalse(text.contains("[OK]"))
        val allGood = TestReports.report(result("must_occur[0]", VerificationStatus.SATISFIED))
        assertContains(TextFormatter(problemsOnly = true).format(allGood), "All 1 contract satisfied.")
    }

    @Test
    fun `placeholders give a reminder`() {
        val text = TextFormatter().format(detailedReport(), placeholders = 3)
        assertContains(text, "Reminder: 3 placeholders still in this chapter")
    }

    @Test
    fun `a run shows incomplete and unverified chapters and a total`() {
        val partial = detailedReport()
        val run = VerifyRun(
            listOf(
                ChapterOutcome(partial.chapter, partial, LlmConnectionException("Ollama went away")),
                ChapterOutcome(ChapterRef("ch-03", null, 3), null, ConfigException("The contracts for Chapter 3 have 1 error")),
            ),
        )
        val text = TextFormatter().format(run)
        assertContains(text, "INCOMPLETE: the model became unavailable: Ollama went away")
        assertContains(text, "Chapter:   Chapter 3 [id: ch-03]\nNOT VERIFIED: The contracts for Chapter 3 have 1 error")
        assertContains(text, "Total: 2 chapters (2 not completely verified); 1/5 satisfied")
    }

    @Test
    fun `json is valid, keeps the report schema and adds the run fields`() {
        val report = detailedReport()
        val run = VerifyRun(
            outcomes = listOf(ChapterOutcome(report.chapter, report, placeholders = 2)),
            lint = listOf(ContractWarning("names chapter 'x', which does not exist", Severity.WARNING, "contracts/x.md", 2)),
            failOn = FailOn.VIOLATED,
            project = "C:/novel/arbiter.yaml",
        )
        val root = lenient.parseToJsonElement(JsonOutput.verifyRun(run)).jsonObject

        assertEquals(1, root["exitCode"]!!.jsonPrimitive.int)
        assertEquals("violated", root["failOn"]!!.jsonPrimitive.content)
        assertEquals(1, root["summary"]!!.jsonObject["errors"]!!.jsonPrimitive.int)
        assertEquals(report.stats.durationMs.toInt(), root["stats"]!!.jsonObject["durationMs"]!!.jsonPrimitive.int)
        assertEquals("warning", root["lint"]!!.jsonArray.single().jsonObject["severity"]!!.jsonPrimitive.content)
        val jsonReport = root["reports"]!!.jsonArray.single().jsonObject
        assertEquals(2, jsonReport["placeholders"]!!.jsonPrimitive.int)
        assertTrue(jsonReport["complete"]!!.jsonPrimitive.boolean)
        assertEquals(report, lenient.decodeFromJsonElement(ChapterVerificationReport.serializer(), jsonReport))
        val span = jsonReport["results"]!!.jsonArray[0].jsonObject["evidence"]!!.jsonArray[0].jsonObject["span"]!!.jsonObject
        assertEquals(26, span["end"]!!.jsonPrimitive.int)
    }

    @Test
    fun `json marks partial reports and lists failures`() {
        val report = detailedReport()
        val run = VerifyRun(listOf(ChapterOutcome(report.chapter, report, LlmConnectionException("gone"))))
        val root = lenient.parseToJsonElement(JsonOutput.verifyRun(run)).jsonObject
        assertEquals(3, root["exitCode"]!!.jsonPrimitive.int)
        assertFalse(root["reports"]!!.jsonArray.single().jsonObject["complete"]!!.jsonPrimitive.boolean)
        val failure = root["failures"]!!.jsonArray.single().jsonObject
        assertTrue(failure["backendUnavailable"]!!.jsonPrimitive.boolean)
        assertEquals("LlmConnectionException", failure["errorType"]!!.jsonPrimitive.content)
    }

    @Test
    fun `exit codes rank backend over input over problems`() {
        val ok = TestReports.report(result("must_occur[0]", VerificationStatus.SATISFIED))
        val notFound = TestReports.report(result("must_occur[0]", VerificationStatus.NOT_FOUND))
        val violated = TestReports.report(result("must_occur[0]", VerificationStatus.VIOLATED))
        fun run(vararg o: ChapterOutcome, failOn: FailOn = FailOn.PROBLEMS, lint: List<ContractWarning> = emptyList()) =
            VerifyRun(o.toList(), lint, failOn).exitCode

        assertEquals(0, run(ChapterOutcome(ok.chapter, ok)))
        assertEquals(1, run(ChapterOutcome(notFound.chapter, notFound)))
        assertEquals(0, run(ChapterOutcome(notFound.chapter, notFound), failOn = FailOn.VIOLATED))
        assertEquals(1, run(ChapterOutcome(violated.chapter, violated), failOn = FailOn.VIOLATED))
        assertEquals(0, run(ChapterOutcome(violated.chapter, violated), failOn = FailOn.NEVER))
        val badLint = listOf(ContractWarning("broken", Severity.ERROR, "x.yaml"))
        assertEquals(2, run(ChapterOutcome(violated.chapter, violated), lint = badLint))
        assertEquals(0, VerifyRun(listOf(ChapterOutcome(ok.chapter, ok)), badLint, countLintErrors = false).exitCode)
        assertEquals(2, run(ChapterOutcome(notFound.chapter, notFound), ChapterOutcome(ChapterRef("b", null, 2), null, ConfigException("bad"))))
        assertEquals(
            3,
            run(
                ChapterOutcome(ChapterRef("b", null, 2), null, ConfigException("bad")),
                ChapterOutcome(ChapterRef("c", null, 3), null, LlmConnectionException("down")),
            ),
        )
    }

    @Test
    fun `text folding keeps what a code page can show and folds typography it cannot`() {
        val folding = TextFolding(Charset.forName("IBM437"))
        assertEquals("\"Which way?\" -- she said... 'yes'", folding.fold("\u201cWhich way?\u201d \u2014 she said\u2026 \u2018yes\u2019"))
        assertEquals("caf\u00e9", folding.fold("caf\u00e9"), "IBM437 has e-acute")
        assertNull(TextFolding.forCharset(Charsets.UTF_8))
        assertNull(TextFolding.forCharset(null))
    }
}
