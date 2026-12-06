package ie.stu.arbiter.book

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationStatus.ERROR
import ie.stu.arbiter.model.VerificationStatus.NOT_FOUND
import ie.stu.arbiter.model.VerificationStatus.PARTIAL
import ie.stu.arbiter.model.VerificationStatus.SATISFIED
import ie.stu.arbiter.model.VerificationStatus.SKIPPED
import ie.stu.arbiter.model.VerificationStatus.VIOLATED
import ie.stu.arbiter.testing.TestChapters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The combination rules of decision 1003, one table per placement. */
class BookAggregatorTest {

    private val chapters = (1..5).map { TestChapters.ref("c$it", "Ch$it", it) }

    /** A chapter's share in a scenario: a status, `null` for not checked, or [W] for unwritten. */
    private val W = "unwritten"

    private fun combine(
        placement: Placement,
        shares: List<Any?>,
        category: ContractCategory = ContractCategory.MUST_OCCUR,
        earlier: List<Any?> = emptyList(),
    ): BookResult {
        val contract = Contract(ContractPath("must_occur[0]"), "It happens", category)
        val plan = BookPlanner.plan(BookContractSet(listOf(BookContract(contract, placement)), sources = listOf("b")), chapters)
        val planned = plan.planned.single()
        val path = planned.derivedPath.value
        val assigned = planned.earlier.zip(earlier) + planned.chapters.zip(shares)
        val parts = assigned.associate { (ref, share) ->
            val derived = Contract(planned.derivedPath, contract.description, category)
            val results = when (share) {
                is VerificationStatus -> mapOf(path to VerificationResult(derived, share, Confidence.HIGH, listOf(Evidence("quote", verified = false))))
                W -> mapOf(path to VerificationResult.skipped(derived))
                else -> emptyMap()
            }
            ref.id to BookAggregator.ChapterParts(ref, listOf(derived), results, unwritten = share == W)
        }
        return BookAggregator.combine(plan, parts).single()
    }

    private val all = ChapterSelection("1..5")

    private fun check(expected: VerificationStatus, placement: Placement, vararg shares: Any?, category: ContractCategory = ContractCategory.MUST_OCCUR): BookResult {
        val r = combine(placement, shares.toList(), category)
        assertEquals(expected, r.status, "$placement ${shares.toList()}: ${r.note}")
        return r
    }

    @Test
    fun `each chapter must pass`() {
        val each = Placement.Each(all)
        check(SATISFIED, each, SATISFIED, SATISFIED, SATISFIED, SATISFIED, SATISFIED)
        val r = check(NOT_FOUND, each, SATISFIED, NOT_FOUND, SATISFIED, SATISFIED, SATISFIED)
        assertEquals("not found in 2. Ch2 (1 of 5 chapters)", r.note)
        check(VIOLATED, each, SATISFIED, NOT_FOUND, VIOLATED, SATISFIED, SATISFIED)
        check(PARTIAL, each, SATISFIED, PARTIAL, SATISFIED, SATISFIED, SATISFIED)
        check(ERROR, each, SATISFIED, ERROR, SATISFIED, SATISFIED, SATISFIED)
        val pending = check(SKIPPED, each, SATISFIED, W, SATISFIED, null, SATISFIED)
        assertEquals("3 of 5 chapters checked; 2. Ch2 not written yet; 4. Ch4 not checked in this run", pending.note)
        check(NOT_FOUND, each, NOT_FOUND, W, SATISFIED, null, SATISFIED)
    }

    @Test
    fun `for negative contracts unwritten chapters are left out`() {
        val each = Placement.Each(all)
        check(SATISFIED, each, SATISFIED, W, SATISFIED, W, SATISFIED, category = ContractCategory.MUST_NOT)
        check(VIOLATED, each, SATISFIED, W, VIOLATED, W, SATISFIED, category = ContractCategory.CANON)
        check(SKIPPED, each, W, W, W, W, W, category = ContractCategory.CANON)
        check(SKIPPED, each, SATISFIED, null, SATISFIED, W, SATISFIED, category = ContractCategory.MUST_NOT)
    }

