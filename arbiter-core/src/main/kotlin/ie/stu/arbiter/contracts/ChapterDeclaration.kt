package ie.stu.arbiter.contracts

import ie.stu.arbiter.ingest.ChapterRef

/**
 * The chapter a contract file says it applies to: the `chapter:` key of a YAML file or of a Markdown file's
 * front matter (decision 0303).
 *
 * A declaration matches a chapter when its [value] equals any of:
 * - the chapter id ([ChapterRef.id], exact);
 * - the order number, when [value] is all digits (`3` and `03` both match order 3);
 * - the title ([ChapterRef.displayName], exact after trimming), so untitled chapters match `Chapter 3`,
 *   `Prologue` or `Epilogue`.
 *
 * Each chapter is matched on its own, so a value can match several chapters (for example `2` as the id of one
 * chapter and the order of another). The file then applies to all of them, and `ContractSource.lint` reports the
 * ambiguity.
 *
 * @property value the declared chapter, trimmed.
 * @property line 1-based line of the declaration in its file, if known.
 */
data class ChapterDeclaration(val value: String, val line: Int? = null) {

    /** How a declaration matched a chapter. */
    enum class MatchKind {
        /** By chapter id. */
        ID,

        /** By order number. */
        ORDER,

        /** By title (or display name for untitled chapters). */
        TITLE,
    }

    private val orderNumber: Int? =
        if (value.isNotEmpty() && value.all { it in '0'..'9' }) value.toIntOrNull() else null

    /** How this declaration matches [ref], or null when it does not (id first, then order, then title). */
    fun matchKind(ref: ChapterRef): MatchKind? = when {
        value == ref.id -> MatchKind.ID
        orderNumber != null && orderNumber == ref.order -> MatchKind.ORDER
        value == ref.displayName.trim() -> MatchKind.TITLE
        else -> null
    }

    /** True when this declaration names [ref]. */
    fun matches(ref: ChapterRef): Boolean = matchKind(ref) != null

    /** The chapters among [chapters] that this declaration names, in the given order. */
    fun resolve(chapters: List<ChapterRef>): List<ChapterRef> = chapters.filter(::matches)

    /**
     * A chapter the author probably meant when this declaration matches nothing: an id or title equal to [value]
     * ignoring case, else the closest id or title within a small edit distance. Null when none is close.
     */
    fun suggestion(chapters: List<ChapterRef>): ChapterRef? {
        val wanted = value.lowercase()
        chapters.firstOrNull { it.id.lowercase() == wanted || it.displayName.trim().lowercase() == wanted }
            ?.let { return it }
        return chapters
            .flatMap { ref -> listOf(ref.id, ref.displayName.trim()).map { ref to ContractKeys.levenshtein(wanted, it.lowercase()) } }
            .filter { (_, distance) -> distance <= (wanted.length / 4).coerceIn(1, 3) }
            .minByOrNull { it.second }
            ?.first
    }

    override fun toString(): String = value

    companion object {
        /** `'id' (Title)`, or just `'id'` when the chapter's display name is its id. */
        fun describe(ref: ChapterRef): String =
            if (ref.displayName == ref.id) "'${ref.id}'" else "'${ref.id}' (${ref.displayName})"
    }
}
