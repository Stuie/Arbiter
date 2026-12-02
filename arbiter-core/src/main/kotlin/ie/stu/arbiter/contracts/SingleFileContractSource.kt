package ie.stu.arbiter.contracts

import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.WatchTarget
import java.nio.file.Path

/**
 * Legacy mode: one contracts file (YAML or Markdown checklist, by extension) that applies to every chapter it is
 * asked about. Legacy mode has exactly one chapter, so the file's `chapter:` key, if any, is not checked
 * (decision 0307).
 *
 * Follows the [ContractSource] error policy: an unreadable or malformed file yields an empty set with a
 * [Severity.ERROR] warning, also reported by [lint].
 *
 * @property file the contracts file.
 * @param display how the file is shown in origins, warnings and `ContractSet.sources` (default: the path).
 */
class SingleFileContractSource(
    val file: Path,
    private val display: String = file.toString(),
) : ContractSource {

    override fun contractsFor(chapter: ManuscriptChapter): ContractSet {
        val content = ContractFiles.read(file, display)
        return ContractSet(content.contracts, content.warnings, listOf(display))
    }

    override fun watchTargets(): List<WatchTarget> = listOf(WatchTarget.forFile(file))

    /** The file's read or parse failure, if any. */
    override fun lint(chapters: List<ChapterRef>): List<ContractWarning> {
        val content = ContractFiles.read(file, display)
        return if (content.usable) emptyList() else content.errors
    }

    /** Every chapter when [changedFile] is the contracts file, otherwise none. */
    override fun affectedChapters(changedFile: Path, chapters: List<ChapterRef>): Set<String> =
        if (watchTargets().any { it.matches(changedFile) }) chapters.map { it.id }.toSet() else emptySet()
}

/**
 * The Phase 1 name of [SingleFileContractSource], kept so existing callers compile. It now reads Markdown
 * checklists too (by extension). The integrator may remove it once nothing uses it.
 */
typealias YamlFileContractSource = SingleFileContractSource
