package ie.stu.arbiter.eval

import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationStatus.SATISFIED
import ie.stu.arbiter.model.VerificationStatus.VIOLATED
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Book cases (decision 0707): a small two-chapter project run through the facade with scripted answers. */
class EvalRunnerBookTest {

    @TempDir
    lateinit var corpus: Path

    private val limp = "Orrin's limp is on the same leg wherever it is described"
    private val promise = "Ilse pays Harrow the debt she promised to clear"

    private val expected = """
        "1/must_occur[0]": satisfied
        "1/book.canon[0]": satisfied
        "2/must_occur[0]":
          expect: satisfied
          tags: [see]
        "2/book.canon[0]": violated
        "2/continuity.state_after.ilse.place": satisfied
        "1/state_after.ilse.place": satisfied
        "book/canon[0]": violated
        "book/continuity": satisfied
        "book/across[0]":
          expect: violated
          tags: [across]
        "book/targets.chapters": satisfied
    """.trimIndent() + "\n"

    /** Writes the case and returns it loaded. */
    private fun bookCase(name: String = "ferry-book", expectedYaml: String = expected, final: Boolean = false): EvalCase {
        val dir = corpus.resolve(name).createDirectories()
        dir.resolve("case.yaml").writeText("name: $name\ntitle: Ferry\nbook: true\n" + (if (final) "final: true\n" else ""))
        dir.resolve("arbiter.yaml").writeText(
            "source:\n  type: markdown\n  path: manuscript.md\n  split: heading1\ncontracts:\n  dir: contracts\n",
        )
        dir.resolve("manuscript.md").writeText(
            "# The Ferry\n\nIlse boarded the ferry at dawn. Captain Orrin limped on his left leg as he took the rope. " +
                "She promised Jonah she would clear his debt to Harrow.\n\n" +
                "# Salt Works\n\nOrrin came down the steps, favouring his right leg. Ilse counted the coins onto Harrow's desk.\n",
        )
        val contracts = dir.resolve("contracts").createDirectories()
        contracts.resolve("book.md").writeText(
            "---\nbook: true\n---\n# Book\n\n## Targets\n- chapters: 2\n\n## Canon\n- Orrin limps on his left leg\n\n" +
                "## Continuity\n- state_after\n\n## Across chapters\n- $limp\n",
        )
        contracts.resolve("ch-1.yaml").writeText(
            "chapter: 1\nmust_occur:\n  - \"Ilse boards the ferry\"\nstate_after:\n  ilse:\n    place: \"Ilse is on the ferry\"\n",
        )
        contracts.resolve("ch-2.yaml").writeText("chapter: 2\nmust_occur:\n  - text: \"$promise\"\n    see: 1\n")
        dir.resolve("expected.yaml").writeText(expectedYaml)
        return EvalCorpus.load(dir)
    }

    private fun verifier(case: EvalCase, override: Map<String, VerificationStatus> = emptyMap()) = BookOracleVerifier { ref, c ->
        val key = "${ref.order}/${c.path.value}"
        override[key] ?: case.expectationForKey(key)?.preferred
    }

    private fun steps(across: VerificationStatus = VIOLATED, upheld: Boolean = true) = BookOracle(
        statusOf = { requirement ->
            when (requirement) {
                limp -> across to ContractCategory.ACROSS
                promise -> SATISFIED to ContractCategory.MUST_OCCUR
                else -> null
            }
        },
        upheld = { upheld },
    )

    @Test
    fun `a book case runs every chapter, the comparisons and the Book section, and scores them all`() = runTest {
        val case = bookCase()
        val steps = steps()
        val runner = EvalRunner(verifier(case), llm = steps.llm)

        val started = runner.run(listOf(case)).filterIsInstance<EvalEvent.RunStarted>().toList().single()
        assertNull(started.chapter)
        assertEquals(listOf("The Ferry", "Salt Works"), started.chapters.map { it.displayName })
        assertEquals(6, started.contracts, "3 chapter contracts, 2 book contracts and a target")

        steps.llm.reset()
        val report = runner.runToReport(listOf(case))
        val caseReport = report.cases.single()
        val run = caseReport.runs.single()
        assertEquals(Metrics.of(case.expected.size, 0, 0), report.overall, report.warnings.toString())
        assertTrue(report.warnings.isEmpty(), report.warnings.toString())
        assertTrue(caseReport.book)
        assertEquals(2, caseReport.chapters.size)

        val byPath = run.trials.associateBy { it.path }
        val canon = byPath.getValue("book/canon[0]")
        assertEquals("canon", canon.category)
        assertEquals(listOf("1. The Ferry" to SATISFIED, "2. Salt Works" to VIOLATED), canon.parts.map { it.chapter to it.status })
        assertFalse(canon.compared)
        assertEquals("canon", byPath.getValue("2/book.canon[0]").category)
        assertEquals("continuity", byPath.getValue("2/continuity.state_after.ilse.place").category)
        assertEquals("continuity", byPath.getValue("book/continuity").category)
        val across = byPath.getValue("book/across[0]")
        assertTrue(across.compared && !across.dismissed)
        assertEquals("across", across.category)
        assertTrue(across.evidenceQuotes > 0, "the comparison's evidence is kept")
        assertTrue(byPath.getValue("2/must_occur[0]").compared, "a see contract is decided in steps")
        assertFalse(byPath.getValue("1/must_occur[0]").compared)

        // Two chapter runs, plus every step call, which no chapter report counts.
        assertEquals(steps.llm.requests.size, run.stepCalls)
        assertTrue(run.stepCalls >= 4, "notes for each chapter, then decisions and a confirmation")
        assertEquals(2 + run.stepCalls, run.llmCalls)

        val confirmation = assertNotNull(report.confirmation)
        assertEquals(2, confirmation.comparisons)
        assertEquals(0, confirmation.dismissed)
        assertEquals(1 to 1, confirmation.caught to confirmation.expectedProblem)
        assertEquals(0 to 1, confirmation.falseAlarms to confirmation.expectedPass)
    }

