package ie.stu.arbiter.text

import ie.stu.arbiter.model.TextSpan

/**
 * Produces a normalized form of a text for **matching and hashing only** (decision 0007): the model is always
 * sent the author's original typography.
 *
 * Implementations must be pure and deterministic (the same input always yields the same output, on every
 * platform and run), because normalized text is hashed for cache keys. They must also be offset-preserving:
 * the returned [NormalizedText] maps every normalized character back to the original.
 */
interface TextNormalizer {
    /** Normalizes [text]; see [NormalizedText] for the offset-map contract. */
    fun normalize(text: String): NormalizedText
}

/**
 * Locates quotes the model cited in a chapter text.
 */
interface QuoteLocator {
    /**
     * Locate a (possibly imperfectly typed) quote in [text]; span is in ORIGINAL [text] coordinates.
     *
     * Returns the first acceptable match, or null when the quote cannot be found or is blank. The returned span
     * is non-empty and lies within `0..text.length`.
     */
    fun locate(quote: String, text: String): TextSpan?
}

/**
 * A normalized form of [original] plus a map from every normalized character back to the original range it
 * came from.
 *
 * Each normalized index `i` has an original source range `[originalStart(i), originalEnd(i))`:
 * - a 1:1 mapping (`a` → `a`) has a range of length 1;
 * - a contraction (`--` → `-`, a whitespace run → one space) maps the single output char to the whole input run;
 * - an expansion (`…` → `...`, `ﬁ` → `fi`) maps every output char to the same single input char;
 * - characters dropped entirely (zero-width space, BOM, soft hyphen) are covered by no normalized index.
 *
 * Invariants (checked on construction): both arrays have one entry per normalized char;
 * `0 <= start <= end <= original.length` for every entry; starts and ends are each non-decreasing.
 *
 * Build instances with [Builder] (recommended) or the primary constructor.
 *
 * @property original the text that was normalized.
 * @property normalized the normalized text.
 */
class NormalizedText(
    val original: String,
    val normalized: String,
    originalStarts: IntArray,
    originalEnds: IntArray,
) {
    private val starts: IntArray = originalStarts.copyOf()
    private val ends: IntArray = originalEnds.copyOf()

    init {
        require(starts.size == normalized.length && ends.size == normalized.length) {
            "offset arrays (${starts.size}, ${ends.size}) must have one entry per normalized char (${normalized.length})"
        }
        for (i in starts.indices) {
            require(starts[i] in 0..ends[i] && ends[i] <= original.length) {
                "normalized index $i maps to invalid original range [${starts[i]}, ${ends[i]}) " +
                    "(original length ${original.length})"
            }
            if (i > 0) {
                require(starts[i] >= starts[i - 1] && ends[i] >= ends[i - 1]) {
                    "original ranges must be non-decreasing: index ${i - 1} -> [${starts[i - 1]}, ${ends[i - 1]}), " +
                        "index $i -> [${starts[i]}, ${ends[i]})"
                }
            }
        }
    }

    /** Length of [normalized]. */
    val length: Int get() = normalized.length

    /** Start (inclusive) of the original range that normalized index [normalizedIndex] came from. */
    fun originalStart(normalizedIndex: Int): Int = starts[normalizedIndex]

    /** End (exclusive) of the original range that normalized index [normalizedIndex] came from. */
    fun originalEnd(normalizedIndex: Int): Int = ends[normalizedIndex]

    /**
     * Maps a span of [normalized] to the span of [original] it came from.
     *
     * A non-empty span `[s, e)` maps to `[originalStart(s), originalEnd(e - 1))`, so it always covers whole
     * source runs (selecting one `.` of an expanded `…` yields the whole `…`). An empty span maps to an empty
     * span at the corresponding original position. The result always satisfies
     * `0 <= start <= end <= original.length`.
     *
     * @throws IllegalArgumentException if [span] does not lie within `0..normalized.length`.
     */
    fun toOriginal(span: TextSpan): TextSpan {
        require(span.end <= normalized.length) {
            "span $span is outside the normalized text (length ${normalized.length})"
        }
        if (span.isEmpty()) {
            val position = when {
                span.start < normalized.length -> starts[span.start]
                normalized.isNotEmpty() -> ends[normalized.length - 1]
                else -> 0
            }
            return TextSpan(position, position)
        }
        return TextSpan(starts[span.start], ends[span.end - 1])
    }

    override fun toString(): String = "NormalizedText(normalized=\"$normalized\")"

    /**
     * Incrementally builds a [NormalizedText] while scanning [original] left to right.
     *
     * ```kotlin
     * val b = NormalizedText.Builder(text)
     * b.append("...", originalStart = i, originalEnd = i + 1)   // "…" expanded
     * b.appendOriginal(i + 1, i + 5)                               // copied 1:1
     * val nt = b.build()
     * ```
     * Ranges passed to successive calls must be non-decreasing (as [NormalizedText] requires).
     */
    class Builder(private val original: String) {
        private val out = StringBuilder()
        private var starts = IntArray(maxOf(16, original.length))
        private var ends = IntArray(maxOf(16, original.length))

        /** Number of normalized chars appended so far. */
        val length: Int get() = out.length

        /** The last normalized char appended, or null if none. Handy for collapsing runs. */
        val lastChar: Char? get() = if (out.isEmpty()) null else out[out.length - 1]

        /** Appends [text], every char of which came from `original[originalStart, originalEnd)`. */
        fun append(text: CharSequence, originalStart: Int, originalEnd: Int): Builder {
            for (c in text) append(c, originalStart, originalEnd)
            return this
        }

        /** Appends [c], which came from `original[originalStart, originalEnd)`. */
        fun append(c: Char, originalStart: Int, originalEnd: Int): Builder {
            ensureCapacity(out.length + 1)
            starts[out.length] = originalStart
            ends[out.length] = originalEnd
            out.append(c)
            return this
        }

        /** Copies `original[originalStart, originalEnd)` unchanged, mapping each char 1:1. */
        fun appendOriginal(originalStart: Int, originalEnd: Int): Builder {
            for (i in originalStart until originalEnd) append(original[i], i, i + 1)
            return this
        }

        /**
         * Extends the original range of the last appended char to end at [originalEnd] (for example when a
         * following run of characters is collapsed into it). No-op when nothing has been appended.
         */
        fun extendLast(originalEnd: Int): Builder {
            if (out.isNotEmpty()) ends[out.length - 1] = maxOf(ends[out.length - 1], originalEnd)
            return this
        }

        /** Removes the last appended char (for example a trailing collapsed space). No-op when empty. */
        fun dropLast(): Builder {
            if (out.isNotEmpty()) out.setLength(out.length - 1)
            return this
        }

        /** Builds the [NormalizedText]; validates the invariants. */
        fun build(): NormalizedText =
            NormalizedText(original, out.toString(), starts.copyOf(out.length), ends.copyOf(out.length))

        private fun ensureCapacity(size: Int) {
            if (size > starts.size) {
                val newSize = maxOf(size, starts.size * 2)
                starts = starts.copyOf(newSize)
                ends = ends.copyOf(newSize)
            }
        }
    }

    companion object {
        /** A normalization that changes nothing (every char maps 1:1). */
        fun identity(text: String): NormalizedText = Builder(text).appendOriginal(0, text.length).build()
    }
}
