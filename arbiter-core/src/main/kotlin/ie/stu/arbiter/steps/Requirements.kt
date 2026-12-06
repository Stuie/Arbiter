package ie.stu.arbiter.steps

import ie.stu.arbiter.book.BookContract
import ie.stu.arbiter.book.BookPlanner
import ie.stu.arbiter.book.ChapterSelection
import ie.stu.arbiter.book.Placement
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory

/** Builds [Requirement]s from contracts with `see` (decision 1010) and from `across` comparisons (decision 1011). */
object Requirements {

    /** At most this many chapters may be referred to by one contract; each adds notes to the second round. */
    const val MAX_REFERENCES: Int = 3

    /**
     * A built requirement, or why there is none.
     *
     * @property problem why the contract cannot be compared (it becomes an ERROR result); null when [requirement] is set.
     * @property warnings things the author should know: references left out, numbers that may have drifted.
     */
    data class Built(val requirement: Requirement?, val problem: String? = null, val warnings: List<String> = emptyList())

    /** True for a chapter contract checked by comparison: one with `see`. */
    fun isCompared(contract: Contract): Boolean = contract.comparison?.see != null && contract.category != ContractCategory.ACROSS

    /**
     * The requirement of [contract] (a contract of [owner] with `see`): its referred chapters are the sources, and
     * [owner] is the only other chapter in scope.
     */
    fun see(contract: Contract, owner: ChapterRef, chapters: List<ChapterRef>, groups: Map<String, ChapterSelection>): Built {
        val see = contract.comparison?.see ?: return Built(null, "It has no 'see'.")
        val resolution = ChapterSelection(see).resolve(chapters, groups)
        val warnings = resolution.problems.map { "${contract.path}: 'see $see': ${it.message}" }.toMutableList()
        val others = resolution.chapters.filter { it.id != owner.id }
        if (others.isEmpty()) {
            val why = if (resolution.chapters.isNotEmpty()) "'see $see' names only this chapter itself" else "'see $see' matches no chapter"
            return Built(null, "Not compared: $why.", warnings)
        }
        val sources = others.take(MAX_REFERENCES)
        if (others.size > MAX_REFERENCES) {
            warnings += "${contract.path}: 'see $see' names ${others.size} chapters; only the first $MAX_REFERENCES are compared"
        }
        val scope = chapters.filter { c -> c.id == owner.id || sources.any { it.id == c.id } }
        return Built(Requirement("${owner.id}:${contract.path}", contract, owner, scope, sources), warnings = warnings)
    }

    /**
     * The requirement of an `across` comparison: its placement (`in`) is the scope, every chapter by default; a `see`
     * adds sources, noted first. Null when it selects no chapter.
     */
    fun across(book: BookContract, chapters: List<ChapterRef>, groups: Map<String, ChapterSelection>): Requirement? {
        val selected = book.placement.selection.resolve(chapters, groups).chapters
        val sources = book.contract.comparison?.see
            ?.let { ChapterSelection(it).resolve(chapters, groups).chapters.take(MAX_REFERENCES) }
            .orEmpty()
        val scope = chapters.filter { c -> selected.any { it.id == c.id } || sources.any { it.id == c.id } }
        if (scope.isEmpty()) return null
        return Requirement(BookPlanner.BOOK_PREFIX + book.contract.path.value, book.contract, null, scope, sources)
    }

    /** `across every chapter`, `across 4 to 24`: how an `across` comparison's scope is shown. */
    fun scopeLabel(placement: Placement): String {
        val selection = placement.selection
        return when {
            selection.isAll -> "across every chapter"
            BEFORE_AFTER.containsMatchIn(selection.text) -> "across the chapters ${selection.text}"
            else -> "across ${selection.text}"
        }
    }

    /**
     * Problems with the `see` of [contract] in [owner] for `arbiter contracts` and lint: references that match nothing,
     * name only the chapter itself, or name more than [MAX_REFERENCES] chapters.
     */
    fun lint(contract: Contract, owner: ChapterRef, chapters: List<ChapterRef>, groups: Map<String, ChapterSelection>): List<Pair<String, Severity>> {
        if (!isCompared(contract)) return emptyList()
        val built = see(contract, owner, chapters, groups)
        return built.warnings.map { it to Severity.WARNING } + listOfNotNull(built.problem?.let { "${contract.path}: ${it.removePrefix("Not compared: ")}" to Severity.WARNING })
    }

    private val BEFORE_AFTER = Regex("^(before|after)\\s", RegexOption.IGNORE_CASE)
}
