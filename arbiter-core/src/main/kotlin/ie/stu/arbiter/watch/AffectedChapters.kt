package ie.stu.arbiter.watch

import ie.stu.arbiter.ingest.ChapterRef

/**
 * The chapters a batch of file changes affects, as computed by [ChangeRouter].
 *
 * "Everything" is explicit: [All] means the router could not narrow the change down (a source answered "cannot
 * tell", events were lost, or the chapter list itself may have changed), so every chapter must be treated as
 * changed. [Only] lists exactly the affected chapter ids and may be empty.
 */
sealed interface AffectedChapters {
    /** True when no chapter is affected. */
    fun isEmpty(): Boolean

    /** True when the chapter [chapterId] is affected. */
    operator fun contains(chapterId: String): Boolean

    /** The union of both. */
    operator fun plus(other: AffectedChapters): AffectedChapters

    /** The affected chapters among [chapters], in the order given. Ids no longer in [chapters] are dropped. */
    fun select(chapters: List<ChapterRef>): List<ChapterRef> = chapters.filter { it.id in this }

    /** Every chapter may be affected. */
    data object All : AffectedChapters {
        override fun isEmpty(): Boolean = false
        override fun contains(chapterId: String): Boolean = true
        override fun plus(other: AffectedChapters): AffectedChapters = All
        override fun toString(): String = "All"
    }

    /** Exactly the chapters [ids] are affected (possibly none). */
    data class Only(val ids: Set<String>) : AffectedChapters {
        override fun isEmpty(): Boolean = ids.isEmpty()
        override fun contains(chapterId: String): Boolean = chapterId in ids
        override fun plus(other: AffectedChapters): AffectedChapters = when (other) {
            All -> All
            is Only -> if (other.ids.isEmpty()) this else if (ids.isEmpty()) other else Only(ids + other.ids)
        }
    }

    companion object {
        /** No chapter is affected. */
        val NONE: AffectedChapters = Only(emptySet())

        /**
         * Converts a source's answer (`ManuscriptSource.affectedChapters`, `ContractSource.affectedChapters`):
         * null ("cannot tell") becomes [All], a set becomes [Only].
         */
        fun of(ids: Collection<String>?): AffectedChapters = if (ids == null) All else Only(ids.toSet())
    }
}
