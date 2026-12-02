package ie.stu.arbiter.text

/**
 * Phase 1 stand-in normalizer, superseded by [TypographicNormalizer] (decision 0207). Kept unchanged so that
 * existing callers and tests compile; new code should use [TypographicNormalizer].
 *
 * Lower-cases every char (1:1 only), maps curly single/double quotes to ASCII, collapses every whitespace run
 * to one space, and drops leading and trailing whitespace. Offset-preserving.
 */
class BasicTextNormalizer : TextNormalizer {
    override fun normalize(text: String): NormalizedText {
        val b = NormalizedText.Builder(text)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isWhitespace()) {
                val runStart = i
                while (i < text.length && text[i].isWhitespace()) i++
                // Leading whitespace is dropped; interior runs become one space; trailing is removed below.
                if (b.length > 0) b.append(' ', runStart, i)
                continue
            }
            b.append(fold(c), i, i + 1)
            i++
        }
        if (b.lastChar == ' ') b.dropLast()
        return b.build()
    }

    private fun fold(c: Char): Char = when (c) {
        '‘', '’', '‚', '‛' -> '\''
        '“', '”', '„', '‟' -> '"'
        else -> c.lowercaseChar()
    }
}
