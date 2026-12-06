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
 *
 * Two further rules (decision 0911):
 * - A requirement answered "contradicted" (positive categories) with no quote found in the text becomes
 *   NOT_FOUND: models answer "contradicted" for an event that simply does not happen, and a contradiction the
 *   text really shows can be quoted.
 * - Unverified quotes that are not evidence at all are left out with a note: the requirement copied back, or
 *   fragments of the JSON reply (`verdict`, `present`, `"],`).
 */
class EvidenceVerifier(private val locator: QuoteLocator) {

    /**
     * Locates [result]'s evidence quotes in [scope] and applies the downgrade rule. Quotes are kept as the model
     * wrote them, except that one string holding several quotes joined the way JSON joins strings (`a.","b.`) is
     * split into those quotes; only `verified` and `span` are (re)computed.
     */
    fun verify(result: VerificationResult, scope: ScopedText): VerificationResult {
        if (result.status == VerificationStatus.ERROR) return result
        val quotes = result.evidence.flatMap { splitJoined(it.quote) }
        val located = quotes.map { q -> locate(q, scope)?.let { Evidence.located(q, it) } ?: Evidence.unverified(q) }
        val evidence = located.filter { it.verified || !isNotEvidence(it.quote, result.contract.description) }
        val dropped = located.size - evidence.size
        val notes = ArrayList<String>()
        result.note?.takeIf { it.isNotBlank() }?.let { notes += it }
        if (dropped > 0) {
            notes += "Arbiter: left out ${if (dropped == 1) "1 quote that was" else "$dropped quotes that were"} not " +
                "from the chapter (the requirement repeated, or part of the reply's format)."
        }
        val checked = result.copy(evidence = evidence, note = notes.joinToString(" ").ifEmpty { null })
        if (!needsQuote(result.contract.category, result.status) || evidence.any { it.verified }) return checked
        val why = if (evidence.isEmpty()) {
            "the model gave no quote ${if (dropped > 0) "from the chapter " else ""}to support this verdict"
        } else {
            "none of the quoted evidence was found in ${scope.label}"
        }
        if (result.status == VerificationStatus.VIOLATED && Polarity.of(result.contract.category) == Polarity.POSITIVE) {
            notes += "Arbiter: the model said the text goes against this, but $why, so it is reported as not found."
            return checked.copy(status = VerificationStatus.NOT_FOUND, confidence = Confidence.LOW, note = notes.joinToString(" "))
        }
        notes += "Arbiter: $why, so confidence was lowered to low."
        return checked.copy(confidence = Confidence.LOW, note = notes.joinToString(" "))
    }

    /**
     * True when [quote] cannot be evidence from the chapter: the [requirement] copied back (or a part of it), or a
     * fragment of the reply's JSON (a field name, a verdict word, brackets). Only applied to quotes that were not
     * found in the text.
     */
    private fun isNotEvidence(quote: String, requirement: String): Boolean {
        val core = squash(quote)
        if (core.isEmpty() || core in REPLY_WORDS) return true
        if (JSON_TAIL.containsMatchIn(quote.trim()) || JSON_KEY.containsMatchIn(quote)) return true
        val req = squash(requirement)
        return core.length >= MIN_TRIMMED_LENGTH && req.contains(core)
    }

    /**
     * [quote] split where the reply's JSON leaked into it as a string separator (`","`), with the stray quotation
     * marks at each part's ends removed; [quote] itself when there is no such separator or it holds reply fields.
     */
    private fun splitJoined(quote: String): List<String> {
        if (JSON_KEY.containsMatchIn(quote)) return listOf(quote)
        val parts = JSON_SEPARATOR.split(quote).map { it.trim().trim('"').trim() }.filter { it.isNotEmpty() }
        return if (parts.size < 2) listOf(quote) else parts
    }

    /** Lower-cased letters and digits only, single-spaced. */
    private fun squash(text: String): String =
        text.lowercase().replace(NON_WORD, " ").trim().replace(SPACES, " ")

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
        return locateFragments(quote, scope)
    }

    /**
     * A quote that joins passages with an ellipsis (`first part ... later part`) is found when every part of at
     * least [MIN_TRIMMED_LENGTH] characters is found, in order; the span runs from the first part to the last.
     * Shorter parts are not searched (they would match almost anywhere). Null when the quote has no interior
     * ellipsis or a part is missing.
     */
    private fun locateFragments(quote: String, scope: ScopedText): TextSpan? {
        val pieces = ELLIPSIS.split(quote)
        if (pieces.size < 2) return null
        val parts = pieces.map { it.trim().trim { c -> c in OPENING_QUOTES || c in CLOSING_QUOTES }.trim() }
            .filter { it.length >= MIN_TRIMMED_LENGTH }
        if (parts.isEmpty()) return null
        var from = 0
        var start = -1
        for (part in parts) {
            val span = locator.locate(part, scope.text.substring(from)) ?: return null
            if (start < 0) start = from + span.start
            from += span.end
        }
        if (from > scope.text.length) return null
        return scope.toChapter(TextSpan(start, from))
    }

    private fun candidates(quote: String): List<String> {
        val original = quote.trim()
        var trimmed = original
        while (true) {
            val next = trimmed.trim()
                .trimEnd(',', ']', '}')
                .trim()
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

        private val ELLIPSIS = Regex("\\.\\.\\.|…")
        private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
        private val SPACES = Regex(" +")

        /** A quote ending like a JSON array or object closing (`"],`, `"}`), which the reply's format leaked into. */
        private val JSON_TAIL = Regex("\"\\s*[\\]}]\\s*,?\\s*$")

        /** Straight quotation marks around a comma: how a JSON array separates its strings. */
        private val JSON_SEPARATOR = Regex("\"\\s*,\\s*\"")

        /** A field of the reply format followed by a colon (`verdict":`), which no chapter contains. */
        private val JSON_KEY = Regex("\\b(id|quotes|verdict|confidence|note)\"\\s*:")

        /** Field names and answer words of the reply format; a "quote" that is only one of these is not evidence. */
        private val REPLY_WORDS: Set<String> =
            (Verdict.entries.map { it.wire.replace('_', ' ') } +
                listOf("id", "quotes", "quote", "verdict", "confidence", "note", "results", "high", "medium", "low")).toSet()

        /**
         * True when a verdict must be backed by a verified quote: SATISFIED, PARTIAL and VIOLATED, except SATISFIED
         * for a negative category (MUST_NOT, CANON: the forbidden thing or the contradiction is absent, so there is
         * nothing to quote).
         */
        fun needsQuote(category: ContractCategory, status: VerificationStatus): Boolean = when (status) {
            VerificationStatus.SATISFIED -> Polarity.of(category) != Polarity.NEGATIVE
            VerificationStatus.PARTIAL, VerificationStatus.VIOLATED -> true
            VerificationStatus.NOT_FOUND, VerificationStatus.ERROR, VerificationStatus.SKIPPED -> false
        }
    }
}
