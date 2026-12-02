package ie.stu.arbiter.verifier

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.text.QuoteLocator

/**
 * Checks the model's evidence against the text (plan §4 VER item 3, finding F20, decision 0502).
 *
 * Every quote is located with the injected [QuoteLocator] (ING's tolerant locator in production) within the
 * contract's scoped text, and becomes `Evidence(quote, verified, span)` with the span in chapter coordinates. A
 * quote from outside a section-scoped contract's section does not count as verified.
 *
 * A SATISFIED, PARTIAL or VIOLATED verdict needs support: if none of its quotes is found (or it has none), its
 * confidence is lowered to LOW and a note says why. Verdicts that legitimately need no quote are exempt:
 * NOT_FOUND (there is nothing to quote) and a MUST_NOT verdict of SATISFIED (the forbidden thing is absent).
 */
class EvidenceVerifier(private val locator: QuoteLocator) {

    /**
     * Locates [result]'s evidence quotes in [scope] and applies the downgrade rule. Quotes are kept as the model
     * wrote them; only `verified` and `span` are (re)computed.
     */
    fun verify(result: VerificationResult, scope: ScopedText): VerificationResult {
        if (result.status == VerificationStatus.ERROR) return result
        val evidence = result.evidence.map { e -> locate(e.quote, scope)?.let { Evidence.located(e.quote, it) } ?: Evidence.unverified(e.quote) }
        val checked = result.copy(evidence = evidence)
        if (!needsQuote(result.contract.category, result.status) || evidence.any { it.verified }) return checked
        val why = if (evidence.isEmpty()) {
            "the model gave no quote to support this verdict"
        } else {
            "none of the quoted evidence was found in ${scope.label}"
        }
        return checked.copy(
            confidence = Confidence.LOW,
            note = listOfNotNull(result.note, "Arbiter: $why, so confidence was lowered to low.").joinToString(" "),
        )
    }

    /**
     * The span of [quote] within [scope], in chapter coordinates, or null when it is not there.
     *
     * The quote is tried as written, then without surrounding quotation marks and without leading/trailing
     * ellipses, which models often add around a passage. Each variant is a substring of the quote, so these retries
     * can only shrink the match, never invent one. A quote that is only such marks around a core shorter than
     * [MIN_TRIMMED_LENGTH] is not searched at all (not even as written, because a tolerant [QuoteLocator] strips the
     * marks itself and would match the tiny core anywhere; decision 0801).
     */
    fun locate(quote: String, scope: ScopedText): TextSpan? {
        for (candidate in candidates(quote)) {
            val span = locator.locate(candidate, scope.text) ?: continue
            if (span.end <= scope.text.length) return scope.toChapter(span)
        }
        return null
    }

    private fun candidates(quote: String): List<String> {
        val original = quote.trim()
        var trimmed = original
        while (true) {
            val next = trimmed.trim()
                .removeSurroundingQuotes()
                .trim()
                .removePrefix("...").removePrefix("…")
                .removeSuffix("...").removeSuffix("…")
                .trim()
            if (next == trimmed) break
            trimmed = next
        }
        return when {
            trimmed == original -> listOf(original)
            trimmed.length < MIN_TRIMMED_LENGTH -> emptyList()
            else -> listOf(original, trimmed)
        }
    }

    private fun String.removeSurroundingQuotes(): String {
        if (length < 2) return this
        return if (first() in OPENING_QUOTES && last() in CLOSING_QUOTES) substring(1, length - 1) else this
    }

    companion object {
        /** Shortest quote variant (after trimming marks and ellipses) worth locating. */
        const val MIN_TRIMMED_LENGTH: Int = 8

        private const val OPENING_QUOTES = "\"'“‘«„"
        private const val CLOSING_QUOTES = "\"'”’»“"

        /**
         * True when a verdict must be backed by a verified quote: SATISFIED, PARTIAL and VIOLATED, except a
         * MUST_NOT SATISFIED (the forbidden thing is absent, so there is nothing to quote).
         */
        fun needsQuote(category: ContractCategory, status: VerificationStatus): Boolean = when (status) {
            VerificationStatus.SATISFIED -> category != ContractCategory.MUST_NOT
            VerificationStatus.PARTIAL, VerificationStatus.VIOLATED -> true
            VerificationStatus.NOT_FOUND, VerificationStatus.ERROR -> false
        }
    }
}
