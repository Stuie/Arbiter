package ie.stu.arbiter.book

import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.verifier.Polarity

/**
 * Combines each book contract's per-chapter results into one [BookResult] (decisions 1003 and 1006). Pure.
 *
 * A chapter's share is its result for the derived contract, or nothing when the chapter was not checked in this
 * run and has no usable cached result. A share of an unwritten chapter is SKIPPED. Unwritten and unchecked shares
 * are **pending**: when the outcome depends on them, the combined result is SKIPPED ("may still happen"), or ERROR
 * when it depends on a chapter whose check failed. For negative contracts (`must_not`, `canon`), unwritten
 * chapters cannot break anything and are left out.
 */
object BookAggregator {

    /**
     * What one chapter contributed to the book in a run.
     *
     * @property chapter the chapter.
     * @property derived the derived contracts planned for it.
     * @property results its results for them, by path; a missing path was not checked.
     * @property unwritten true when the chapter has no text yet.
     */
    data class ChapterParts(
        val chapter: ChapterRef,
        val derived: List<Contract>,
        val results: Map<String, VerificationResult>,
        val unwritten: Boolean,
    )

    /** The note of a part that was not checked in this run. */
    const val NOT_CHECKED: String = "not checked in this run"

    /** The note of a part whose chapter has no text yet. */
    const val NOT_WRITTEN: String = "not written yet"

    /** The path of the continuity result. */
    const val CONTINUITY_PATH: String = "continuity"

    /**
     * The results of [plan]'s book contracts, then continuity, over [parts] (by chapter id). With [involving], only
     * the book contracts that involve one of those chapters (a subset run); continuity is then limited to them too.
     */
    fun combine(plan: BookPlanner.BookPlan, parts: Map<String, ChapterParts>, involving: Set<String>? = null): List<BookResult> {
        val out = ArrayList<BookResult>()
        for (p in plan.planned) {
            if (involving != null && p.involved.none { it.id in involving }) continue
            out += combine(p, parts)
        }
        if (plan.continuity) continuity(plan, parts, involving)?.let { out += it }
        return out
    }

    /** One share: the chapter and its result, or why there is none. */
    private class Share(val chapter: ChapterRef, val result: VerificationResult?, val unwritten: Boolean) {
        val status: VerificationStatus? = result?.status ?: if (unwritten) VerificationStatus.SKIPPED else null
        val pending: Boolean get() = status == null || status == VerificationStatus.SKIPPED
        val error: Boolean get() = status == VerificationStatus.ERROR
        val problem: Boolean get() = status != null && (status.isProblem || status == VerificationStatus.ERROR)

        fun part(as_: VerificationStatus? = null, note: String? = null): BookPart = BookPart(
            chapter,
            as_ ?: status ?: VerificationStatus.SKIPPED,
            note ?: when {
                result == null && unwritten -> NOT_WRITTEN
                result == null -> NOT_CHECKED
                result.status == VerificationStatus.SKIPPED -> NOT_WRITTEN
                else -> result.note?.takeIf { it.isNotBlank() }
            },
            result,
        )
    }

    private fun shares(chapters: List<ChapterRef>, path: String, parts: Map<String, ChapterParts>): List<Share> =
        chapters.map { c ->
            val p = parts[c.id]
            Share(c, p?.results?.get(path), p?.unwritten == true)
        }

    private fun combine(p: BookPlanner.Planned, parts: Map<String, ChapterParts>): BookResult {
        val contract = p.book.contract
        val path = p.derivedPath.value
        val shares = shares(p.chapters, path, parts)
        val negative = Polarity.of(contract.category) == Polarity.NEGATIVE
        val (status, note, partList) = when (val placement = p.book.placement) {
            is Placement.Each -> each(shares, negative)
            is Placement.Somewhere -> somewhere(shares)
            is Placement.FirstIn -> firstIn(shares.firstOrNull(), shares(p.earlier, path, parts))
            is Placement.AtLeast -> atLeast(shares, placement.count)
            is Placement.AtMost -> atMost(shares, placement.count, negative)
            is Placement.Every -> every(shares, placement.count)
        }
        return BookResult(
            path = contract.path.value,
            description = contract.description,
            status = status,
            note = note,
            placement = p.book.placement.describe(),
            parts = partList,
            origin = contract.origin,
            category = contract.category,
        )
    }

    private data class Outcome(val status: VerificationStatus, val note: String?, val parts: List<BookPart>)

    private val NO_CHAPTER = Outcome(VerificationStatus.SKIPPED, "selects no chapter, so it is not checked", emptyList())

