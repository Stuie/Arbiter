package ie.stu.arbiter.ingest.pipeline

/**
 * Inline anchors that mark where a note (a Neo placeholder, a footnote, a Word comment) sat in a block's text,
 * so the note's position survives the text rules and rendering (decision 0201).
 *
 * An anchor is one code point from Supplementary Private Use Area-A: `U+F0000 + noteIndex`. Readers only insert
 * anchors when the source text contains no code point from that plane ([canAnchor]), so an anchor is never
 * confused with the author's own characters. The renderer removes every anchor and records its offset.
 */
object NoteAnchors {
    private const val BASE: Int = 0xF0000
    private const val PLANE_END: Int = 0xFFFFF

    /** Highest note index that can be anchored. */
    const val MAX_INDEX: Int = 0xFFFD

    /** The anchor text for note [index]. */
    fun anchor(index: Int): String {
        require(index in 0..MAX_INDEX) { "note index $index cannot be anchored" }
        return String(Character.toChars(BASE + index))
    }

    /** The note index of anchor code point [cp], or -1 if [cp] is not an anchor. */
    fun indexOf(cp: Int): Int = if (cp in BASE..BASE + MAX_INDEX) cp - BASE else -1

    /** True if [raw] holds no code point from the anchor plane, so anchors can be inserted safely. */
    fun canAnchor(raw: String): Boolean = raw.codePoints().noneMatch { it in BASE..PLANE_END }

    /** True if [text] contains at least one anchor. */
    fun hasAnchors(text: String): Boolean = text.codePoints().anyMatch { indexOf(it) >= 0 }

    /** [text] with every anchor removed. */
    fun strip(text: String): String {
        if (!hasAnchors(text)) return text
        val sb = StringBuilder(text.length)
        text.codePoints().forEach { if (indexOf(it) < 0) sb.appendCodePoint(it) }
        return sb.toString()
    }

    /** Only the anchors of [text], in order (used to keep anchors of text a rule removes). */
    fun only(text: String): String {
        val sb = StringBuilder()
        text.codePoints().forEach { if (indexOf(it) >= 0) sb.appendCodePoint(it) }
        return sb.toString()
    }
}
