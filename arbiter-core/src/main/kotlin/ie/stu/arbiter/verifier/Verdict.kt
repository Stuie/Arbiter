package ie.stu.arbiter.verifier

import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.VerificationStatus

/**
 * Which question a contract is asked (plan §4 VER item 2, finding F09).
 *
 * The model is never asked to map "the anti-pattern is absent" onto "satisfied" itself; Arbiter does that in code.
 */
enum class Polarity {
    /** "Is this requirement met?" (every category except MUST_NOT). */
    POSITIVE,

    /** "Is this thing the chapter must avoid present?" (MUST_NOT; CANON asks whether a contradiction is present). */
    NEGATIVE;

    companion object {
        /** The polarity of [category]. */
        fun of(category: ContractCategory): Polarity =
            if (category == ContractCategory.MUST_NOT || category == ContractCategory.CANON) NEGATIVE else POSITIVE
    }
}

/**
 * The answers the model may give, as written in the prompt and the response schema, and the status each maps to.
 *
 * Positive contracts: `fully_met | partially_met | not_addressed | contradicted` → SATISFIED / PARTIAL / NOT_FOUND
 * / VIOLATED. MUST_NOT contracts: `present | borderline | absent` → VIOLATED / PARTIAL / SATISFIED.
 *
 * @property wire the value in the prompt and the JSON reply.
 */
enum class Verdict(val wire: String, val polarity: Polarity, val status: VerificationStatus) {
    FULLY_MET("fully_met", Polarity.POSITIVE, VerificationStatus.SATISFIED),
    PARTIALLY_MET("partially_met", Polarity.POSITIVE, VerificationStatus.PARTIAL),
    NOT_ADDRESSED("not_addressed", Polarity.POSITIVE, VerificationStatus.NOT_FOUND),
    CONTRADICTED("contradicted", Polarity.POSITIVE, VerificationStatus.VIOLATED),
    PRESENT("present", Polarity.NEGATIVE, VerificationStatus.VIOLATED),
    BORDERLINE("borderline", Polarity.NEGATIVE, VerificationStatus.PARTIAL),
    ABSENT("absent", Polarity.NEGATIVE, VerificationStatus.SATISFIED);

    companion object {
        /** The verdicts allowed for [polarity], in prompt order. */
        fun forPolarity(polarity: Polarity): List<Verdict> = entries.filter { it.polarity == polarity }

        /**
         * Parses the model's [answer] for a contract of [category]; null when it is not a valid answer for that
         * category. Case, spaces and hyphens are forgiven. For positive categories the status names
         * (`satisfied`, `partial`, `not_found`, `violated`) are accepted too, since they are unambiguous there;
         * for MUST_NOT they are not, because "satisfied"/"not_found" is exactly the polarity confusion of F09.
         */
        fun parse(answer: String, category: ContractCategory): Verdict? {
            val key = answer.trim().lowercase().replace(SEPARATORS, "_")
            val polarity = Polarity.of(category)
            forPolarity(polarity).firstOrNull { it.wire == key }?.let { return it }
            return if (polarity == Polarity.POSITIVE) POSITIVE_SYNONYMS[key] else null
        }

        private val SEPARATORS = Regex("[\\s-]+")
        private val POSITIVE_SYNONYMS = mapOf(
            "satisfied" to FULLY_MET,
            "partial" to PARTIALLY_MET,
            "not_found" to NOT_ADDRESSED,
            "violated" to CONTRADICTED,
        )
    }
}
