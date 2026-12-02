package ie.stu.arbiter.cli.output

import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationSummary
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JsonFormatterTest {

    private val formatter = JsonFormatter()
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `produces valid JSON output`() {
        val report = createSampleReport()
        val output = formatter.format(report)

        // Should be valid JSON - parse without throwing
        val parsed = json.decodeFromString<ChapterVerificationReport>(output)
        assertEquals(report.draftPath, parsed.draftPath)
        assertEquals(report.contractsPath, parsed.contractsPath)
    }

    @Test
    fun `output includes all report fields`() {
        val report = createSampleReport()
        val output = formatter.format(report)

        assertTrue("draftPath" in output)
        assertTrue("contractsPath" in output)
        assertTrue("results" in output)
        assertTrue("summary" in output)
    }

    @Test
    fun `serializes verification results correctly`() {
        val report = createSampleReport()
        val output = formatter.format(report)

        // Check that result fields are present
        assertTrue("status" in output)
        assertTrue("confidence" in output)
        assertTrue("SATISFIED" in output)
        assertTrue("HIGH" in output)
    }

    @Test
    fun `handles null evidence and note`() {
        val report = ChapterVerificationReport(
            draftPath = "test.md",
            contractsPath = "test.yaml",
            results = listOf(
                VerificationResult(
                    contract = createContract("test.path"),
                    status = VerificationStatus.NOT_FOUND,
                    confidence = Confidence.LOW,
                    evidence = null,
                    note = null
                )
            ),
            summary = VerificationSummary(1, 0, 0, 1, 0)
        )

        val output = formatter.format(report)

        // Should still be valid JSON
        val parsed = json.decodeFromString<ChapterVerificationReport>(output)
        assertEquals(1, parsed.results.size)
        assertEquals(null, parsed.results[0].evidence)
        assertEquals(null, parsed.results[0].note)
    }

    @Test
    fun `handles empty results list`() {
        val report = ChapterVerificationReport(
            draftPath = "empty.md",
            contractsPath = "empty.yaml",
            results = emptyList(),
            summary = VerificationSummary(0, 0, 0, 0, 0)
        )

        val output = formatter.format(report)

        val parsed = json.decodeFromString<ChapterVerificationReport>(output)
        assertTrue(parsed.results.isEmpty())
    }

    @Test
    fun `handles special characters in evidence`() {
        val report = ChapterVerificationReport(
            draftPath = "test.md",
            contractsPath = "test.yaml",
            results = listOf(
                VerificationResult(
                    contract = createContract("test.special"),
                    status = VerificationStatus.SATISFIED,
                    confidence = Confidence.HIGH,
                    evidence = """He said, "Hello, world!" and laughed.""",
                    note = "Contains quotes and special chars: \t\n"
                )
            ),
            summary = VerificationSummary(1, 1, 0, 0, 0)
        )

        val output = formatter.format(report)

        // Should produce valid JSON with escaped special chars
        val parsed = json.decodeFromString<ChapterVerificationReport>(output)
        assertEquals("""He said, "Hello, world!" and laughed.""", parsed.results[0].evidence)
    }

    @Test
    fun `output is pretty printed`() {
        val report = createSampleReport()
        val output = formatter.format(report)

        // Pretty printed JSON has newlines and indentation
        assertTrue(output.contains("\n"))
        assertTrue(output.contains("  ")) // Indentation
    }

    @Test
    fun `round trip preserves all data`() {
        val original = createDetailedReport()
        val output = formatter.format(original)
        val parsed = json.decodeFromString<ChapterVerificationReport>(output)

        assertEquals(original.draftPath, parsed.draftPath)
        assertEquals(original.contractsPath, parsed.contractsPath)
        assertEquals(original.results.size, parsed.results.size)
        assertEquals(original.summary, parsed.summary)

        // Check individual results
        original.results.zip(parsed.results).forEach { (orig, parsed) ->
            assertEquals(orig.status, parsed.status)
            assertEquals(orig.confidence, parsed.confidence)
            assertEquals(orig.evidence, parsed.evidence)
            assertEquals(orig.note, parsed.note)
            assertEquals(orig.contract.path, parsed.contract.path)
            assertEquals(orig.contract.description, parsed.contract.description)
            assertEquals(orig.contract.category, parsed.contract.category)
        }
    }

    private fun createContract(path: String, category: ContractCategory = ContractCategory.MUST_ESTABLISH): Contract {
        return Contract(
            path = ContractPath(path),
            description = "Test contract for $path",
            category = category
        )
    }

    private fun createSampleReport(): ChapterVerificationReport {
        return ChapterVerificationReport(
            draftPath = "chapters/01/draft.md",
            contractsPath = "chapters/01/contracts.yaml",
            results = listOf(
                VerificationResult(
                    contract = createContract("must_establish.protagonist.name"),
                    status = VerificationStatus.SATISFIED,
                    confidence = Confidence.HIGH,
                    evidence = "Renick Val wiped the sweat from his forehead",
                    note = null
                )
            ),
            summary = VerificationSummary(1, 1, 0, 0, 0)
        )
    }

    private fun createDetailedReport(): ChapterVerificationReport {
        return ChapterVerificationReport(
            draftPath = "chapters/02/draft.md",
            contractsPath = "chapters/02/contracts.yaml",
            results = listOf(
                VerificationResult(
                    contract = createContract("must_establish.protagonist.name", ContractCategory.MUST_ESTABLISH),
                    status = VerificationStatus.SATISFIED,
                    confidence = Confidence.HIGH,
                    evidence = "The protagonist appeared",
                    note = null
                ),
                VerificationResult(
                    contract = createContract("must_occur.event", ContractCategory.MUST_OCCUR),
                    status = VerificationStatus.PARTIAL,
                    confidence = Confidence.MEDIUM,
                    evidence = "Something happened",
                    note = "Implied but not explicit"
                ),
                VerificationResult(
                    contract = createContract("must_not.exposition", ContractCategory.MUST_NOT),
                    status = VerificationStatus.VIOLATED,
                    confidence = Confidence.HIGH,
                    evidence = "Three paragraphs of history",
                    note = "Contains exposition dump"
                ),
                VerificationResult(
                    contract = createContract("must_achieve.hook", ContractCategory.MUST_ACHIEVE),
                    status = VerificationStatus.NOT_FOUND,
                    confidence = Confidence.LOW,
                    evidence = null,
                    note = "No clear hook identified"
                )
            ),
            summary = VerificationSummary(4, 1, 1, 1, 1)
        )
    }
}