    /** Every chapter must pass: the worst share; pending shares make it SKIPPED when nothing has failed. */
    private fun each(all: List<Share>, negative: Boolean): Outcome {
        if (all.isEmpty()) return NO_CHAPTER
        val shares = if (negative) all.filter { !(it.unwritten || it.status == VerificationStatus.SKIPPED) } else all
        if (shares.isEmpty()) return Outcome(VerificationStatus.SKIPPED, "no chapter written yet", all.map { it.part() })
        val problems = shares.filter { it.problem }
        val pending = shares.filter { it.pending }
        val parts = shares.map { it.part() }
        return when {
            problems.isNotEmpty() -> {
                val worst = problems.maxOf { it.status!!.severity }
                val status = VerificationStatus.entries.first { it.severity == worst }
                val note = if (shares.size == 1) {
                    "${word(status)} in ${chapters(problems)}"
                } else {
                    "${word(status)} in ${chapters(problems)} (${problems.size} of ${shares.size} chapters)"
                }
                Outcome(status, note, parts)
            }
            pending.isNotEmpty() -> Outcome(
                VerificationStatus.SKIPPED,
                "${shares.size - pending.size} of ${count(shares.size, "chapter")} checked; ${pendingNote(pending)}",
                parts,
            )
            else -> Outcome(VerificationStatus.SATISFIED, if (shares.size == 1) "in ${chapters(shares)}" else count(shares.size, "chapter"), parts)
        }
    }

    /** At least one chapter must pass: the best share, naming the chapter. */
    private fun somewhere(shares: List<Share>): Outcome {
        if (shares.isEmpty()) return NO_CHAPTER
        val parts = shares.map { it.part() }
        val satisfied = shares.filter { it.status == VerificationStatus.SATISFIED }
        val pending = shares.filter { it.pending }
        val errors = shares.filter { it.error }
        val partial = shares.filter { it.status == VerificationStatus.PARTIAL }
        return when {
            satisfied.isNotEmpty() -> Outcome(
                VerificationStatus.SATISFIED,
                "in ${chapters(satisfied.take(1))}" + if (satisfied.size > 1) " and ${count(satisfied.size - 1, "other")}" else "",
                parts,
            )
            pending.isNotEmpty() -> Outcome(VerificationStatus.SKIPPED, "not found yet; ${pendingNote(pending)}", parts)
            errors.isNotEmpty() -> Outcome(VerificationStatus.ERROR, "not found, but ${chapters(errors)} could not be checked", parts)
            partial.isNotEmpty() -> Outcome(VerificationStatus.PARTIAL, "only partly, in ${chapters(partial)}", parts)
            shares.all { it.status == VerificationStatus.VIOLATED } -> Outcome(VerificationStatus.VIOLATED, "contradicted in every chapter", parts)
            else -> Outcome(
                VerificationStatus.NOT_FOUND,
                if (shares.size == 1) "not in ${chapters(shares)}" else "in none of the ${shares.size} chapters",
                parts,
            )
        }
    }

    /**
     * Here and not earlier: VIOLATED when an earlier chapter's twin finds it (naming where), PARTIAL when one
     * arguably does; otherwise the result in the chapter itself.
     */
    private fun firstIn(target: Share?, earlier: List<Share>): Outcome {
        if (target == null) return NO_CHAPTER
        val already = earlier.filter { it.status == VerificationStatus.VIOLATED }
        val maybe = earlier.filter { it.status == VerificationStatus.PARTIAL }
        val failed = earlier.filter { it.error }
        val parts = earlier.filter { it.problem }.map { it.part(note = if (it.status == VerificationStatus.VIOLATED) "already happens here" else null) } +
            target.part()
        if (already.isNotEmpty()) return Outcome(VerificationStatus.VIOLATED, "already in ${chapters(already)}", parts)
        val candidates = listOfNotNull(
            target.status ?: VerificationStatus.SKIPPED,
            VerificationStatus.PARTIAL.takeIf { maybe.isNotEmpty() },
            VerificationStatus.ERROR.takeIf { failed.isNotEmpty() },
        )
        val status = candidates.maxBy { it.severity }
        val where = chapters(listOf(target))
        val note = when (status) {
            VerificationStatus.SATISFIED -> "in $where, and not earlier"
            VerificationStatus.SKIPPED -> if (target.pending) "$where: ${if (target.unwritten || target.status == VerificationStatus.SKIPPED) NOT_WRITTEN else NOT_CHECKED}" else null
            VerificationStatus.PARTIAL -> if (maybe.isNotEmpty() && target.status != VerificationStatus.PARTIAL) "possibly already in ${chapters(maybe)}" else "only partly, in $where"
            VerificationStatus.ERROR -> if (failed.isNotEmpty()) "${chapters(failed)} could not be checked" else "$where could not be checked"
            else -> "${word(status)} in $where"
        }
        return Outcome(status, note, parts)
    }

