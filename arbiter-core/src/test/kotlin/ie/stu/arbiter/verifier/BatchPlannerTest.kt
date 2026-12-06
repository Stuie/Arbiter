package ie.stu.arbiter.verifier

import ie.stu.arbiter.llm.ReasoningEffort
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.testing.TestContracts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BatchPlannerTest {

    private fun plan(contracts: List<Contract>, options: VerifyOptions = VerifyOptions()) =
        BatchPlanner.plan(contracts, options) { it.category }

    private fun paths(batch: Batch<Contract>) = batch.items.map { it.path.value }

    @Test
    fun `tiers follow decision 0004`() {
        val expected = mapOf(
            ContractCategory.MUST_ESTABLISH to ReasoningEffort.LOW,
            ContractCategory.MUST_OCCUR to ReasoningEffort.LOW,
            ContractCategory.STATE_AFTER to ReasoningEffort.LOW,
            ContractCategory.OUTLINE to ReasoningEffort.LOW,
            ContractCategory.MUST_ACHIEVE to ReasoningEffort.MEDIUM,
            ContractCategory.MUST_NOT to ReasoningEffort.MEDIUM,
            ContractCategory.CANON to ReasoningEffort.MEDIUM,
            ContractCategory.ACROSS to ReasoningEffort.MEDIUM,
        )
        assertEquals(expected, ContractCategory.entries.associateWith { ReasoningTiers.tierOf(it) })
    }

    @Test
    fun `batched groups by tier, cheapest first, keeping contract order inside`() {
        val contracts = listOf(
            TestContracts.contract("must_not[0]"),
            TestContracts.contract("must_occur[0]"),
            TestContracts.contract("must_achieve[0]"),
            TestContracts.contract("state_after.renick.location"),
            TestContracts.contract("outline.chapter"),
        )
        val batches = plan(contracts)

        assertEquals(listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM), batches.map { it.effort })
        assertEquals(listOf("must_occur[0]", "state_after.renick.location", "outline.chapter"), paths(batches[0]))
        assertEquals(listOf("must_not[0]", "must_achieve[0]"), paths(batches[1]))
    }

    @Test
    fun `groups are split into even calls of at most maxBatchSize`() {
        val contracts = (0 until 13).map { TestContracts.contract("must_occur[$it]") }

        assertEquals(listOf(7, 6), plan(contracts).map { it.items.size })
        assertEquals(listOf(5, 4, 4), plan(contracts, VerifyOptions(maxBatchSize = 5)).map { it.items.size })
        assertEquals(contracts, plan(contracts, VerifyOptions(maxBatchSize = 5)).flatMap { it.items })
        assertEquals(listOf(12), plan(contracts.take(12)).map { it.items.size })
    }

    @Test
    fun `single strategy makes one call per contract in order`() {
        val contracts = listOf(TestContracts.contract("must_not[0]"), TestContracts.contract("must_occur[0]"))
        val batches = plan(contracts, VerifyOptions(strategy = VerificationStrategy.SINGLE))

        assertEquals(listOf(listOf("must_not[0]"), listOf("must_occur[0]")), batches.map(::paths))
        assertEquals(listOf(ReasoningEffort.MEDIUM, ReasoningEffort.LOW), batches.map { it.effort })
    }

    @Test
    fun `a fixed reasoning effort or reasoning off puts everything in one tier`() {
        val contracts = listOf(TestContracts.contract("must_not[0]"), TestContracts.contract("must_occur[0]"))

        val high = plan(contracts, VerifyOptions(reasoning = ReasoningEffort.HIGH))
        assertEquals(listOf(ReasoningEffort.HIGH), high.map { it.effort })
        assertEquals(2, high.single().items.size)

        val off = plan(contracts, VerifyOptions(reasoning = ReasoningEffort.HIGH, reasoningOff = true))
        assertEquals(listOf<ReasoningEffort?>(null), off.map { it.effort })
    }

    @Test
    fun `nothing to plan`() {
        assertTrue(plan(emptyList()).isEmpty())
    }

    @Test
    fun `output budget grows with contracts and effort and doubles on retry`() {
        val low1 = OutputBudget.forCall(1, ReasoningEffort.LOW)
        val low12 = OutputBudget.forCall(12, ReasoningEffort.LOW)
        val medium12 = OutputBudget.forCall(12, ReasoningEffort.MEDIUM)
        assertTrue(low1 < low12 && low12 < medium12)
        assertTrue(medium12 < OutputBudget.forCall(12, ReasoningEffort.HIGH))
        assertEquals(OutputBudget.forCall(3, ReasoningEffort.MEDIUM), OutputBudget.forCall(3, null))
        assertEquals(2 * low1, OutputBudget.forRetry(low1))
    }
}
