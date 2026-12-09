package ie.stu.arbiter.cache

import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus

/** The outcome of looking a contract up in the cache. */
sealed interface CacheDecision {
    /** Reuse [result] (`fromCache = true`, evidence re-located in the current text). */
    data class Hit(val result: VerificationResult) : CacheDecision

    /** Ask the model again, because of [reason]. */
    data class Miss(val reason: MissReason) : CacheDecision
}

/** Why a cache lookup missed. */
enum class MissReason {
    /** No entry for the contract path. */
    NO_ENTRY,

    /** The contract's category, scope or description changed. */
    CONTRACT_CHANGED,

    /** A different backend or model produced the entry. */
    MODEL_CHANGED,

    /** A different prompt version produced the entry. */
    PROMPT_CHANGED,

    /** The entry is not a reusable verdict (an ERROR status, which is never written but may be hand-edited in). */
    NOT_REUSABLE,

    /** The (scoped) text changed and the category/status may not be reused after an edit. */
    TEXT_CHANGED,

    /**
     * The text changed; the verdict would be reusable after an edit, but it has no evidence quote, a quote was
     * not verified when it was produced, or a quote no longer appears in the new text.
     */
    EVIDENCE_GONE,
}

/**
 * The cache reuse policy (plan §4 VER item 4, decision 0008), as a pure function.
 *
 * 1. Any fingerprint mismatch (contract, LLM, prompt) is a miss.
 * 2. If the normalized hash of the chapter text (or of the scoped section's text) is unchanged, the entry is a hit.
 * 3. Otherwise the entry is a hit only if its status is SATISFIED, its category is MUST_ESTABLISH or MUST_OCCUR,
 *    it has at least one evidence quote, every quote was verified when the verdict was produced, and every quote
 *    still locates in the new text.
 * 4. Everything else is a miss. In particular MUST_NOT, STATE_AFTER, MUST_ACHIEVE and OUTLINE verdicts are never
 *    reused after the text changes, whatever their status (finding F03).
 */
object CachePolicy {

    /** Categories whose SATISFIED verdicts can survive an edit when their evidence is still there. */
    val REUSABLE_AFTER_EDIT: Set<ContractCategory> = setOf(ContractCategory.MUST_ESTABLISH, ContractCategory.MUST_OCCUR)

    /**
     * Decides whether [entry] can stand in for a fresh verdict on [contract].
     *
     * @param expected the fingerprint the current run would write for [contract].
     * @param textHash the [TextHasher] hash of the contract's current scoped text.
     * @param locate finds a quote in the current scoped text and returns its span in chapter coordinates, or null.
     *   Used to re-locate the evidence of every hit, so spans always point into the current text.
     */
    fun decide(
        entry: CacheEntry?,
        contract: Contract,
        expected: CacheFingerprint,
        textHash: String,
        locate: (String) -> TextSpan?,
    ): CacheDecision {
        if (entry == null) return CacheDecision.Miss(MissReason.NO_ENTRY)
        val fp = entry.fingerprint
        if (fp.contract != expected.contract) return CacheDecision.Miss(MissReason.CONTRACT_CHANGED)
        if (fp.llm != expected.llm) return CacheDecision.Miss(MissReason.MODEL_CHANGED)
        if (fp.prompt != expected.prompt) return CacheDecision.Miss(MissReason.PROMPT_CHANGED)
        if (entry.status == VerificationStatus.ERROR) return CacheDecision.Miss(MissReason.NOT_REUSABLE)

        val relocated = entry.evidence.map { q ->
            locate(q.quote)?.let { Evidence.located(q.quote, it) } ?: Evidence.unverified(q.quote)
        }
        if (entry.textHash == textHash) return CacheDecision.Hit(entry.toResult(contract, relocated))

        if (entry.status != VerificationStatus.SATISFIED || contract.category !in REUSABLE_AFTER_EDIT) {
            return CacheDecision.Miss(MissReason.TEXT_CHANGED)
        }
        val evidenceHolds = entry.evidence.isNotEmpty() &&
            entry.evidence.all { it.verified } &&
            relocated.all { it.verified }
        return if (evidenceHolds) {
            CacheDecision.Hit(entry.toResult(contract, relocated))
        } else {
            CacheDecision.Miss(MissReason.EVIDENCE_GONE)
        }
    }

    private fun CacheEntry.toResult(contract: Contract, evidence: List<Evidence>) = VerificationResult(
        contract = contract,
        status = status,
        confidence = confidence,
        evidence = evidence,
        note = note,
        fromCache = true,
        durationMs = null,
        readings = readings,
    )
}