    @Test
    fun `somewhere needs one chapter`() {
        val somewhere = Placement.Somewhere(all)
        val r = check(SATISFIED, somewhere, NOT_FOUND, NOT_FOUND, SATISFIED, NOT_FOUND, SATISFIED)
        assertEquals("in 3. Ch3 and 1 other", r.note)
        check(SKIPPED, somewhere, NOT_FOUND, NOT_FOUND, W, NOT_FOUND, NOT_FOUND)
        check(SKIPPED, somewhere, NOT_FOUND, null, NOT_FOUND, NOT_FOUND, NOT_FOUND)
        check(ERROR, somewhere, NOT_FOUND, ERROR, NOT_FOUND, NOT_FOUND, NOT_FOUND)
        check(PARTIAL, somewhere, NOT_FOUND, PARTIAL, NOT_FOUND, NOT_FOUND, NOT_FOUND)
        assertEquals("in none of the 5 chapters", check(NOT_FOUND, somewhere, NOT_FOUND, NOT_FOUND, NOT_FOUND, VIOLATED, NOT_FOUND).note)
        check(VIOLATED, somewhere, VIOLATED, VIOLATED, VIOLATED, VIOLATED, VIOLATED)
    }

    @Test
    fun `first in is here and not earlier`() {
        val first = Placement.FirstIn(ChapterSelection("4"))
        fun firstIn(target: Any?, vararg earlier: Any?) = combine(first, listOf(target), earlier = earlier.toList())

        assertEquals(SATISFIED, firstIn(SATISFIED, SATISFIED, SATISFIED, SATISFIED).status)
        assertEquals("in 4. Ch4, and not earlier", firstIn(SATISFIED, SATISFIED, SATISFIED, SATISFIED).note)
        val early = firstIn(SATISFIED, SATISFIED, VIOLATED, SATISFIED)
        assertEquals(VIOLATED, early.status)
        assertEquals("already in 2. Ch2", early.note)
        assertEquals(listOf("c2", "c4"), early.parts.map { it.chapter.id })
        assertEquals("already happens here", early.parts[0].note)
        assertEquals(VIOLATED, firstIn(NOT_FOUND, VIOLATED, SATISFIED, SATISFIED).status)
        assertEquals(NOT_FOUND, firstIn(NOT_FOUND, SATISFIED, SATISFIED, SATISFIED).status)
        val maybe = firstIn(SATISFIED, SATISFIED, PARTIAL, SATISFIED)
        assertEquals(PARTIAL, maybe.status)
        assertEquals("possibly already in 2. Ch2", maybe.note)
        assertEquals(SKIPPED, firstIn(W, SATISFIED, W, SATISFIED).status)
        assertEquals(SATISFIED, firstIn(SATISFIED, W, W, W).status)
        assertEquals(ERROR, firstIn(SATISFIED, SATISFIED, ERROR, SATISFIED).status)
    }

    @Test
    fun `at least n chapters`() {
        val atLeast = Placement.AtLeast(3, all)
        check(SATISFIED, atLeast, SATISFIED, NOT_FOUND, SATISFIED, NOT_FOUND, SATISFIED)
        val r = check(NOT_FOUND, atLeast, SATISFIED, NOT_FOUND, NOT_FOUND, NOT_FOUND, SATISFIED)
        assertEquals("in 2 of the 3 chapters needed: 1. Ch1, 5. Ch5", r.note)
        check(SKIPPED, atLeast, SATISFIED, NOT_FOUND, W, NOT_FOUND, SATISFIED)
        check(ERROR, atLeast, SATISFIED, NOT_FOUND, ERROR, NOT_FOUND, SATISFIED)
        check(NOT_FOUND, atLeast, SATISFIED, NOT_FOUND, PARTIAL, NOT_FOUND, PARTIAL)
    }

    @Test
    fun `at most n chapters, and at least one`() {
        val atMost = Placement.AtMost(1, all)
        check(SATISFIED, atMost, NOT_FOUND, NOT_FOUND, SATISFIED, NOT_FOUND, NOT_FOUND)
        val over = check(VIOLATED, atMost, NOT_FOUND, SATISFIED, SATISFIED, NOT_FOUND, NOT_FOUND)
        assertEquals("in 2 chapters, more than 1: 2. Ch2, 3. Ch3", over.note)
        assertEquals(listOf("c2", "c3"), over.parts.filter { it.status == VIOLATED }.map { it.chapter.id })
        check(NOT_FOUND, atMost, NOT_FOUND, NOT_FOUND, NOT_FOUND, NOT_FOUND, NOT_FOUND)
        check(SKIPPED, atMost, NOT_FOUND, W, NOT_FOUND, NOT_FOUND, NOT_FOUND)
        // For a negative contract, it "happens" where the chapter violates it.
        check(VIOLATED, atMost, VIOLATED, VIOLATED, SATISFIED, SATISFIED, SATISFIED, category = ContractCategory.MUST_NOT)
        check(SATISFIED, atMost, VIOLATED, SATISFIED, SATISFIED, SATISFIED, SATISFIED, category = ContractCategory.MUST_NOT)
    }

