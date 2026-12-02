package ie.stu.arbiter.text

import ie.stu.arbiter.model.TextSpan

/**
 * Phase 1 stand-in quote locator, superseded by [TolerantQuoteLocator] (decision 0207). Kept unchanged so that
 * existing callers (`SimpleChapterVerifier`'s default) and tests compile; new code should use
 * [TolerantQuoteLocator].
 *
 * Normalizes quote and text with [normalizer] and looks for an exact substring match, then maps the match
 * back to original coordinates.
 */
class SimpleQuoteLocator(
    private val normalizer: TextNormalizer = BasicTextNormalizer(),
) : QuoteLocator {
    override fun locate(quote: String, text: String): TextSpan? {
        val needle = normalizer.normalize(quote).normalized
        if (needle.isEmpty()) return null
        val haystack = normalizer.normalize(text)
        val index = haystack.normalized.indexOf(needle)
        if (index < 0) return null
        return haystack.toOriginal(TextSpan(index, index + needle.length))
    }
}
