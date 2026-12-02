package ie.stu.arbiter.eval

import ie.stu.arbiter.ChapterSelectors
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
     * The chapter [selector] names, resolved exactly as the CLI resolves chapter selectors
     * ([ChapterSelectors.resolve]: id, id ignoring case, order number, then title or display name). A null
     * selector picks the only chapter.
     *
     * @throws ConfigException when nothing or more than one chapter matches.
     */
    fun select(chapters: List<ChapterRef>, selector: String?, caseName: String): ChapterRef {
        if (selector.isNullOrBlank()) {
            val listing = ChapterSelectors.list(chapters).ifEmpty { "none" }
            return chapters.singleOrNull() ?: throw ConfigException(
                "Eval case '$caseName' must name its chapter in case.yaml ('chapter:'); the source has " +
                    "${chapters.size} chapters: $listing",
            )
        }
        return try {
            ChapterSelectors.resolve(chapters, selector)
        } catch (e: ConfigException) {
            throw ConfigException("Eval case '$caseName': ${e.message.orEmpty().replaceFirstChar { it.lowercase() }}", cause = e)
        }
    }
}
