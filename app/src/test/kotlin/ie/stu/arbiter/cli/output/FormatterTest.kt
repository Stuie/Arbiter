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
import ie.stu.arbiter.model.VerificationSummary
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

    private fun run(report: ChapterVerificationReport, placeholders: Int? = null) =
        VerifyRun(listOf(ChapterOutcome(report.chapter, report, placeholders = placeholders)))

    private val detail = TextFormatter.DETAIL

    @Test
    fun `a chapter lists every contract worst first, with details under problems only`() {
        val text = TextFormatter().format(run(detailedReport()))

        assertContains(text, "2. The Letter   1 passed, 3 failed, 1 error\n")
        assertContains(text, "  ! Chapter file chapters/x.html is missing\n")
        assertContains(text, "  ERROR      Requirement for state_after.renick.location\n${detail}The reply was cut off\n")
        assertContains(text, "  VIOLATED   Requirement for must_not[0]\n$detail\"Three paragraphs of history\" (not found in the text)\n")
        assertContains(text, "  NOT FOUND  Requirement for must_achieve[0].hook  (low confidence)\n")
        assertContains(text, "  PARTIAL    Requirement for must_occur[0]  (medium confidence)\n${detail}Implied but not explicit\n")
        assertContains(text, "$detail\"Something happened\" (not found in the text)\n$detail\"Mara found\"\n")
        assertContains(text, "  PASS       Renick's name\n")
        assertFalse(text.contains("Renick Val wiped"), "evidence for passing contracts only with --verbose")
        assertFalse(text.contains("cached"), "cache marks only with --verbose or --timings")
        assertFalse(text.contains("Total"), "no total for one chapter")
        assertFalse(text.contains("\u001b"), "plain without colours")
        val order = listOf("ERROR ", "VIOLATED", "NOT FOUND", "PARTIAL", "PASS").map { text.indexOf("  $it") }
        assertEquals(order.sorted(), order, "results are sorted worst first")
    }

    @Test
    fun `verbose adds evidence for passes, ids, sources, paths and cache marks`() {
        val text = TextFormatter(verbose = true).format(run(detailedReport()))
        assertContains(text, "  id: ch-02; neo: Book (C:/lib/book-a)\n")
        assertContains(text, "$detail\"Renick Val wiped the sweat\"\n")
        assertContains(text, "$detail“My dear Mr. Bennet,” said his lady\n", message = "dialogue is not wrapped in a second pair of marks")
        assertContains(text, "  PARTIAL    Requirement for must_occur[0]  (medium confidence, cached)")
        assertContains(text, "${detail}must_establish.protagonist.name\n")
    }

    @Test
    fun `timings add durations and the statistics line`() {
        val text = TextFormatter(showTimings = true).format(run(detailedReport()))
        assertContains(text, "  VIOLATED   Requirement for must_not[0]  (1.2s)")
        assertContains(text, "Time: ")
        assertContains(text, "model call")
    }

    @Test
    fun `problems-only hides passing contracts but keeps the tally`() {
        val text = TextFormatter(problemsOnly = true).format(run(detailedReport()))
        assertFalse(text.contains("PASS"))
        val allGood = TestReports.report(result("must_occur[0]", VerificationStatus.SATISFIED))
        val good = TextFormatter(problemsOnly = true).format(run(allGood))
        assertContains(good, "1 passed")
        assertFalse(good.contains("PASS"))
    }

    @Test
    fun `placeholders give a reminder`() {
        val text = TextFormatter().format(run(detailedReport(), placeholders = 3))
        assertContains(text, "  ! 3 placeholders left in this chapter; the text they stand for is not checked\n")
    }

    @Test
    fun `an unwritten chapter shows its contracts as skipped, without its warnings, and does not fail the run`() {
        val unwritten = TestReports.report(
            result("must_occur[0]", VerificationStatus.SKIPPED, note = "Not checked: the chapter has no text yet."),
            chapter = ChapterRef("ch-04", null, 4),
            warnings = listOf("Chapter 4 has no text"),
        )
        val text = TextFormatter().format(run(unwritten))
        assertContains(text, "4. Chapter 4   1 skipped, not written yet\n  SKIPPED    Requirement for must_occur[0]\n")
        assertFalse(text.contains("has no text"), "the obvious warning and note are left out")
        assertContains(TextFormatter(verbose = true).format(run(unwritten)), "  ! Chapter 4 has no text")
        assertEquals(0, run(unwritten).exitCode)
    }

    @Test
    fun `chapters without contracts share one line, and the total counts only checked chapters`() {
        val checked = TestReports.report(result("must_occur[0]", VerificationStatus.SATISFIED), chapter = ChapterRef("ch-01", "Start", 1))
        val empty = TestReports.report(chapter = ChapterRef("ch-05", "Interlude", 5))
        val run = VerifyRun(listOf(ChapterOutcome(checked.chapter, checked), ChapterOutcome(empty.chapter, empty)))
        val text = TextFormatter().format(run)
        assertContains(text, "No contracts yet: 5. Interlude\n")
        assertFalse(text.contains("5. Interlude   "))
        assertContains(text, "Total: 1 passed (1 contract in 1 chapter)")
        assertContains(TextFormatter(verbose = true).format(run), "5. Interlude   no contracts")
    }

    @Test
    fun `a run shows stopped and unchecked chapters and a total`() {
        val partial = detailedReport()
        val run = VerifyRun(
            listOf(
                ChapterOutcome(partial.chapter, partial, LlmConnectionException("Ollama went away")),
                ChapterOutcome(ChapterRef("ch-03", null, 3), null, ConfigException("The contracts for Chapter 3 have 1 error")),
            ),
        )
        val text = TextFormatter().format(run)
        assertContains(text, "  STOPPED  the model became unavailable: Ollama went away")
        assertContains(text, "3. Chapter 3   not checked\n  NOT CHECKED  The contracts for Chapter 3 have 1 error")
        assertContains(text, "Total: 1 passed, 3 failed, 1 error (5 contracts in 1 chapter); 2 chapters not completely checked")
    }

    @Test
    fun `colours mark passes green, failures red, skipped yellow and errors magenta`() {
        val report = TestReports.report(
            result("must_occur[0]", VerificationStatus.SATISFIED),
            result("must_occur[1]", VerificationStatus.NOT_FOUND),
            result("must_occur[2]", VerificationStatus.ERROR),
            result("must_occur[3]", VerificationStatus.SKIPPED),
        )
        val text = TextFormatter(Style(enabled = true)).format(run(report))
        assertContains(text, "\u001b[32mPASS")
        assertContains(text, "\u001b[31mNOT FOUND")
        assertContains(text, "\u001b[35mERROR")
        assertContains(text, "\u001b[33mSKIPPED")
        assertContains(text, "\u001b[32m1 passed")
        assertContains(text, "\u001b[31m1 failed")
    }

    @Test
    fun `the tally leaves out counts of zero`() {
        fun tally(vararg s: VerificationStatus) =
            Words.tally(VerificationSummary.fromResults(s.mapIndexed { i, st -> result("must_occur[$i]", st) }))
        assertEquals("2 passed", tally(VerificationStatus.SATISFIED, VerificationStatus.SATISFIED))
        assertEquals(
            "1 passed, 3 failed, 1 skipped",
            tally(
                VerificationStatus.SATISFIED, VerificationStatus.PARTIAL, VerificationStatus.NOT_FOUND,
                VerificationStatus.VIOLATED, VerificationStatus.SKIPPED,
            ),
        )
        assertEquals("2 errors", tally(VerificationStatus.ERROR, VerificationStatus.ERROR))
        assertEquals("no contracts", tally())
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
        assertEquals(0, root["summary"]!!.jsonObject["skipped"]!!.jsonPrimitive.int)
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