    @Test
    fun `every n chapters`() {
        val every = Placement.Every(2, all)
        check(SATISFIED, every, SATISFIED, NOT_FOUND, SATISFIED, NOT_FOUND, SATISFIED)
        val gap = check(NOT_FOUND, every, SATISFIED, NOT_FOUND, NOT_FOUND, SATISFIED, SATISFIED)
        assertEquals("absent from 2. Ch2 to 3. Ch3", gap.note)
        assertEquals(listOf("c2", "c3"), gap.parts.filter { it.status == NOT_FOUND }.map { it.chapter.id })
        // Unwritten chapters are left out of the runs, so a gap can span them.
        check(NOT_FOUND, every, SATISFIED, NOT_FOUND, W, NOT_FOUND, SATISFIED)
        check(SATISFIED, every, SATISFIED, NOT_FOUND, W, SATISFIED, SATISFIED)
        // A partial mention counts as present.
        check(SATISFIED, every, SATISFIED, NOT_FOUND, PARTIAL, NOT_FOUND, SATISFIED)
        // A gap that depends on an unchecked or failed chapter.
        check(SKIPPED, every, SATISFIED, NOT_FOUND, null, SATISFIED, SATISFIED)
        check(ERROR, every, SATISFIED, NOT_FOUND, ERROR, SATISFIED, SATISFIED)
        check(SKIPPED, every, W, W, W, W, W)
    }

    @Test
    fun `a placement that selects nothing is skipped with a reason`() {
        val r = combine(Placement.Each(ChapterSelection("12")), emptyList())
        assertEquals(SKIPPED, r.status)
        assertTrue("selects no chapter" in r.note!!)
    }

    @Test
    fun `continuity combines the carried facts of every chapter`() {
        val plan = BookPlanner.plan(BookContractSet(continuity = true, sources = listOf("b")), chapters)
        val state = listOf(Contract(ContractPath("state_after[0]"), "Ilse is on the north shore", ContractCategory.STATE_AFTER))
        fun parts(vararg statuses: Any?) = chapters.drop(1).zip(statuses.toList()).associate { (ref, s) ->
            val derived = plan.derived(ref, state)
            val results = when (s) {
                is VerificationStatus -> derived.associate { it.path.value to VerificationResult(it, s, Confidence.HIGH) }
                W -> derived.associate { it.path.value to VerificationResult.skipped(it) }
                else -> emptyMap()
            }
            ref.id to BookAggregator.ChapterParts(ref, derived, results, s == W)
        }
        val ok = BookAggregator.combine(plan, parts(SATISFIED, SATISFIED, W, SATISFIED)).single()
        assertEquals(SATISFIED, ok.status)
        assertEquals("3 facts carried into the next chapter", ok.note)
        assertEquals(BookAggregator.CONTINUITY_PATH, ok.path)

        val broken = BookAggregator.combine(plan, parts(SATISFIED, VIOLATED, SATISFIED, SATISFIED)).single()
        assertEquals(VIOLATED, broken.status)
        assertEquals("1 fact of 4 not kept, in 3. Ch3", broken.note)
        assertEquals("At the end of Ch2: Ilse is on the north shore", broken.parts.single { it.status == VIOLATED }.note)
    }

    @Test
    fun `a subset run lists only the book contracts that involve its chapters`() {
        val a = BookContract(Contract(ContractPath("must_occur[0]"), "A", ContractCategory.MUST_OCCUR), Placement.Each(ChapterSelection("1")))
        val b = BookContract(Contract(ContractPath("must_occur[1]"), "B", ContractCategory.MUST_OCCUR), Placement.FirstIn(ChapterSelection("4")))
        val plan = BookPlanner.plan(BookContractSet(listOf(a, b), sources = listOf("b")), chapters)
        assertEquals(listOf("must_occur[0]", "must_occur[1]"), BookAggregator.combine(plan, emptyMap(), setOf("c1")).map { it.path })
        assertEquals(listOf("must_occur[1]"), BookAggregator.combine(plan, emptyMap(), setOf("c2")).map { it.path })
        assertEquals(emptyList(), BookAggregator.combine(plan, emptyMap(), setOf("c5")).map { it.path })
    }
}