    /** At least [n] chapters pass. */
    private fun atLeast(shares: List<Share>, n: Int): Outcome {
        if (shares.isEmpty()) return NO_CHAPTER
        val parts = shares.map { it.part() }
        val passing = shares.filter { it.status == VerificationStatus.SATISFIED }
        val pending = shares.filter { it.pending }
        val errors = shares.filter { it.error }
        val where = if (passing.isEmpty()) "" else ": ${chapters(passing)}"
        return when {
            passing.size >= n -> Outcome(VerificationStatus.SATISFIED, "in ${count(passing.size, "chapter")}$where", parts)
            passing.size + pending.size >= n -> Outcome(VerificationStatus.SKIPPED, "in ${passing.size} of the $n needed so far$where; ${pendingNote(pending)}", parts)
            passing.size + pending.size + errors.size >= n -> Outcome(VerificationStatus.ERROR, "in ${passing.size} of the $n needed$where; ${chapters(errors)} could not be checked", parts)
            else -> Outcome(VerificationStatus.NOT_FOUND, "in ${passing.size} of the $n chapters needed$where", parts)
        }
    }

    /**
     * In at least one and at most [n] chapters. It "happens" in a chapter that satisfies a positive contract, or
     * violates a negative one.
     */
    private fun atMost(shares: List<Share>, n: Int, negative: Boolean): Outcome {
        if (shares.isEmpty()) return NO_CHAPTER
        val happens = shares.filter { if (negative) it.status == VerificationStatus.VIOLATED else it.status == VerificationStatus.SATISFIED }
        val pending = shares.filter { it.pending }
        val errors = shares.filter { it.error }
        if (happens.size > n) {
            val parts = shares.map { s -> if (s in happens) s.part(VerificationStatus.VIOLATED, "happens here") else s.part() }
            return Outcome(VerificationStatus.VIOLATED, "in ${count(happens.size, "chapter")}, more than $n: ${chapters(happens)}", parts)
        }
        val parts = shares.map { it.part() }
        return when {
            happens.isNotEmpty() -> Outcome(
                VerificationStatus.SATISFIED,
                "in ${chapters(happens)}" + if (pending.isNotEmpty()) " so far" else "",
                parts,
            )
            pending.isNotEmpty() -> Outcome(VerificationStatus.SKIPPED, "not found yet; ${pendingNote(pending)}", parts)
            errors.isNotEmpty() -> Outcome(VerificationStatus.ERROR, "not found, but ${chapters(errors)} could not be checked", parts)
            else -> Outcome(VerificationStatus.NOT_FOUND, if (shares.size == 1) "not in ${chapters(shares)}" else "in none of the ${shares.size} chapters", parts)
        }
    }

    /**
     * No run of [n] written chapters goes without it. Unwritten chapters are left out of the runs; a chapter not
     * checked or whose check failed could close a gap, so a gap that depends on one is SKIPPED or ERROR.
     */
    private fun every(all: List<Share>, n: Int): Outcome {
        if (all.isEmpty()) return NO_CHAPTER
        val written = all.filter { !(it.unwritten || it.status == VerificationStatus.SKIPPED) }
        val parts = all.map { it.part() }
        if (written.isEmpty()) return Outcome(VerificationStatus.SKIPPED, "no chapter written yet", parts)
        fun present(s: Share) = s.status == VerificationStatus.SATISFIED || s.status == VerificationStatus.PARTIAL
        fun absent(s: Share) = s.status == VerificationStatus.NOT_FOUND || s.status == VerificationStatus.VIOLATED

        val sure = gaps(written, n) { absent(it) }
        if (sure.isNotEmpty()) {
            val inGap = sure.flatten().toSet()
            val marked = all.map { s -> if (s in inGap) s.part(VerificationStatus.NOT_FOUND) else s.part() }
            val note = sure.joinToString("; ") { gap -> "absent from ${range(gap)}" }
            return Outcome(VerificationStatus.NOT_FOUND, note, marked)
        }
        val possible = gaps(written, n) { !present(it) }
        if (possible.isNotEmpty()) {
            val unknown = possible.flatten().filter { !absent(it) }
            val status = if (unknown.any { it.error }) VerificationStatus.ERROR else VerificationStatus.SKIPPED
            val why = if (status == VerificationStatus.ERROR) "could not be checked" else NOT_CHECKED
            return Outcome(status, "possibly absent from ${range(possible.first())}; ${chapters(unknown)} $why", parts)
        }
        val inChapters = written.count { present(it) }
        return Outcome(VerificationStatus.SATISFIED, "in $inChapters of ${count(written.size, "written chapter")}", parts)
    }