    @Test
    fun `a problem dismissed on confirmation is a pass, flagged, and counted before confirmation`() = runTest {
        val case = bookCase()
        val report = EvalRunner(verifier(case), llm = steps(upheld = false).llm).runToReport(listOf(case))

        val across = report.cases.single().runs.single().trials.single { it.path == "book/across[0]" }
        assertEquals(SATISFIED, across.actual)
        assertEquals(TrialOutcome.FAIL, across.outcome)
        assertTrue(across.dismissed)
        val k = assertNotNull(report.confirmation)
        assertEquals(1, k.dismissed)
        assertEquals(0, k.caught)
        assertEquals(1, k.caughtBeforeConfirmation)

        val text = EvalReportFormat.text(report)
        assertContains(text, "FAIL ferry-book book/across[0]: expected violated, got satisfied")
        assertContains(text, "a first reading found a problem; confirmation dismissed it")
        assertContains(text, "problems found (expected violated): 0/1 reported; 1/1 before confirmation")
    }

    @Test
    fun `a failed Book-section result lists each chapter's share`() = runTest {
        val case = bookCase()
        val report = EvalRunner(verifier(case, mapOf("2/book.canon[0]" to SATISFIED)), llm = steps().llm).runToReport(listOf(case))

        val trials = report.cases.single().runs.single().trials.associateBy { it.path }
        assertEquals(TrialOutcome.FAIL, trials.getValue("2/book.canon[0]").outcome)
        assertEquals(SATISFIED, trials.getValue("book/canon[0]").actual)
        val text = EvalReportFormat.text(report)
        assertContains(text, "FAIL ferry-book book/canon[0]: expected violated, got satisfied")
        assertContains(text, "       2. Salt Works: satisfied")
        assertContains(EvalReportFormat.json(report), "\"parts\"")
    }

    @Test
    fun `results without an expected verdict, and verdicts no run produced, are warned about`() = runTest {
        val trimmed = expected.replace("\"1/book.canon[0]\": satisfied\n", "") + "\"book/must_occur[0]\": satisfied\n"
        val case = bookCase(expectedYaml = trimmed)
        val report = EvalRunner(verifier(case, mapOf("1/book.canon[0]" to SATISFIED)), llm = steps().llm).runToReport(listOf(case))

        val missing = report.cases.single().runs.single().trials.single { it.path == "book/must_occur[0]" }
        assertEquals(TrialOutcome.MISSING, missing.outcome)
        assertEquals("no result with this path in the Book section", missing.missingReason)
        assertEquals(listOf("1/book.canon[0]"), report.cases.single().unscored)
        assertEquals(listOf("book/must_occur[0]"), report.cases.single().unmatched)
        assertTrue(report.warnings.any { "result '1/book.canon[0]' has no expected verdict" in it }, report.warnings.toString())
    }

    @Test
    fun `a book case cannot run without a model client, or with a scope that names no chapter`() = runTest {
        val case = bookCase()
        val noClient = EvalRunner(verifier(case)).runToReport(listOf(case))
        assertContains(noClient.cases.single().error.orEmpty(), "is a book case")
        assertEquals(Metrics.of(0, 0, case.expected.size), noClient.overall)

        val stray = bookCase("stray-scope", expected + "\"9/must_occur[0]\": satisfied\n")
        val report = EvalRunner(verifier(stray), llm = steps().llm).runToReport(listOf(stray))
        assertContains(report.cases.single().error.orEmpty(), "the scope '9'")
    }

    @Test
    fun `final adds the finishing checks to the Book section`() = runTest {
        val case = bookCase(expectedYaml = expected + "\"book/final.written\": satisfied\n\"book/final.placeholders\": satisfied\n", final = true)
        val report = EvalRunner(verifier(case), llm = steps().llm).runToReport(listOf(case))
        assertEquals(Metrics.of(case.expected.size, 0, 0), report.overall, report.warnings.toString())
    }
}
