package ie.stu.arbiter.model

import kotlinx.serialization.Serializable

/**
 * A half-open character range `[start, end)` into a string, in UTF-16 code units (Kotlin `String` indices).
 *
 * Unless stated otherwise a span points into `ManuscriptChapter.text`, the cleaned chapter text, so a GUI can
 * highlight evidence and sections exactly.
 *
 * @property start inclusive start index, `>= 0`.
 * @property end exclusive end index, `>= start`.
 */
@Serializable
data class TextSpan(val start: Int, val end: Int) {
    init {
        require(start >= 0) { "TextSpan start must be >= 0 but was $start" }
        require(end >= start) { "TextSpan end ($end) must be >= start ($start)" }
    }

    /** Number of characters covered. */
    val length: Int get() = end - start

    /** True when the span covers no characters. */
    fun isEmpty(): Boolean = start == end

    /** True when [other] lies entirely within this span. */
    operator fun contains(other: TextSpan): Boolean = other.start >= start && other.end <= end

    /** The covered substring of [text]. Throws [IndexOutOfBoundsException] if the span exceeds [text]. */
    fun substringOf(text: String): String = text.substring(start, end)

    override fun toString(): String = "[$start, $end)"
}
