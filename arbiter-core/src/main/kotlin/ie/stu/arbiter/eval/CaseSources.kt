package ie.stu.arbiter.eval

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.contracts.ContractSource
import ie.stu.arbiter.contracts.ContractSources
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptSource
import ie.stu.arbiter.ingest.ManuscriptSources

/**
 * Where an eval case's chapter and contracts come from.
 *
 * @property manuscript the case's manuscript source.
 * @property contracts the case's contract source.
 */
class CaseSources(val manuscript: ManuscriptSource, val contracts: ContractSource)

/**
 * Builds the sources for an eval case. The runner calls it once per case, on `Dispatchers.IO`.
 *
 * [PROJECT] is what a real eval uses. Tests substitute their own factory (decision 0706).
 */
fun interface CaseSourceFactory {
    /**
     * The sources for [case].
     *
     * @throws ie.stu.arbiter.ArbiterException (typically [ConfigException]) when the case's project cannot be
     *   opened.
     */
    fun create(case: EvalCase): CaseSources

    companion object {
        /**
         * The project's own factories, exactly as `arbiter verify` inside the case folder would build them:
         * [ManuscriptSources.create] with the case's `source:` and `ingest:` settings and
         * [ContractSources.create] with its `contracts:` settings, relative to the case folder.
         */
        val PROJECT: CaseSourceFactory = CaseSourceFactory { case ->
            CaseSources(
                manuscript = ManuscriptSources.create(case.config.source, case.config.ingest, case.dir),
                contracts = ContractSources.create(case.config.contracts, case.dir, source = case.config.source),
            )
        }
    }
}

/** Resolves a case's `chapter:` selector against a manuscript's chapters. */
internal object ChapterSelector {

    /**
     * The chapter [selector] names: an exact chapter id, else an order number, else a title or display name
     * (case-insensitive). A null selector picks the only chapter.
     *
     * @throws ConfigException when nothing or more than one chapter matches.
     */
    fun select(chapters: List<ChapterRef>, selector: String?, caseName: String): ChapterRef {
        val listing = chapters.joinToString(", ") { "${it.order}: ${it.id} (${it.displayName})" }.ifEmpty { "none" }
        if (selector.isNullOrBlank()) {
            return chapters.singleOrNull() ?: throw ConfigException(
                "Eval case '$caseName' must name its chapter in case.yaml ('chapter:'); the source has " +
                    "${chapters.size} chapters: $listing",
            )
        }
        val wanted = selector.trim()
        chapters.firstOrNull { it.id == wanted }?.let { return it }
        wanted.toIntOrNull()?.let { order -> chapters.firstOrNull { it.order == order }?.let { return it } }
        val byTitle = chapters.filter {
            it.title?.equals(wanted, ignoreCase = true) == true || it.displayName.equals(wanted, ignoreCase = true)
        }
        return when (byTitle.size) {
            1 -> byTitle.single()
            0 -> throw ConfigException("Eval case '$caseName': no chapter matches '$wanted'. Chapters: $listing")
            else -> throw ConfigException(
                "Eval case '$caseName': '$wanted' matches ${byTitle.size} chapters: " +
                    byTitle.joinToString(", ") { it.id },
            )
        }
    }
}
