package ie.stu.arbiter.eval

import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.project.ProjectConfig
import kotlinx.serialization.Serializable
import java.nio.file.Path

/**
 * The metadata of one eval case, parsed from its `case.yaml` (see `eval/README.md`).
 *
 * The case folder is also an ordinary Arbiter project: where the chapter and contracts come from is configured in
 * its `arbiter.yaml`, not here.
 *
 * @property name the case name; when given it must equal the case folder's name. Null means the folder name.
 * @property title a human-readable title (work and chapter).
 * @property description what the case is for.
 * @property tags free-form labels for the case (`prose`, `neo`, `long`, ...).
 * @property chapter which chapter of the case's project to verify: a chapter id, an order number or a title
 *   (case-insensitive). Null when the project has exactly one chapter, and in a [book] case.
 * @property expected the expected-verdicts file, relative to the case folder.
 * @property book a whole-book case (decision 0707): every chapter is verified, with the book files' contracts and
 *   the comparisons between chapters, as `arbiter verify` does in the case folder; then the Book section. Its
 *   expected verdicts are scoped ([ExpectedVerdict.scope]).
 * @property final book cases only: the Book section is computed as with `arbiter verify --final`.
 */
@Serializable
data class CaseManifest(
    val name: String? = null,
    val title: String? = null,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val chapter: String? = null,
    val expected: String = EvalCorpus.EXPECTED_FILE,
    val book: Boolean = false,
    val final: Boolean = false,
)

/**
 * The verdicts a case accepts for one contract (one entry of `expected.yaml`).
 *
 * @property path the contract's path in the chapter's contract set.
 * @property acceptable the statuses that count as a pass: non-empty, distinct, never
 *   [VerificationStatus.ERROR]. The first is the [preferred] verdict.
 * @property tags what kind of check this is (`opening`, `ending`, `trap`, `must-not-present`,
 *   `must-not-absent`, `craft`, `ghost`, `altered`, ...); the report breaks pass rates down by tag.
 * @property why the case author's justification, from the chapter text alone.
 * @property quotes passages that must occur verbatim in the chapter text (checked by the corpus tests, not
 *   used for scoring).
 * @property absent words that must not occur in the chapter text, case-insensitively (checked by the corpus
 *   tests, not used for scoring).
 * @property line 1-based line of the entry in `expected.yaml`, when known.
 * @property scope in a book case (decision 0707), where the result is found: [BOOK_SCOPE] for a result of the
 *   Book section (its path is the book file's: `must_occur[0]`, `canon[1]`, `across[0]`, `continuity`,
 *   `targets.words`, `final.written`), otherwise a chapter selector (an order number, id or title) for a result of
 *   that chapter: one of its own contracts, or its share of a book contract under the derived path (`book.canon[0]`,
 *   `continuity.state_after.scrooge.location`). Null in a chapter case. Quotes and absent words are checked against
 *   that chapter's text; in the book scope, against the whole manuscript.
 */
data class ExpectedVerdict(
    val path: ContractPath,
    val acceptable: List<VerificationStatus>,
    val tags: List<String> = emptyList(),
    val why: String? = null,
    val quotes: List<String> = emptyList(),
    val absent: List<String> = emptyList(),
    val line: Int? = null,
    val scope: String? = null,
) {
    init {
        require(acceptable.isNotEmpty()) { "Expected verdict for '$key' has no acceptable status" }
        require(acceptable.distinct().size == acceptable.size) { "Expected verdict for '$key' repeats a status" }
        require(VerificationStatus.ERROR !in acceptable) { "ERROR is never an acceptable verdict ('$key')" }
        require(VerificationStatus.SKIPPED !in acceptable) { "SKIPPED is never an acceptable verdict ('$key')" }
        require(scope == null || (scope.isNotBlank() && '/' !in scope)) { "Invalid scope '$scope'" }
    }

    /** The key as written in `expected.yaml`: the path, or `scope/path` in a book case. */
    val key: String get() = if (scope == null) path.value else "$scope/${path.value}"

    /** True when this verdict is about a result of the Book section. */
    val isBookScope: Boolean get() = scope != null && scope.equals(BOOK_SCOPE, ignoreCase = true)

    /** The preferred verdict: the first acceptable status. Rows of the confusion matrix use it. */
    val preferred: VerificationStatus get() = acceptable.first()

    /** True when [status] counts as a pass. */
    fun accepts(status: VerificationStatus): Boolean = status in acceptable

    companion object {
        /** The scope of the Book section's results in a book case. */
        const val BOOK_SCOPE: String = "book"
    }
}

/**
 * One loaded eval case: an Arbiter project folder plus its metadata and expected verdicts.
 *
 * @property name the case name (the folder name).
 * @property dir the case folder (absolute, normalized); the project directory for [config].
 * @property manifest the parsed `case.yaml`.
 * @property config the parsed `arbiter.yaml` of the case folder.
 * @property expected the expected verdicts, in file order; paths are unique.
 */
data class EvalCase(
    val name: String,
    val dir: Path,
    val manifest: CaseManifest,
    val config: ProjectConfig,
    val expected: List<ExpectedVerdict>,
) {
    /** The expected verdict for [path] (in a chapter case), or null. */
    fun expectationFor(path: ContractPath): ExpectedVerdict? = expected.firstOrNull { it.scope == null && it.path == path }

    /** The expected verdict written as [key] (`must_occur[0]`, or `3/must_occur[0]` in a book case), or null. */
    fun expectationForKey(key: String): ExpectedVerdict? = expected.firstOrNull { it.key == key }
}
