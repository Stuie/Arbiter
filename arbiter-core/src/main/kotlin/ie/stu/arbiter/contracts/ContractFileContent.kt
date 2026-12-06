package ie.stu.arbiter.contracts

import ie.stu.arbiter.book.BookContract
import ie.stu.arbiter.book.BookGroup
import ie.stu.arbiter.book.BookTarget
import ie.stu.arbiter.model.Contract

/**
 * What one contract file (YAML or Markdown checklist) holds, as read by [YamlContractParser.read],
 * [MarkdownContractParser.read] or [ContractFiles.read]. Reading never throws: problems are [warnings].
 *
 * @property chapter the file's `chapter:` declaration, or null when it has none. For a file that could not be
 *   parsed ([usable] false) this is a best-effort guess from a `chapter:` line, so the error can be shown with
 *   the right chapter.
 * @property contracts the contracts in file order, with unique paths.
 * @property warnings problems found while reading, in file order.
 * @property usable false when the file could not be read or parsed at all; [contracts] is then empty and
 *   [warnings] holds the [Severity.ERROR] that explains why.
 * @property book what a book file (`book: true`, decision 1001) declares; null for chapter files. A book file has
 *   no [chapter] and no [contracts] of its own: its contracts are in [BookFileContent.contracts].
 */
data class ContractFileContent(
    val chapter: ChapterDeclaration?,
    val contracts: List<Contract>,
    val warnings: List<ContractWarning>,
    val usable: Boolean = true,
    val book: BookFileContent? = null,
) {
    /** True when any warning has [Severity.ERROR]. */
    val hasErrors: Boolean get() = warnings.any { it.severity == Severity.ERROR }

    /** The [Severity.ERROR] warnings. */
    val errors: List<ContractWarning> get() = warnings.filter { it.severity == Severity.ERROR }

    companion object {
        /** An empty file: no declaration, contracts or warnings. */
        val EMPTY: ContractFileContent = ContractFileContent(null, emptyList(), emptyList())

        /**
         * A file that could not be used because of [error] (which should have [Severity.ERROR]). [book] is true
         * when the file looks like a book file, so the error is not attached to every chapter.
         */
        fun failure(error: ContractWarning, chapter: ChapterDeclaration? = null, book: Boolean = false): ContractFileContent =
            ContractFileContent(chapter, emptyList(), listOf(error), usable = false, book = if (book) BookFileContent.EMPTY else null)
    }
}

/**
 * What one book file declares (decision 1001).
 *
 * @property contracts its contracts with their placements, in file order, with unique paths.
 * @property targets its counts.
 * @property groups its named chapter selections.
 * @property continuity whether it asks for `state_after` continuity.
 */
data class BookFileContent(
    val contracts: List<BookContract> = emptyList(),
    val targets: List<BookTarget> = emptyList(),
    val groups: List<BookGroup> = emptyList(),
    val continuity: Boolean = false,
) {
    companion object {
        /** A book file that declares nothing (or could not be read). */
        val EMPTY: BookFileContent = BookFileContent()
    }
}
