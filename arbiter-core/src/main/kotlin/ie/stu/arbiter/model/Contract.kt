package ie.stu.arbiter.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Unique identifier of a contract within one chapter's `ContractSet`.
 *
 * Paths are dot-separated, with list indices in brackets, and are stable across runs for the same contract
 * file content (they key cache entries). Examples: `must_establish.protagonist.name`, `must_occur[1]`,
 * `must_occur[1].beat`, `outline.chapter`, `outline.sec-ab12`.
 *
 * Serialized as a plain JSON/YAML string.
 */
@Serializable
@JvmInline
value class ContractPath(val value: String) {
    /** The path split on `.`; list indices stay attached to their segment (`must_occur[0]`). */
    val segments: List<String> get() = value.split(".")

    /** The last segment of the path. */
    val leaf: String get() = segments.last()

    override fun toString(): String = value
}

/**
 * A single verifiable requirement for a chapter (or one section of it).
 *
 * @property path unique id within the chapter's contract set; see [ContractPath].
 * @property description the requirement text exactly as the author wrote it (trimmed). This text, together
 *   with [category] and [scope], fingerprints the contract for caching.
 * @property category how the requirement is judged; see [ContractCategory].
 * @property scope which part of the chapter the requirement applies to.
 * @property origin where the contract was declared, for diagnostics and editor links; null when unknown.
 * @property comparison for a contract checked by comparing chapters in steps (decisions 1009 and 1010), what it
 *   compares and the questions the author wrote; null for an ordinary contract.
 */
@Serializable
data class Contract(
    val path: ContractPath,
    val description: String,
    val category: ContractCategory,
    val scope: ContractScope = ContractScope.Chapter,
    val origin: ContractOrigin? = null,
    val comparison: Comparison? = null,
)

/**
 * How a contract is compared across chapters (decisions 1009 and 1010).
 *
 * @property see the chapters it refers to, as a chapter selection (`2`, `2, 5`, `"The Ferry"`, a group); their notes
 *   are taken first and carried into the other chapters' questions. Null for a one-round comparison.
 * @property ask the question to ask each chapter, replacing the one Arbiter writes; null for the default.
 * @property decide the question to decide from the notes, replacing the requirement itself; null for the default.
 */
@Serializable
data class Comparison(val see: String? = null, val ask: String? = null, val decide: String? = null) {
    /** True when nothing is set. */
    val isEmpty: Boolean get() = see == null && ask == null && decide == null
}

/**
 * The part of a chapter a contract applies to.
 *
 * Serialized polymorphically with a `type` discriminator: `{"type":"chapter"}` or
 * `{"type":"section","sectionId":"sec-ab12"}`.
 */
@Serializable
sealed interface ContractScope {
    /** The whole chapter. */
    @Serializable
    @SerialName("chapter")
    data object Chapter : ContractScope

    /**
     * One section of the chapter.
     *
     * @property sectionId an id from `ManuscriptChapter.sections`. If the chapter has no such section the
     *   verifier reports the contract as `ERROR`.
     */
    @Serializable
    @SerialName("section")
    data class Section(val sectionId: String) : ContractScope
}

/**
 * Where a contract was declared.
 *
 * @property format the declaration format.
 * @property file the declaring file as a display string (absolute or project-relative path), or null when the
 *   contract did not come from a file (for example outline cards read from a Neo `book.json` may set the
 *   `book.json` path, API-created contracts set null).
 * @property line 1-based line number within [file], when the parser can tell.
 */
@Serializable
data class ContractOrigin(
    val format: ContractFormat,
    val file: String? = null,
    val line: Int? = null,
)

/** The format a contract was declared in. */
@Serializable
enum class ContractFormat {
    /** A `contracts.yaml` / `*.yml` file. */
    YAML,

    /** A Markdown checklist contract file (plan §4 CON). */
    MARKDOWN,

    /** A Neo outline card (`chapterNotes` / `sectionNotes`) turned into an [ContractCategory.OUTLINE] contract. */
    OUTLINE_CARD,

    /** Created programmatically (tests, a future GUI). */
    API,
}

/**
 * The category of a contract, which determines how the verifier phrases the question and maps the answer.
 *
 * @property key the canonical lower-snake-case key used in YAML files and contract paths.
 */
@Serializable
enum class ContractCategory(val key: String) {
    /** Things that must be introduced or made clear to the reader. */
    MUST_ESTABLISH("must_establish"),

    /** Events or beats that must happen in the chapter. */
    MUST_OCCUR("must_occur"),

    /** Craft-level goals the prose should achieve. */
    MUST_ACHIEVE("must_achieve"),

    /**
     * Anti-patterns that must be absent. Polarity: `SATISFIED` means the anti-pattern is absent,
     * `VIOLATED` means it is present.
     */
    MUST_NOT("must_not"),

    /** Expected state at the end of the chapter (judged against the ending). */
    STATE_AFTER("state_after"),

    /** An author's terse outline/card note for a chapter or section: "does the text accomplish this?" */
    OUTLINE("outline"),

    /**
     * An established fact of the story (a story bible entry) that the chapter must not contradict (decision 1007).
     * Polarity like [MUST_NOT]: `SATISFIED` means nothing contradicts it, `VIOLATED` that something does. A change
     * the chapter itself shows happening is not a contradiction.
     */
    CANON("canon"),

    /**
     * A requirement about several chapters together, checked by comparing notes taken from each (decision 1011):
     * "Orrin's limp is described the same way throughout". Book files only.
     */
    ACROSS("across");

    companion object {
        /**
         * The category whose [key] equals [key] exactly (case-sensitive), or null when there is none.
         *
         * There is deliberately no fallback category: callers decide how to report unknown keys.
         */
        fun fromKey(key: String): ContractCategory? = entries.firstOrNull { it.key == key }
    }
}
