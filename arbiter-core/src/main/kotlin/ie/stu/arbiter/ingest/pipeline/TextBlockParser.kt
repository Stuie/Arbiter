package ie.stu.arbiter.ingest.pipeline

/**
 * Turns plain or Markdown text into [Block]s (decision 0201).
 *
 * Both modes:
 * - Paragraphs are runs of non-blank lines; line breaks inside a paragraph are kept; trailing whitespace is
 *   removed from every line.
 * - A line that is only a scene-break marker ([isSceneBreakLine]: `***`, `* * *`, `---`, `___`, `#`, `⁂`, `§`,
 *   …) is a scene break, even without blank lines around it.
 *
 * Markdown mode adds:
 * - ATX headings (`#` to `######` followed by a space) become heading blocks without their markers;
 * - block-quote markers (`>`) are removed and leading indentation is trimmed from every line;
 * - lines inside a fenced code block are kept as written.
 *
 * Setext headings (a line underlined with `===`) are not recognised; a `---` line is a scene break.
 */
object TextBlockParser {

    private val ATX = Regex("""^ {0,3}(#{1,6})(?:[ \t]+(.*?))?(?:[ \t]+#+)?[ \t]*$""")
    private val SCENE_BREAK_LINE = Regex("""^[ \t]*(?:(?:[*_\-•·~][ \t]*){3,}|#|⁂|§|\*)[ \t]*$""")
    private val QUOTE_MARKERS = Regex("""^(?:[ \t]*>[ \t]?)+""")
    private val FRONT_MATTER = Regex("""\A---[ \t]*\n(?:.*?\n)?(?:---|\.\.\.)[ \t]*(?:\n|\z)""", RegexOption.DOT_MATCHES_ALL)

    /** True if [line] is nothing but a scene-break marker. */
    fun isSceneBreakLine(line: String): Boolean = SCENE_BREAK_LINE.matches(line)

    /**
     * The level and text of an ATX heading line, or null when [line] is not one (an empty heading such as `##`
     * is not a heading; a lone `#` is a scene break).
     */
    fun atxHeading(line: String): Pair<Int, String>? {
        if (isSceneBreakLine(line)) return null
        val match = ATX.matchEntire(line) ?: return null
        val text = match.groupValues[2].trim()
        if (text.isEmpty()) return null
        return match.groupValues[1].length to text
    }

    /** [text] without a leading YAML front-matter block (`---` … `---` or `...`). */
    fun stripFrontMatter(text: String): String = FRONT_MATTER.find(text)?.let { text.substring(it.range.last + 1) } ?: text

    /** Parses [text] (line endings already `\n`) into blocks. */
    fun parse(text: String, markdown: Boolean): List<Block> = parseLines(text.split('\n'), markdown)

    /** Parses [lines] into blocks. */
    fun parseLines(lines: List<String>, markdown: Boolean): List<Block> {
        val blocks = ArrayList<Block>()
        val paragraph = ArrayList<String>()
        fun flush() {
            if (paragraph.isNotEmpty()) {
                blocks += Block(BlockKind.PARAGRAPH, paragraph.joinToString("\n"))
                paragraph.clear()
            }
        }
        var inFence = false
        for (raw in lines) {
            val line = raw.trimEnd()
            if (markdown && line.trimStart().startsWith("```")) {
                flush()
                inFence = !inFence
                continue
            }
            if (inFence) {
                if (line.isNotBlank()) paragraph += line
                continue
            }
            if (line.isBlank()) {
                flush()
                continue
            }
            if (isSceneBreakLine(line)) {
                flush()
                blocks += Block.sceneBreak()
                continue
            }
            if (markdown) {
                val heading = atxHeading(line)
                if (heading != null) {
                    flush()
                    blocks += Block(BlockKind.HEADING, heading.second, level = heading.first)
                    continue
                }
                val unquoted = QUOTE_MARKERS.replace(line, "").trim()
                if (unquoted.isEmpty()) {
                    flush()
                    continue
                }
                paragraph += unquoted
            } else {
                paragraph += line
            }
        }
        flush()
        return blocks
    }
}
