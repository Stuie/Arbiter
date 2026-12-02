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
 *   (case-insensitive). Null when the project has exactly one chapter.
 * @property expected the expected-verdicts file, relative to the case folder.
 */
@Serializable
data class CaseManifest(
    val name: String? = null,
    val title: String? = null,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val chapter: String? = null,
    val expected: String = EvalCorpus.EXPECTED_FILE,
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
 */
data class ExpectedVerdict(
    val path: ContractPath,
    val acceptable: List<VerificationStatus>,
    val tags: List<String> = emptyList(),
    val why: String? = null,
    val quotes: List<String> = emptyList(),
    val absent: List<String> = emptyList(),
    val line: Int? = null,
) {
    init {
        require(acceptable.isNotEmpty()) { "Expected verdict for '$path' has no acceptable status" }
        require(acceptable.distinct().size == acceptable.size) { "Expected verdict for '$path' repeats a status" }
        require(VerificationStatus.ERROR !in acceptable) { "ERROR is never an acceptable verdict ('$path')" }
        require(VerificationStatus.SKIPPED !in acceptable) { "SKIPPED is never an acceptable verdict ('$path')" }
    }

    /** The preferred verdict: the first acceptable status. Rows of the confusion matrix use it. */
    val preferred: VerificationStatus get() = acceptable.first()

    /** True when [status] counts as a pass. */
    fun accepts(status: VerificationStatus): Boolean = status in acceptable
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
    /** The expected verdict for [path], or null. */
    fun expectationFor(path: ContractPath): ExpectedVerdict? = expected.firstOrNull { it.path == path }
}
