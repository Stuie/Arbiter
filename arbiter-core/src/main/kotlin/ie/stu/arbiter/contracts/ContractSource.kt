package ie.stu.arbiter.contracts

import ie.stu.arbiter.book.BookContractSet
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.WatchTarget
import ie.stu.arbiter.model.Contract
import java.nio.file.Path

/**
 * A problem found while reading or linting contracts.
 *
 * @property message what is wrong, written for the author.
 * @property severity how serious it is; see [Severity].
 * @property file the contract file concerned (display string), if any.
 * @property line 1-based line within [file], if known.
 */
data class ContractWarning(
    val message: String,
    val severity: Severity,
    val file: String? = null,
    val line: Int? = null,
) {
    /** `file:line: SEVERITY: message`, omitting the parts that are unknown. */
    fun render(): String = buildString {
        if (file != null) {
            append(file)
            if (line != null) append(':').append(line)
            append(": ")
        }
        append(severity.name.lowercase()).append(": ").append(message)
    }
}

/** Severity of a [ContractWarning]. */
enum class Severity {
    /** Advice (style lint such as a very short description). Never blocks verification. */
    INFO,

    /** Something was skipped or guessed (unknown key, empty leaf). Verification proceeds without it. */
    WARNING,

    /**
     * A contract file could not be used (unreadable, malformed, duplicate paths). Front ends should not
     * present the chapter's results as complete; the CLI exits with code 2.
     */
    ERROR,
}

/**
 * The contracts that apply to one chapter.
 *
 * @property contracts contracts in declaration order; [Contract.path]s are unique within the set.
 * @property warnings problems found while building the set (per-file problems included).
 * @property sources human-readable descriptions of where the contracts came from (file paths, `neo outline
 *   cards`), copied into `ChapterVerificationReport.contractSources`.
 */
data class ContractSet(
    val contracts: List<Contract>,
    val warnings: List<ContractWarning>,
    val sources: List<String>,
) {
    /** True when any warning has [Severity.ERROR]. */
    val hasErrors: Boolean get() = warnings.any { it.severity == Severity.ERROR }

    /** True when there are no contracts. */
    fun isEmpty(): Boolean = contracts.isEmpty()

    /** This set followed by [other]: contracts, warnings and sources concatenated (no de-duplication). */
    operator fun plus(other: ContractSet): ContractSet =
        ContractSet(contracts + other.contracts, warnings + other.warnings, sources + other.sources)

    companion object {
        /** A set with no contracts, warnings or sources. */
        val EMPTY: ContractSet = ContractSet(emptyList(), emptyList(), emptyList())
    }
}

/**
 * Supplies the contracts for chapters (YAML files, Markdown checklists, Neo outline cards, ...).
 *
 * **Error policy:** implementations do not throw for problems inside contract files. An unreadable or malformed
 * file becomes a [Severity.ERROR] warning and contributes no contracts; other files still load. Methods may
 * throw [ie.stu.arbiter.ArbiterException] only for problems outside any file (for example an invalid
 * configuration discovered late).
 *
 * Methods do blocking file I/O (call them from `Dispatchers.IO`), re-read files on every call (so watch mode
 * sees edits), and must be thread-safe.
 *
 * Create sources with [ContractSources.create].
 */
interface ContractSource {
    /** The contracts that apply to [chapter] (matched by id, order or title as the format defines). */
    fun contractsFor(chapter: ManuscriptChapter): ContractSet

    /** Directories and globs whose changes can change some chapter's contracts (for watch mode). */
    fun watchTargets(): List<WatchTarget>

    /** Problems not tied to one chapter: unknown chapter references, unreadable files, etc. */
    fun lint(chapters: List<ChapterRef>): List<ContractWarning>

    /**
     * Chapters whose contracts may have changed because [changedFile] changed (created, modified or deleted);
     * null = cannot tell (treat as all chapters). [chapters] lets implementations resolve `chapter:` references
     * by order or title.
     *
     * Implementations should return the chapters the file declares **before and after** the change where they
     * can (a file whose `chapter:` was edited affects both). The default returns null for any file covered by
     * [watchTargets] and an empty set otherwise.
     */
    fun affectedChapters(changedFile: Path, chapters: List<ChapterRef>): Set<String>? =
        if (watchTargets().any { it.matches(changedFile) }) null else emptySet()

    /**
     * The book contracts, targets and groups from book files (`book: true`, decision 1001), merged in file-name
     * order; [BookContractSet.EMPTY] when there are none. Problems in book files are reported by [lint].
     */
    fun book(): BookContractSet = BookContractSet.EMPTY
}
