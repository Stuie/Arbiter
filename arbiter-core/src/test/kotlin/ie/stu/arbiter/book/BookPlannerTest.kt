package ie.stu.arbiter.book

import ie.stu.arbiter.ingest.ChapterKind
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.testing.TestChapters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BookPlannerTest {

    private val chapters = listOf(
        TestChapters.ref("pro", "Prologue", 1, ChapterKind.PROLOGUE),
        TestChapters.ref("ferry", "The Ferry", 2),
        TestChapters.ref("salt", "Salt Works", 3),
        TestChapters.ref("reck", "The Reckoning", 4),
    )

    private fun contract(path: String, text: String, category: ContractCategory = ContractCategory.MUST_OCCUR) =
        Contract(ContractPath(path), text, category)

    private fun book(vararg contracts: BookContract, continuity: Boolean = false) =
        BookContractSet(contracts.toList(), continuity = continuity, sources = listOf("contracts/book.md"))

    private fun derived(plan: BookPlanner.BookPlan, id: String, stateAfter: List<Contract> = emptyList()) =
        plan.derived(chapters.single { it.id == id }, stateAfter)

    @Test
    fun `a book contract becomes a book-prefixed contract in each chapter it selects`() {
        val plan = BookPlanner.plan(
            book(
                BookContract(contract("must_occur[0]", "Ilse mentions the debt"), Placement.Each(ChapterSelection("2 and 4"))),
                BookContract(contract("must_not[0]", "A mobile phone", ContractCategory.MUST_NOT), Placement.EVERYWHERE),
            ),
            chapters,
        )
        val ferry = derived(plan, "ferry")
        assertEquals(listOf("book.must_occur[0]", "book.must_not[0]"), ferry.map { it.path.value })
        assertEquals(ContractCategory.MUST_OCCUR, ferry[0].category)
        assertEquals("Ilse mentions the debt", ferry[0].description)
        assertEquals(listOf("book.must_not[0]"), derived(plan, "salt").map { it.path.value })
        assertTrue(ferry.all { BookPlanner.isDerived(it.path) })
        assertFalse(BookPlanner.isDerived(ContractPath("must_occur[0]")))
    }

    @Test
    fun `first in puts a negative twin in every earlier chapter, but only for positive contracts`() {
        val plan = BookPlanner.plan(
            book(
                BookContract(contract("must_occur[0]", "The forger is named"), Placement.FirstIn(ChapterSelection("The Reckoning"))),
                BookContract(contract("canon[0]", "Orrin is dead", ContractCategory.CANON), Placement.FirstIn(ChapterSelection("3"))),
            ),
            chapters,
        )
        val twin = derived(plan, "pro").single()
        assertEquals("book.must_occur[0]", twin.path.value)
        assertEquals(ContractCategory.MUST_NOT, twin.category)
        assertEquals("The forger is named", twin.description)
        assertEquals(ContractCategory.MUST_OCCUR, derived(plan, "reck").single().category)
        assertEquals(listOf(ContractCategory.MUST_NOT, ContractCategory.CANON), derived(plan, "salt").map { it.category })
        assertEquals(listOf("pro", "ferry", "salt"), plan.planned[0].earlier.map { it.id })
        assertEquals(emptyList(), plan.planned[1].earlier)
    }

    @Test
    fun `continuity carries the previous chapter's state after as canon facts`() {
        val plan = BookPlanner.plan(book(continuity = true), chapters)
        val stateAfter = listOf(
            contract("state_after.ilse.location", "On the north shore", ContractCategory.STATE_AFTER),
            contract("state_after[1]", "Orrin owes Ilse a favour", ContractCategory.STATE_AFTER),
            contract("must_occur[0]", "Not carried"),
        )
        val carried = derived(plan, "salt", stateAfter)
        assertEquals(listOf("continuity.state_after.ilse.location", "continuity.state_after[1]"), carried.map { it.path.value })
        assertEquals("At the end of The Ferry, ilse location: On the north shore", carried[0].description)
        assertEquals("At the end of The Ferry: Orrin owes Ilse a favour", carried[1].description)
        assertTrue(carried.all { it.category == ContractCategory.CANON })
        // The first chapter has no previous chapter.
        assertEquals(emptyList(), derived(plan, "pro", stateAfter))
        assertFalse(plan.isEmpty)
    }

    @Test
    fun `a placement that selects nothing adds nothing`() {
        val plan = BookPlanner.plan(book(BookContract(contract("must_occur[0]", "x"), Placement.Each(ChapterSelection("12")))), chapters)
        assertTrue(plan.isEmpty)
        assertTrue(chapters.all { plan.derived(it).isEmpty() })
    }
}
