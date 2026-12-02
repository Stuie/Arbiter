package ie.stu.arbiter.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VerificationSummaryTest {

    @Test
    fun `fromResults counts all satisfied`() {
        val results = listOf(
            createResult(VerificationStatus.SATISFIED),
            createResult(VerificationStatus.SATISFIED),
            createResult(VerificationStatus.SATISFIED)
        )

        val summary = VerificationSummary.fromResults(results)

        assertEquals(VerificationSummary(total = 3, satisfied = 3, partial = 0, notFound = 0, violated = 0, errors = 0), summary)
        assertEquals(0, summary.problems)
    }

    @Test
    fun `fromResults counts mixed statuses correctly`() {
        val results = listOf(
            createResult(VerificationStatus.SATISFIED),
            createResult(VerificationStatus.SATISFIED),
            createResult(VerificationStatus.PARTIAL),
            createResult(VerificationStatus.NOT_FOUND),
            createResult(VerificationStatus.VIOLATED),
            createResult(VerificationStatus.ERROR)
        )

        val summary = VerificationSummary.fromResults(results)

        assertEquals(6, summary.total)
        assertEquals(2, summary.satisfied)
        assertEquals(1, summary.partial)
        assertEquals(1, summary.notFound)
        assertEquals(1, summary.violated)
        assertEquals(1, summary.errors)
        assertEquals(4, summary.problems)
    }

    @Test
    fun `fromResults handles empty list`() {
        val summary = VerificationSummary.fromResults(emptyList())

        assertEquals(VerificationSummary(0, 0, 0, 0, 0, 0), summary)
    }

    @Test
    fun `fromResults counts all partial`() {
        val summary = VerificationSummary.fromResults(
            listOf(createResult(VerificationStatus.PARTIAL), createResult(VerificationStatus.PARTIAL))
        )

        assertEquals(2, summary.total)
        assertEquals(2, summary.partial)
        assertEquals(0, summary.satisfied + summary.notFound + summary.violated + summary.errors)
    }

    @Test
    fun `fromResults counts all not_found`() {
        val summary = VerificationSummary.fromResults(List(4) { createResult(VerificationStatus.NOT_FOUND) })

        assertEquals(4, summary.total)
        assertEquals(4, summary.notFound)
        assertEquals(0, summary.satisfied + summary.partial + summary.violated + summary.errors)
    }

    @Test
    fun `fromResults counts all violated`() {
        val summary = VerificationSummary.fromResults(listOf(createResult(VerificationStatus.VIOLATED)))

        assertEquals(1, summary.total)
        assertEquals(1, summary.violated)
        assertEquals(0, summary.satisfied + summary.partial + summary.notFound + summary.errors)
    }

    @Test
    fun `fromResults counts errors separately from not_found`() {
        val summary = VerificationSummary.fromResults(
            listOf(createResult(VerificationStatus.ERROR), createResult(VerificationStatus.NOT_FOUND))
        )

        assertEquals(1, summary.errors)
        assertEquals(1, summary.notFound)
    }

    @Test
    fun `fromResults total equals sum of all categories`() {
        val statuses = listOf(
            VerificationStatus.SATISFIED, VerificationStatus.SATISFIED,
            VerificationStatus.PARTIAL, VerificationStatus.PARTIAL, VerificationStatus.PARTIAL,
            VerificationStatus.NOT_FOUND,
            VerificationStatus.VIOLATED, VerificationStatus.VIOLATED,
            VerificationStatus.ERROR,
        )

        val summary = VerificationSummary.fromResults(statuses.map(::createResult))

        val sum = summary.satisfied + summary.partial + summary.notFound + summary.violated + summary.errors
        assertEquals(summary.total, sum)
        assertEquals(9, summary.total)
    }

    @Test
    fun `severity orders statuses from best to worst`() {
        val ordered = VerificationStatus.entries.sortedBy { it.severity }
        assertEquals(
            listOf(
                VerificationStatus.SATISFIED, VerificationStatus.SKIPPED, VerificationStatus.PARTIAL,
                VerificationStatus.NOT_FOUND, VerificationStatus.VIOLATED, VerificationStatus.ERROR,
            ),
            ordered,
        )
        assertEquals(listOf(0, 1, 2, 3, 4, 5), ordered.map { it.severity })
    }

    @Test
    fun `only satisfied and skipped are not problems`() {
        assertFalse(VerificationStatus.SATISFIED.isProblem)
        assertFalse(VerificationStatus.SKIPPED.isProblem)
        VerificationStatus.entries.filter { it != VerificationStatus.SATISFIED && it != VerificationStatus.SKIPPED }
            .forEach { assertTrue(it.isProblem) }
    }

    @Test
    fun `skipped results are counted apart from problems`() {
        val summary = VerificationSummary.fromResults(
            listOf(VerificationStatus.SATISFIED, VerificationStatus.SKIPPED, VerificationStatus.SKIPPED, VerificationStatus.PARTIAL, VerificationStatus.ERROR)
                .map(::createResult),
        )
        assertEquals(5, summary.total)
        assertEquals(2, summary.skipped)
        assertEquals(2, summary.problems)
        assertEquals(1, summary.failed)
    }

    private fun createResult(status: VerificationStatus): VerificationResult {
        val contract = Contract(
            path = ContractPath("test.path"),
            description = "Test description",
            category = ContractCategory.MUST_ACHIEVE
        )
        return if (status == VerificationStatus.ERROR) {
            VerificationResult.error(contract, "boom")
        } else {
            VerificationResult(contract = contract, status = status, confidence = Confidence.MEDIUM)
        }
    }
}
