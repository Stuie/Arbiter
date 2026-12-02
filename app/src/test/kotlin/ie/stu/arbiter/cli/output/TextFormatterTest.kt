package ie.stu.arbiter.cli.output

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.testing.TestChapters
import ie.stu.arbiter.testing.TestReports
import ie.stu.arbiter.testing.TestReports.result
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TextFormatterTest {

    private val formatter = TextFormatter()

    @Test
    fun `formats satisfied result with checkmark`() {
        val report = TestReports.report(
            result(
                "must_establish.protagonist.name", VerificationStatus.SATISFIED, Confidence.HIGH,
                evidence = listOf(Evidence.located("Renick Val wiped the sweat", TextSpan(0, 26))),
            )
        )

        val output = formatter.format(report)

        assertTrue("[OK] must_establish.protagonist.name [high]" in output, output)
        assertTrue("Evidence: \"Renick Val wiped the sweat\"" in output, output)
    }

    @Test
    fun `marks evidence that was not found in the text`() {
        val report = TestReports.report(
            result(
                "must_occur[0]", VerificationStatus.SATISFIED,
                evidence = listOf(
                    Evidence.located("real quote", TextSpan(0, 10)),
                    Evidence.unverified("invented quote"),
                ),
            )
        )

        val output = formatter.format(report)

        assertTrue("  Evidence: \"real quote\"" in output, output)
        assertTrue("  Evidence (not found in text): \"invented quote\"" in output, output)
    }

    @Test
    fun `formats partial result with question mark`() {
        val report = TestReports.report(
            result("must_occur.status_quo", VerificationStatus.PARTIAL, Confidence.MEDIUM, note = "Implied but not explicit")
        )

        val output = formatter.format(report)

        assertTrue("[??] must_occur.status_quo [medium]" in output, output)
        assertTrue("Note: Implied but not explicit" in output, output)
    }

    @Test
    fun `formats not_found result`() {
        val output = formatter.format(
            TestReports.report(result("must_achieve.vivid_detail", VerificationStatus.NOT_FOUND, Confidence.LOW))
        )

        assertTrue("[--] must_achieve.vivid_detail [low]" in output, output)
    }

    @Test
    fun `formats violated result`() {
        val output = formatter.format(
            TestReports.report(result("must_not.exposition_dump", VerificationStatus.VIOLATED, Confidence.HIGH))
        )

        assertTrue("[!!] must_not.exposition_dump [high]" in output, output)
    }

    @Test
    fun `formats error result with its reason`() {
        val output = formatter.format(
            TestReports.report(result("must_occur[1]", VerificationStatus.ERROR, note = "The model's reply was not valid JSON"))
        )

        assertTrue("[ER] must_occur[1] [low]" in output, output)
        assertTrue("Error: The model's reply was not valid JSON" in output, output)
    }

    @Test
    fun `marks cached results`() {
        val output = formatter.format(
            TestReports.report(result("must_occur[0]", VerificationStatus.SATISFIED, fromCache = true))
        )

        assertTrue("[OK] must_occur[0] [high] (cached)" in output, output)
    }

    @Test
    fun `includes chapter, source and contracts`() {
        val report = TestReports.report(
            chapter = TestChapters.ref(id = "draft", title = null, order = 1),
            source = "file: chapters/01/draft.md",
            contractSources = listOf("chapters/01/contracts.yaml"),
        )

        val output = formatter.format(report)

        assertTrue("Chapter: Chapter 1 (draft)" in output, output)
        assertTrue("Source: file: chapters/01/draft.md" in output, output)
        assertTrue("Contracts: chapters/01/contracts.yaml" in output, output)
    }

    @Test
    fun `includes summary line with errors`() {
        val report = TestReports.report(
            result("a", VerificationStatus.SATISFIED),
            result("b", VerificationStatus.SATISFIED),
            result("c", VerificationStatus.PARTIAL),
            result("d", VerificationStatus.NOT_FOUND),
            result("e", VerificationStatus.ERROR),
        )

        val output = formatter.format(report)

        assertTrue("Summary: 2/5 satisfied, 1 partial, 1 not found, 0 violated, 1 errors" in output, output)
    }

    @Test
    fun `sorts worst first and hides satisfied with problems-only`() {
        val report = TestReports.report(
            result("ok", VerificationStatus.SATISFIED),
            result("bad", VerificationStatus.VIOLATED, category = ContractCategory.MUST_NOT),
            result("err", VerificationStatus.ERROR),
        )

        val all = TextFormatter().format(report)
        assertTrue(all.indexOf("err") < all.indexOf("bad") && all.indexOf("bad") < all.indexOf("[OK] ok"), all)

        val problems = TextFormatter(problemsOnly = true).format(report)
        assertFalse("[OK] ok" in problems, problems)
        assertTrue("[!!] bad" in problems, problems)
    }

    @Test
    fun `shows warnings and timings when asked`() {
        val report = TestReports.report(
            result("must_occur[0]", VerificationStatus.SATISFIED, durationMs = 2_500),
            warnings = listOf("contracts.yaml:3: warning: Unknown key 'pacing'"),
        )

        val output = TextFormatter(showTimings = true).format(report)

        assertTrue("Warnings:\n  - contracts.yaml:3: warning: Unknown key 'pacing'" in output.replace("\r\n", "\n"), output)
        assertTrue("[OK] must_occur[0] [high] (2.5s)" in output, output)
        assertTrue("Time: " in output, output)
        assertFalse("Time: " in formatter.format(report))
    }
}
