package ie.stu.arbiter.contracts

import ie.stu.arbiter.model.ContractCategory

/**
 * Key handling shared by the YAML and Markdown contract parsers (decisions 0300 and 0301):
 * - category names match case- and punctuation-insensitively (`must_not`, `Must not`, `MUST NOT:`);
 * - reserved keys (`chapter`, `title`, `meta`, `notes`) are not contracts;
 * - map keys, sub-headings and `key:` prefixes become normalized path segments;
 * - unknown names get a did-you-mean suggestion.
 */
internal object ContractKeys {

    /** The key that declares which chapter a contract file applies to. */
    const val CHAPTER_KEY: String = "chapter"

    /** Top-level keys that are not contract categories. `chapter` is read as the declaration; the rest are ignored. */
    val RESERVED_KEYS: List<String> = listOf(CHAPTER_KEY, "title", "meta", "notes")

    /** The canonical category keys, in declaration order. */
    val CATEGORY_KEYS: List<String> = ContractCategory.entries.map { it.key }

    private val NON_SEGMENT = Regex("[^\\p{L}\\p{N}_]+")

    /**
     * Lower-cases [text] and keeps only letters and digits, so `MUST NOT:`, `must-not` and `must_not` all become
     * `mustnot`. Used to compare names, never to build paths.
     */
    fun squash(text: String): String = buildString {
        for (c in text) if (c.isLetterOrDigit()) append(c.lowercaseChar())
    }

    /** The category named by [name] (compared with [squash]), or null. */
    fun category(name: String): ContractCategory? {
        val squashed = squash(name)
        if (squashed.isEmpty()) return null
        if (squashed == "acrosschapters") return ContractCategory.ACROSS   // the Markdown heading "Across chapters"
        return ContractCategory.entries.firstOrNull { squash(it.key) == squashed }
    }

    /** True when [name] is one of [RESERVED_KEYS] (compared with [squash]). */
    fun isReserved(name: String): Boolean = squash(name) in RESERVED_KEYS

    /** True when [name] is the `chapter` key (compared with [squash]). */
    fun isChapterKey(name: String): Boolean = squash(name) == CHAPTER_KEY

    /**
     * The path segment for a map key, sub-heading or `key:` prefix: trimmed, lower-cased, every run of characters
     * other than letters, digits and `_` replaced by `_`, and `_` trimmed from both ends. `POV grounding` and
     * `pov-grounding` both become `pov_grounding`. Returns `_` when nothing is left.
     */
    fun segment(key: String): String = key.trim().lowercase().replace(NON_SEGMENT, "_").trim('_').ifEmpty { "_" }

    /** True when [key] contains at least one letter or digit, so [segment] gives a meaningful name. */
    fun hasName(key: String): Boolean = key.any { it.isLetterOrDigit() }

    /**
     * The candidate closest to [name] by edit distance on their [squash]ed forms, if it is close enough to be a
     * likely typo (at most a third of the candidate's length, between 1 and 3 edits), or null.
     */
    fun suggest(name: String, candidates: List<String>): String? {
        val squashed = squash(name)
        if (squashed.isEmpty()) return null
        return candidates
            .map { it to levenshtein(squashed, squash(it)) }
            .filter { (candidate, distance) -> distance <= (squash(candidate).length / 3).coerceIn(1, 3) }
            .minByOrNull { it.second }
            ?.first
    }

    /** A message for an unknown top-level key or heading [name] that was skipped. */
    fun unknownNameMessage(what: String, name: String): String {
        val suggestion = suggest(name, CATEGORY_KEYS + RESERVED_KEYS)
        return if (suggestion != null) {
            "Unknown $what '$name' ignored; did you mean '$suggestion'?"
        } else {
            "Unknown $what '$name' ignored. Contract categories are ${CATEGORY_KEYS.joinToString(", ")}; " +
                "${RESERVED_KEYS.joinToString(", ")} are allowed and ignored."
        }
    }

    /** Levenshtein edit distance between [a] and [b]. */
    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }
}
