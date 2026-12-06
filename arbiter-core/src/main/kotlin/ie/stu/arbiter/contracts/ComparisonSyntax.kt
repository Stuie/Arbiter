package ie.stu.arbiter.contracts

import ie.stu.arbiter.model.Comparison

/**
 * The contract-file syntax of comparisons (decisions 1010 and 1011), shared by the YAML and Markdown parsers.
 *
 * - `see`: the chapters a contract refers to. YAML `see: 2` or `see: [2, "The Ferry"]`; Markdown, a trailing
 *   `(see 2)`, `(see 2, 5)` or `(see "The Ferry")` on the item.
 * - `ask` and `decide`: the author's own questions. YAML keys; Markdown sub-items `- ask: …` and `- decide: …`.
 */
internal object ComparisonSyntax {

    /** The comparison keys of a YAML option map. */
    val KEYS: List<String> = listOf("see", "ask", "decide")

    /** The message for an `across` section in a chapter file. */
    const val ACROSS_IN_CHAPTER: String =
        "'across' compares chapters, so it belongs in a book file (one with 'book: true'); ignored here. To compare " +
            "this chapter with another, add 'see' to a contract instead"

    /** The message for `ask` or `decide` without `see` in a chapter file. */
    const val QUESTIONS_WITHOUT_SEE: String =
        "'ask' and 'decide' apply only to a contract with 'see' (or to 'across' in a book file); ignored"

    private val SEE = Regex("\\s*\\(\\s*see\\s+([^()]+?)\\s*\\)\\s*$", RegexOption.IGNORE_CASE)
    private val DETAIL = Regex("^(ask|decide)\\s*:\\s*(.*)$", RegexOption.IGNORE_CASE)

    /** True when [key] (an option key, already lower-cased) is a comparison key. */
    fun isKey(key: String): Boolean = key in KEYS

    /**
     * Splits a trailing `(see …)` from [text]: `"Keeps the promise (see 3)"` gives (`"Keeps the promise"`, `"3"`).
     * Returns ([text], null) when there is none.
     */
    fun splitSee(text: String): Pair<String, String?> {
        val match = SEE.find(text) ?: return text to null
        val rest = text.substring(0, match.range.first).trimEnd()
        if (rest.isEmpty()) return text to null
        return rest to match.groupValues[1].trim()
    }

    /** A Markdown sub-item `ask: …` or `decide: …` as (key, text); null for any other sub-item. */
    fun detail(text: String): Pair<String, String>? {
        val match = DETAIL.matchEntire(text.trim()) ?: return null
        val value = match.groupValues[2].trim()
        return match.groupValues[1].lowercase() to value
    }

    /** A comparison from its parts, or null when none is set. */
    fun of(see: String?, ask: String?, decide: String?): Comparison? =
        Comparison(see?.takeIf { it.isNotBlank() }, ask?.takeIf { it.isNotBlank() }, decide?.takeIf { it.isNotBlank() })
            .takeIf { !it.isEmpty }
}
