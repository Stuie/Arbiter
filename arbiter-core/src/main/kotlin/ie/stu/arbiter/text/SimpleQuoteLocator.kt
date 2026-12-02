package ie.stu.arbiter.text

import ie.stu.arbiter.model.TextSpan

/**
 * Phase 1 stand-in quote locator (replaced by ING's `TolerantQuoteLocator`).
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
