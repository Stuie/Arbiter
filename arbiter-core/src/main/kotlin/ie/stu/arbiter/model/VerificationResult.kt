package ie.stu.arbiter.model

import ie.stu.arbiter.ingest.ChapterRef
import kotlinx.serialization.Serializable

/**
 * The verdict for one contract.
 *
 * JSON uses the constant names (`"SATISFIED"`, `"NOT_FOUND"`, ...), as in the v1 JSON output.
 */
@Serializable
enum class VerificationStatus {
    /** The requirement is clearly and fully met (for MUST_NOT: the anti-pattern is absent). */
    SATISFIED,

    /** The requirement is implied or partially met (for MUST_NOT: borderline). */
    PARTIAL,

    /** No evidence for or against the requirement in the text. */
    NOT_FOUND,

    /** The text contradicts the requirement (for MUST_NOT: the anti-pattern is present). */
    VIOLATED,

    /**
     * Arbiter could not reach a verdict: the model's reply was unusable, the prompt did not fit, the scoped
     * section does not exist, etc. Never disguised as [NOT_FOUND] (plan finding F10).
     * [VerificationResult.error] explains why.
     */
    ERROR,

    /**
     * Not checked: the chapter has no prose yet, so there is nothing to judge (decision 0915). No model is asked.
     * Not a problem: it never triggers `fail_on`, and it is never cached.
     */
    SKIPPED;

    /**
     * Severity for sorting and thresholds (higher is worse):
     * ERROR 5, VIOLATED 4, NOT_FOUND 3, PARTIAL 2, SKIPPED 1, SATISFIED 0.
     */
    val severity: Int
        get() = when (this) {
            ERROR -> 5
            VIOLATED -> 4
            NOT_FOUND -> 3
            PARTIAL -> 2
            SKIPPED -> 1
            SATISFIED -> 0
        }

    /** True for the statuses that need the author's attention: everything except [SATISFIED] and [SKIPPED]. */
    val isProblem: Boolean get() = this != SATISFIED && this != SKIPPED
}

/** How sure the model (or Arbiter, after evidence checks) is of a verdict. */
@Serializable
enum class Confidence {
    /** Clear, unambiguous evidence. */
    HIGH,

    /** Reasonable interpretation but some ambiguity. */
    MEDIUM,

    /** Uncertain, requires significant inference, or the evidence could not be found in the text. */
    LOW,
}

/**
 * A passage the model cited in support of a verdict.
 *
 * Invariant: [verified] is true exactly when [span] is non-null.
 *
 * @property quote the quote as the model wrote it (not rewritten), at most ~300 characters by prompt rule.
 * @property verified true when the quote was located in the chapter text by a `QuoteLocator`.
 * @property span where the quote was found, in `ManuscriptChapter.text` coordinates; null when not located.
 * @property chapter the chapter the quote is from, when a comparison quotes another chapter than the result's own
 *   (decision 1009); [span] is then in that chapter's text. Null for a quote from the result's own chapter.
 */
@Serializable
data class Evidence(
    val quote: String,
    val verified: Boolean,
    val span: TextSpan? = null,
    val chapter: ChapterRef? = null,
) {
    init {
        require(verified == (span != null)) {
            "Evidence.verified must be true exactly when span is set (verified=$verified, span=$span)"
        }
    }

    companion object {
        /** Evidence whose quote was found at [span]. */
        fun located(quote: String, span: TextSpan, chapter: ChapterRef? = null): Evidence =
            Evidence(quote, verified = true, span = span, chapter = chapter)

        /** Evidence whose quote has not been (or could not be) located in the text. */
        fun unverified(quote: String): Evidence = Evidence(quote, verified = false, span = null)
    }
}

/**
 * The outcome of verifying one contract.
 *
 * @property contract the contract that was verified.
 * @property status the verdict.
 * @property confidence how sure the verdict is; [Confidence.LOW] for [VerificationStatus.ERROR] and
 *   [VerificationStatus.SKIPPED], which carry no verdict.
 * @property evidence quotes supporting the verdict, in the order the model gave them (possibly empty).
 *   Replaces the v1 single `evidence: String?`.
 * @property note optional short clarification from the model or from Arbiter (e.g. "quote not found in text").
 * @property fromCache true when this result was reused from the cache rather than produced by an LLM call
 *   in this run.
 * @property durationMs wall-clock time spent producing this result in this run (for a batched call, the
 *   batch's duration divided evenly is acceptable); null for cache hits or when unknown.
 * @property error why no verdict could be reached; set exactly when [status] is [VerificationStatus.ERROR].
 * @property readings the status of each reading when the model was asked more than once (decision 0504): a problem
 *   verdict is read a second time, and a third when the first two disagree. The first reading comes first. Empty
 *   when the verdict was read once.
 */
@Serializable
data class VerificationResult(
    val contract: Contract,
    val status: VerificationStatus,
    val confidence: Confidence,
    val evidence: List<Evidence> = emptyList(),
    val note: String? = null,
    val fromCache: Boolean = false,
    val durationMs: Long? = null,
    val error: String? = null,
    val readings: List<VerificationStatus> = emptyList(),
) {
    companion object {
        /** An [VerificationStatus.ERROR] result with [Confidence.LOW] and the given explanation. */
        fun error(contract: Contract, message: String, durationMs: Long? = null): VerificationResult =
            VerificationResult(
                contract = contract,
                status = VerificationStatus.ERROR,
                confidence = Confidence.LOW,
                durationMs = durationMs,
                error = message,
            )

        /** A [VerificationStatus.SKIPPED] result for a chapter with no prose yet (decision 0915). */
        fun skipped(contract: Contract, note: String = SKIPPED_NOTE): VerificationResult =
            VerificationResult(
                contract = contract,
                status = VerificationStatus.SKIPPED,
                confidence = Confidence.LOW,
                note = note,
            )

        /** The note on a [skipped] result. */
        const val SKIPPED_NOTE: String = "Not checked: the chapter has no text yet."
    }
}
