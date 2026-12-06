package ie.stu.arbiter.contracts

import ie.stu.arbiter.book.BookContractSet
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.WatchTarget
import java.nio.file.Path

/**
 * Combines several [ContractSource]s, for example per-folder files, the contracts directory and outline cards
 * (decision 0306).
 *
 * - [contractsFor] concatenates the sources' sets in order. A path already used by an earlier source wins; a
 *   later contract with the same path is dropped with a [Severity.ERROR], so paths in the result are unique.
 *   Then [linter] (if any) adds its warnings for the merged set.
 * - [watchTargets] and [lint] concatenate the sources' results.
 * - [affectedChapters] is the union of the sources' answers, or null if any source cannot tell.
 *
 * @property sources the sources, in priority and display order.
 * @property linter style and consistency checks applied to every merged set; null disables them.
 */
class CompositeContractSource(
    val sources: List<ContractSource>,
    val linter: ContractLinter? = ContractLinter(),
) : ContractSource {

    override fun contractsFor(chapter: ManuscriptChapter): ContractSet {
        val merged = ContractMerger.merge(sources.map { it.contractsFor(chapter) })
        if (linter == null) return merged
        return merged.copy(warnings = merged.warnings + linter.lint(merged.contracts))
    }

    override fun watchTargets(): List<WatchTarget> = sources.flatMap { it.watchTargets() }

    override fun lint(chapters: List<ChapterRef>): List<ContractWarning> = sources.flatMap { it.lint(chapters) }

    /** The first part's book files that has any (only the contracts directory has book files). */
    override fun book(): BookContractSet = sources.map { it.book() }.firstOrNull { !it.isEmpty } ?: BookContractSet.EMPTY

    override fun affectedChapters(changedFile: Path, chapters: List<ChapterRef>): Set<String>? {
        val ids = LinkedHashSet<String>()
        for (source in sources) {
            ids += source.affectedChapters(changedFile, chapters) ?: return null
        }
        return ids
    }
}
