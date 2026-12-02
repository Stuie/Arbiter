package ie.stu.arbiter.model

import kotlin.test.Test
import kotlin.test.assertEquals

class VerificationSummaryTest {

    @Test
    fun `fromResults counts all satisfied`() {
        val results = listOf(
            createResult(VerificationStatus.SATISFIED),
            createResult(VerificationStatus.SATISFIED),
            createResult(VerificationStatus.SATISFIED)
        )

        val summary = VerificationSummary.fromResults(results)

        assertEquals(3, summary.total)
        assertEquals(3, summary.satisfied)
        assertEquals(0, summary.partial)
        assertEquals(0, summary.notFound)
        assertEquals(0, summary.violated)
    }

    @Test
    fun `fromResults counts mixed statuses correctly`() {
        val results = listOf(
            createResult(VerificationStatus.SATISFIED),
            createResult(VerificationStatus.SATISFIED),
            createResult(VerificationStatus.PARTIAL),
            createResult(VerificationStatus.NOT_FOUND),
            createResult(VerificationStatus.VIOLATED)
        )

        val summary = VerificationSummary.fromResults(results)

        assertEquals(5, summary.total)
        assertEquals(2, summary.satisfied)
        assertEquals(1, summary.partial)
        assertEquals(1, summary.notFound)
        assertEquals(1, summary.violated)
    }

    @Test
    fun `fromResults handles empty list`() {
        val summary = VerificationSummary.fromResults(emptyList())

        assertEquals(0, summary.total)
        assertEquals(0, summary.satisfied)
        assertEquals(0, summary.partial)
        assertEquals(0, summary.notFound)
        assertEquals(0, summary.violated)
    }

    @Test
    fun `fromResults counts all partial`() {
        val results = listOf(
            createResult(VerificationStatus.PARTIAL),
            createResult(VerificationStatus.PARTIAL)
        )

        val summary = VerificationSummary.fromResults(results)

        assertEquals(2, summary.total)
        assertEquals(0, summary.satisfied)
        assertEquals(2, summary.partial)
        assertEquals(0, summary.notFound)
        assertEquals(0, summary.violated)
    }

    @Test
    fun `fromResults counts all not_found`() {
        val results = listOf(
            createResult(VerificationStatus.NOT_FOUND),
            createResult(VerificationStatus.NOT_FOUND),
            createResult(VerificationStatus.NOT_FOUND),
            createResult(VerificationStatus.NOT_FOUND)
        )

        val summary = VerificationSummary.fromResults(results)

        assertEquals(4, summary.total)
        assertEquals(0, summary.satisfied)
        assertEquals(0, summary.partial)
        assertEquals(4, summary.notFound)
        assertEquals(0, summary.violated)
    }

    @Test
    fun `fromResults counts all violated`() {
        val results = listOf(
            createResult(VerificationStatus.VIOLATED)
        )

        val summary = VerificationSummary.fromResults(results)

        assertEquals(1, summary.total)
        assertEquals(0, summary.satisfied)
        assertEquals(0, summary.partial)
        assertEquals(0, summary.notFound)
        assertEquals(1, summary.violated)
    }

    @Test
    fun `fromResults total equals sum of all categories`() {
        val results = listOf(
            createResult(VerificationStatus.SATISFIED),
            createResult(VerificationStatus.SATISFIED),
            createResult(VerificationStatus.PARTIAL),
            createResult(VerificationStatus.PARTIAL),
            createResult(VerificationStatus.PARTIAL),
            createResult(VerificationStatus.NOT_FOUND),
            createResult(VerificationStatus.VIOLATED),
            createResult(VerificationStatus.VIOLATED)
        )

        val summary = VerificationSummary.fromResults(results)

        val sum = summary.satisfied + summary.partial + summary.notFound + summary.violated
        assertEquals(summary.total, sum)
        assertEquals(8, summary.total)
    }

    private fun createResult(status: VerificationStatus): VerificationResult {
        return VerificationResult(
            contract = Contract(
                path = ContractPath("test.path"),
                description = "Test description",
                category = ContractCategory.MUST_ACHIEVE
            ),
            status = status,
            confidence = Confidence.MEDIUM,
            evidence = null,
            note = null
        )
    }
}
