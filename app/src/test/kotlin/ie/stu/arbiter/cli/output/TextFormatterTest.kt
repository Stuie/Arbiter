package ie.stu.arbiter.cli.output

import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationSummary
import kotlin.test.Test
import kotlin.test.assertTrue

class TextFormatterTest {

    private val formatter = TextFormatter()

    @Test
    fun `formats satisfied result with checkmark`() {
        val report = createReport(
            VerificationResult(
                contract = Contract(
                    path = ContractPath("must_establish.protagonist.name"),
                    description = "Character's name introduced",
                    category = ContractCategory.MUST_ESTABLISH
                ),
                status = VerificationStatus.SATISFIED,
                confidence = Confidence.HIGH,
                evidence = "Renick Val wiped the sweat",
                note = null
            )
        )

        val output = formatter.format(report)

        assertTrue("[OK] must_establish.protagonist.name [high]" in output)
        assertTrue("Evidence: \"Renick Val wiped the sweat\"" in output)
    }

    @Test
    fun `formats partial result with question mark`() {
        val report = createReport(
            VerificationResult(
                contract = Contract(
                    path = ContractPath("must_occur.status_quo"),
                    description = "Status quo established",
                    category = ContractCategory.MUST_OCCUR
                ),
                status = VerificationStatus.PARTIAL,
                confidence = Confidence.MEDIUM,
                evidence = "He was only a couple more days",
                note = "Implied but not explicit"
            )
        )

        val output = formatter.format(report)

        assertTrue("[??] must_occur.status_quo [medium]" in output)
        assertTrue("Note: Implied but not explicit" in output)
    }

    @Test
    fun `formats not_found result`() {
        val report = createReport(
            VerificationResult(
                contract = Contract(
                    path = ContractPath("must_achieve.vivid_detail"),
                    description = "One vivid sensory detail",
                    category = ContractCategory.MUST_ACHIEVE
                ),
                status = VerificationStatus.NOT_FOUND,
                confidence = Confidence.LOW,
                evidence = null,
                note = "No specific detail found"
            )
        )

        val output = formatter.format(report)

        assertTrue("[--] must_achieve.vivid_detail [low]" in output)
    }

    @Test
    fun `formats violated result`() {
        val report = createReport(
            VerificationResult(
                contract = Contract(
                    path = ContractPath("must_not.exposition_dump"),
                    description = "No exposition dumps",
                    category = ContractCategory.MUST_NOT
                ),
                status = VerificationStatus.VIOLATED,
                confidence = Confidence.HIGH,
                evidence = "Three paragraphs of history",
                note = null
            )
        )

        val output = formatter.format(report)

        assertTrue("[!!] must_not.exposition_dump [high]" in output)
    }

    @Test
    fun `includes chapter and contracts paths`() {
        val report = ChapterVerificationReport(
            draftPath = "chapters/01/draft.md",
            contractsPath = "chapters/01/contracts.yaml",
            results = emptyList(),
            summary = VerificationSummary(0, 0, 0, 0, 0)
        )

        val output = formatter.format(report)

        assertTrue("Chapter: chapters/01/draft.md" in output)
        assertTrue("Contracts: chapters/01/contracts.yaml" in output)
    }

    @Test
    fun `includes summary line`() {
        val report = ChapterVerificationReport(
            draftPath = "draft.md",
            contractsPath = "contracts.yaml",
            results = listOf(
                createSatisfiedResult(),
                createSatisfiedResult(),
                createPartialResult(),
                createNotFoundResult()
            ),
            summary = VerificationSummary(4, 2, 1, 1, 0)
        )

        val output = formatter.format(report)

        assertTrue("Summary: 2/4 satisfied, 1 partial, 1 not found" in output)
    }

    private fun createReport(vararg results: VerificationResult): ChapterVerificationReport {
        return ChapterVerificationReport(
            draftPath = "draft.md",
            contractsPath = "contracts.yaml",
            results = results.toList(),
            summary = VerificationSummary.fromResults(results.toList())
        )
    }

    private fun createSatisfiedResult() = VerificationResult(
        contract = Contract(
            path = ContractPath("test"),
            description = "test",
            category = ContractCategory.MUST_ACHIEVE
        ),
        status = VerificationStatus.SATISFIED,
        confidence = Confidence.HIGH,
        evidence = null,
        note = null
    )

    private fun createPartialResult() = VerificationResult(
        contract = Contract(
            path = ContractPath("test"),
            description = "test",
            category = ContractCategory.MUST_ACHIEVE
        ),
        status = VerificationStatus.PARTIAL,
        confidence = Confidence.MEDIUM,
        evidence = null,
        note = null
    )

    private fun createNotFoundResult() = VerificationResult(
        contract = Contract(
            path = ContractPath("test"),
            description = "test",
            category = ContractCategory.MUST_ACHIEVE
        ),
        status = VerificationStatus.NOT_FOUND,
        confidence = Confidence.LOW,
        evidence = null,
        note = null
    )
}