    /** The runs of at least [n] consecutive shares for which [gap] holds. */
    private fun gaps(shares: List<Share>, n: Int, gap: (Share) -> Boolean): List<List<Share>> {
        val out = ArrayList<List<Share>>()
        var run = ArrayList<Share>()
        for (s in shares + listOf(null)) {
            if (s != null && gap(s)) {
                run += s
            } else {
                if (run.size >= n) out += run
                run = ArrayList()
            }
        }
        return out
    }

    /** Continuity: every carried fact must hold in the next chapter (decision 1008). Null when nothing is carried. */
    private fun continuity(plan: BookPlanner.BookPlan, parts: Map<String, ChapterParts>, involving: Set<String>?): BookResult? {
        val shares = ArrayList<Pair<Share, Contract>>()
        for (chapter in plan.chapters) {
            if (involving != null && chapter.id !in involving) continue
            val p = parts[chapter.id] ?: continue
            for (c in p.derived) {
                if (!c.path.value.startsWith(BookPlanner.CONTINUITY_PREFIX)) continue
                shares += Share(chapter, p.results[c.path.value], p.unwritten) to c
            }
        }
        if (shares.isEmpty()) return null
        val written = shares.filter { (s, _) -> !(s.unwritten || s.status == VerificationStatus.SKIPPED) }
        val parts = shares.map { (s, c) -> s.part(note = c.description) }
        val problems = written.filter { it.first.problem }
        val pending = written.filter { it.first.pending }
        val (status, note) = when {
            written.isEmpty() -> VerificationStatus.SKIPPED to "no chapter after another is written yet"
            problems.isNotEmpty() -> {
                val worst = problems.maxOf { it.first.status!!.severity }
                VerificationStatus.entries.first { it.severity == worst } to
                    "${count(problems.size, "fact")} of ${written.size} not kept, in ${chapters(problems.map { it.first }.distinctBy { it.chapter.id })}"
            }
            pending.isNotEmpty() -> VerificationStatus.SKIPPED to "${written.size - pending.size} of ${count(written.size, "fact")} checked; ${pendingNote(pending.map { it.first })}"
            else -> VerificationStatus.SATISFIED to "${count(written.size, "fact")} carried into the next chapter"
        }
        return BookResult(
            path = CONTINUITY_PATH,
            description = "Continuity: each chapter's state after holds in the next",
            status = status,
            note = note,
            parts = parts,
            category = ContractCategory.CANON,
        )
    }

    // ------------------------------------------------------------------ wording

    private fun word(status: VerificationStatus): String = when (status) {
        VerificationStatus.SATISFIED -> "passed"
        VerificationStatus.PARTIAL -> "only partly"
        VerificationStatus.NOT_FOUND -> "not found"
        VerificationStatus.VIOLATED -> "violated"
        VerificationStatus.ERROR -> "could not be checked"
        VerificationStatus.SKIPPED -> "skipped"
    }

    private fun pendingNote(pending: List<Share>): String {
        val unwritten = pending.filter { it.unwritten || it.status == VerificationStatus.SKIPPED }
        val unchecked = pending.filter { it !in unwritten }
        return listOfNotNull(
            unwritten.takeIf { it.isNotEmpty() }?.let { "${chapters(it)} $NOT_WRITTEN" },
            unchecked.takeIf { it.isNotEmpty() }?.let { "${chapters(it)} $NOT_CHECKED" },
        ).joinToString("; ")
    }

    private const val LISTED = 4

    /** `2. The Ferry, 4. The Lost Pages and 3 more`. */
    private fun chapters(shares: List<Share>): String {
        val names = shares.map { "${it.chapter.order}. ${it.chapter.displayName}" }
        return if (names.size <= LISTED) names.joinToString(", ") else names.take(LISTED).joinToString(", ") + " and ${names.size - LISTED} more"
    }

    /** `11. Salt Works to 14. The Lost Pages`, or one chapter. */
    private fun range(run: List<Share>): String =
        if (run.size == 1) chapters(run) else "${chapters(run.take(1))} to ${chapters(run.takeLast(1))}"

    private fun count(n: Int, noun: String): String = "${CountRange.format(n)} ${if (n == 1) noun else noun + "s"}"
}
