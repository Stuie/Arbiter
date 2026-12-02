package ie.stu.arbiter.text

import ie.stu.arbiter.model.TextSpan

/**
 * Finds the passage a model quoted, tolerating the ways models mis-type quotes (plan finding F20; thresholds in
 * decision 0205).
 *
 * Both the quote and the text are normalized with [normalizer] (typography, case, whitespace; see
 * [TypographicNormalizer]); the match is then mapped back to ORIGINAL text coordinates. Strategies, in order,
 * stopping at the first that succeeds:
 * 1. **Exact**: the whole normalized quote, then the quote without surrounding quotation marks and leading or
 *    trailing ellipses, then that core without trailing sentence punctuation.
 * 2. **Elision-aware**: when the core contains an ellipsis (`...`, `…`, `[...]`, `(...)`, `. . .`), every part
 *    must occur in order, each starting at most [ELISION_MAX_GAP] normalized characters after the previous part
 *    ends. The parts together must hold at least [ELISION_MIN_TOTAL_LENGTH] characters.
 * 3. **Fuzzy**, for long quotes only: when the core has between [FUZZY_MIN_QUOTE_LENGTH] and
 *    [FUZZY_MAX_QUOTE_LENGTH] normalized characters, the closest substring by edit distance is accepted if its
 *    similarity `1 - distance / max(quoteLength, matchLength)` is at least [FUZZY_MIN_SIMILARITY].
 *
 * Thread-safe. Keeps the normalized form of the most recent text so that locating several quotes in one chapter
 * normalizes the chapter once.
 */
class TolerantQuoteLocator(
    private val normalizer: TextNormalizer = TypographicNormalizer(),
) : QuoteLocator {

    @Volatile
    private var lastText: NormalizedText? = null

    override fun locate(quote: String, text: String): TextSpan? {
        val needle = normalizer.normalize(quote).normalized
        if (needle.isBlank()) return null
        val haystack = normalized(text)
        val span = locateNormalized(needle, haystack.normalized) ?: return null
        return haystack.toOriginal(span).takeUnless { it.isEmpty() }
    }

    private fun normalized(text: String): NormalizedText {
        val cached = lastText
        if (cached != null && cached.original == text) return cached
        return normalizer.normalize(text).also { lastText = it }
    }

    /** Locates an already normalized [needle] in the normalized [haystack]; spans are in normalized coordinates. */
    internal fun locateNormalized(needle: String, haystack: String): TextSpan? {
        exact(needle, haystack)?.let { return it }
        val core = stripOuter(needle)
        if (core.isEmpty()) return null
        exact(core, haystack)?.let { return it }
        val bare = core.trimEnd { it in TRAILING_PUNCTUATION }.trimEnd()
        if (bare.isNotEmpty() && bare != core) exact(bare, haystack)?.let { return it }
        if (ELLIPSIS.containsMatchIn(core)) elided(core, haystack)?.let { return it }
        return fuzzy(core, haystack)
    }

    private fun exact(needle: String, haystack: String): TextSpan? {
        val index = haystack.indexOf(needle)
        return if (index < 0) null else TextSpan(index, index + needle.length)
    }

    private fun elided(core: String, haystack: String): TextSpan? {
        val parts = core.split(ELLIPSIS).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2 || parts.sumOf { it.length } < ELISION_MIN_TOTAL_LENGTH) return null
        var from = haystack.indexOf(parts[0])
        while (from >= 0) {
            var end = from + parts[0].length
            var matched = true
            for (part in parts.drop(1)) {
                val next = haystack.indexOf(part, end)
                if (next < 0 || next - end > ELISION_MAX_GAP) {
                    matched = false
                    break
                }
                end = next + part.length
            }
            if (matched) return TextSpan(from, end)
            from = haystack.indexOf(parts[0], from + 1)
        }
        return null
    }

    private fun fuzzy(core: String, haystack: String): TextSpan? {
        if (core.length < FUZZY_MIN_QUOTE_LENGTH || core.length > FUZZY_MAX_QUOTE_LENGTH) return null
        val maxDistance = ((1.0 - FUZZY_MIN_SIMILARITY) * core.length).toInt()
        val match = ApproximateMatcher.bestMatch(core, haystack, maxDistance) ?: return null
        val similarity = 1.0 - match.distance.toDouble() / maxOf(core.length, match.end - match.start)
        if (similarity < FUZZY_MIN_SIMILARITY) return null
        return TextSpan(match.start, match.end)
    }

    companion object {
        /** Fuzzy matching is only tried for quotes with at least this many normalized characters. */
        const val FUZZY_MIN_QUOTE_LENGTH: Int = 40

        /** Fuzzy matching is not tried for quotes longer than this (normalized characters), to bound the cost. */
        const val FUZZY_MAX_QUOTE_LENGTH: Int = 1000

        /** Least similarity (1 - edits / length) a fuzzy match needs; 0.90 allows one edit per ten characters. */
        const val FUZZY_MIN_SIMILARITY: Double = 0.90

        /** Most normalized characters allowed between two consecutive parts of an elided quote. */
        const val ELISION_MAX_GAP: Int = 600

        /** Least combined length (normalized characters) of the parts of an elided quote. */
        const val ELISION_MIN_TOTAL_LENGTH: Int = 12

        /** Ellipsis forms (after normalization `…` is already `...`). */
        private val ELLIPSIS = Regex("""\[\s*\.{3,}\s*]|\(\s*\.{3,}\s*\)|\.{3,}|\.(?: \.){2,}""")

        private const val TRAILING_PUNCTUATION = ".,;:!?"

        /** Strips surrounding quotation marks, whitespace and leading/trailing ellipses from a normalized quote. */
        private fun stripOuter(needle: String): String {
            var s = needle
            while (true) {
                val before = s
                s = s.trim().trim('"', '\'')
                s = LEADING_ELLIPSIS.replace(s, "")
                s = TRAILING_ELLIPSIS.replace(s, "")
                if (s == before) return s
            }
        }

        private val LEADING_ELLIPSIS = Regex("""^(?:\[\s*\.{3,}\s*]|\(\s*\.{3,}\s*\)|\.{3,}|\.(?: \.){2,})\s*""")
        private val TRAILING_ELLIPSIS = Regex("""\s*(?:\[\s*\.{3,}\s*]|\(\s*\.{3,}\s*\)|\.{3,}|\.(?: \.){2,})$""")
    }
}
