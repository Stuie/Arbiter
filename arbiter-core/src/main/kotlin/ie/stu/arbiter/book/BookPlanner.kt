package ie.stu.arbiter.book

import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.verifier.Polarity

/**
 * Turns book contracts into **derived contracts** that ride in each chapter's own batches (decision 1006). Pure.
 *
 * - A book contract becomes `book.<path>` in every chapter its placement selects, with the same category and text.
 * - `first in X` also puts a negative twin (`must_not`, "this happens") in every chapter before X, so a reveal that
 *   comes too early is found. Negative contracts have no twin.
 * - With `continuity: state_after` (decision 1008), each chapter's `state_after` items become `continuity.<path>`
 *   canon facts in the next chapter in reading order.
 *
 * Derived paths cannot clash with a chapter's own: no category is called `book` or `continuity`. `across`
 * comparisons are not planned here: they are checked in steps (decision 1011).
 */
object BookPlanner {

    /** The prefix of a derived book contract's path. */
    const val BOOK_PREFIX: String = "book."

    /** The prefix of a derived continuity contract's path. */
    const val CONTINUITY_PREFIX: String = "continuity."

    /** True for a path made by the planner. */
    fun isDerived(path: ContractPath): Boolean =
        path.value.startsWith(BOOK_PREFIX) || path.value.startsWith(CONTINUITY_PREFIX)

    /**
     * A book contract with the chapters it concerns, resolved against the current chapter list.
     *
     * @property chapters the chapters it is checked in (for `first in`, the one chapter).
     * @property earlier for `first in`, the chapters before it, where the twin is checked; else empty.
     */
    data class Planned(val book: BookContract, val chapters: List<ChapterRef>, val earlier: List<ChapterRef> = emptyList()) {
        /** The path of its derived contracts. */
        val derivedPath: ContractPath get() = ContractPath(BOOK_PREFIX + book.contract.path.value)

        /** Every chapter it involves. */
        val involved: List<ChapterRef> get() = earlier + chapters
    }

    /**
     * The plan for one run: every book contract with its chapters, over [chapters] in reading order.
     *
     * @property continuity whether `state_after` carries into the next chapter.
     */
    class BookPlan internal constructor(
        val planned: List<Planned>,
        val chapters: List<ChapterRef>,
        val continuity: Boolean,
    ) {
        private val index = chapters.withIndex().associate { (i, c) -> c.id to i }

        /** True when the plan adds nothing to any chapter. */
        val isEmpty: Boolean get() = planned.all { it.involved.isEmpty() } && !continuity

        /** The chapter before [chapter] in reading order, or null. */
        fun previous(chapter: ChapterRef): ChapterRef? = index[chapter.id]?.takeIf { it > 0 }?.let { chapters[it - 1] }

        /**
         * The derived contracts for [chapter]: book contracts that select it, `first in` twins, and, with
         * continuity, [previousStateAfter] (the previous chapter's `state_after` contracts) as canon facts.
         */
        fun derived(chapter: ChapterRef, previousStateAfter: List<Contract> = emptyList()): List<Contract> {
            val out = ArrayList<Contract>()
            for (p in planned) {
                val c = p.book.contract
                when {
                    p.chapters.any { it.id == chapter.id } ->
                        out += Contract(p.derivedPath, c.description, c.category, ContractScope.Chapter, c.origin)
                    p.earlier.any { it.id == chapter.id } ->
                        out += Contract(p.derivedPath, c.description, ContractCategory.MUST_NOT, ContractScope.Chapter, c.origin)
                }
            }
            val previous = previous(chapter)
            if (continuity && previous != null) out += continuity(previous, previousStateAfter)
            return out
        }
    }

    /** The plan of [book] over [chapters] (in reading order). */
    fun plan(book: BookContractSet, chapters: List<ChapterRef>): BookPlan {
        val groups = book.groupMap
        // Across comparisons are checked in steps (decision 1011), not in each chapter's batches.
        val planned = book.contracts.filter { it.contract.category != ContractCategory.ACROSS }.map { bc ->
            val selected = bc.placement.selection.resolve(chapters, groups).chapters
            val placement = bc.placement
            if (placement is Placement.FirstIn && selected.isNotEmpty()) {
                val target = selected.first()
                val earlier = if (Polarity.of(bc.contract.category) == Polarity.NEGATIVE) {
                    emptyList()
                } else {
                    chapters.takeWhile { it.id != target.id }
                }
                Planned(bc, listOf(target), earlier)
            } else {
                Planned(bc, selected)
            }
        }
        return BookPlan(planned, chapters, book.continuity)
    }

    /**
     * [stateAfter] (the `state_after` contracts of [previous]) as canon facts for the next chapter:
     * `continuity.state_after.ilse.location`, "At the end of The Ferry, ilse location: On the north shore".
     */
    fun continuity(previous: ChapterRef, stateAfter: List<Contract>): List<Contract> =
        stateAfter.filter { it.category == ContractCategory.STATE_AFTER && it.scope == ContractScope.Chapter }.map { c ->
            val subject = c.path.segments.drop(1)
                .map { it.replace(Regex("\\[\\d+]"), "") }
                .filter { it.isNotEmpty() }
                .joinToString(" ") { it.replace('_', ' ') }
            val heading = "At the end of ${previous.displayName}" + if (subject.isEmpty()) "" else ", $subject"
            Contract(ContractPath(CONTINUITY_PREFIX + c.path.value), "$heading: ${c.description}", ContractCategory.CANON, ContractScope.Chapter, c.origin)
        }
}
