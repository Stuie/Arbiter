package ie.stu.arbiter.ingest.pipeline

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Turns an HTML element tree (Neo chapter HTML, a Word document converted to HTML-like elements) into [Block]s
 * (decision 0201).
 *
 * - `p`, `li`, `td`, `dd`, `pre`, a `div` without block children, and similar leaf blocks become paragraphs;
 *   `h1`–`h6` become headings (level from the tag, or a `data-level` attribute when present).
 * - Containers (`div`, `blockquote`, lists, tables, `section`, …) are descended into; loose text and inline
 *   elements between blocks form paragraphs of their own.
 * - `hr`, elements matching [sceneBreakSelector], and paragraphs whose whole text is a scene-break marker become
 *   scene breaks.
 * - Inside a block, whitespace runs collapse to one space as in HTML (non-breaking spaces are kept), `br` is a
 *   line break, and every line is trimmed. Elements matching [preformattedSelector] keep their spaces.
 *
 * @param sceneBreakSelector CSS selector for scene-break elements, or null.
 * @param preformattedSelector CSS selector for blocks whose whitespace is significant.
 */
class HtmlBlockExtractor(
    private val sceneBreakSelector: String? = null,
    private val preformattedSelector: String = "pre",
) {
    /** Appends the blocks of [container]'s children to [out], all assigned to [section]. */
    fun extractChildren(container: Element, section: Int?, out: MutableList<Block>) {
        val inline = ArrayList<Node>()
        fun flushInline() {
            if (inline.isEmpty()) return
            val text = inlineText(inline, preformatted = false)
            inline.clear()
            addParagraph(text, section, preformatted = false, out)
        }
        for (child in container.childNodes()) {
            if (child is Element && isBlockLevel(child)) {
                flushInline()
                extractElement(child, section, out)
            } else if (child is TextNode || child is Element) {
                inline += child
            }
        }
        flushInline()
    }

    /** Appends the blocks of [element] itself to [out], assigned to [section]. */
    fun extractElement(element: Element, section: Int?, out: MutableList<Block>) {
        val tag = element.normalName()
        when {
            tag == "hr" || isSceneBreak(element) -> out += Block.sceneBreak(section)
            tag in HEADINGS -> {
                val level = element.attr("data-level").toIntOrNull() ?: tag.substring(1).toInt()
                val text = inlineText(element.childNodes(), preformatted = false)
                if (text.isNotBlank()) out += Block(BlockKind.HEADING, text, level = level.coerceIn(1, 6), section = section)
            }
            tag in CONTAINERS && element.children().any { isBlockLevel(it) } -> extractChildren(element, section, out)
            isBlockLevel(element) -> {
                val preformatted = element.`is`(preformattedSelector)
                addParagraph(inlineText(element.childNodes(), preformatted), section, preformatted, out)
            }
            else -> addParagraph(inlineText(listOf(element), preformatted = false), section, preformatted = false, out)
        }
    }

    /** Text of a loose run of nodes outside any block element (a top-level text node, say). */
    fun looseText(nodes: List<Node>): String = inlineText(nodes, preformatted = false)

    private fun addParagraph(text: String, section: Int?, preformatted: Boolean, out: MutableList<Block>) {
        if (NoteAnchors.strip(text).isBlank()) {
            if (NoteAnchors.hasAnchors(text)) out += Block(BlockKind.PARAGRAPH, text, section = section)
            return
        }
        if (TextBlockParser.isSceneBreakLine(NoteAnchors.strip(text)) && !NoteAnchors.hasAnchors(text)) {
            out += Block.sceneBreak(section)
            return
        }
        out += Block(BlockKind.PARAGRAPH, text, section = section, preformatted = preformatted)
    }

    private fun isSceneBreak(element: Element): Boolean =
        sceneBreakSelector != null && element.`is`(sceneBreakSelector)

    private fun inlineText(nodes: List<Node>, preformatted: Boolean): String {
        val sb = StringBuilder()
        for (node in nodes) appendInline(node, preformatted, sb)
        return tidyLines(sb.toString(), preformatted)
    }

    private fun appendInline(node: Node, preformatted: Boolean, sb: StringBuilder) {
        when (node) {
            is TextNode -> {
                val text = node.wholeText.replace("\r\n", "\n").replace('\r', '\n')
                if (preformatted) sb.append(text) else appendCollapsed(text, sb)
            }
            is Element -> {
                val tag = node.normalName()
                when {
                    tag == "br" -> sb.append('\n')
                    tag in SKIPPED -> Unit
                    else -> {
                        val block = isBlockLevel(node)
                        if (block && sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
                        val pre = preformatted || node.`is`(preformattedSelector)
                        for (child in node.childNodes()) appendInline(child, pre, sb)
                        if (block && sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
                    }
                }
            }
        }
    }

    private fun appendCollapsed(text: String, sb: StringBuilder) {
        for (c in text) {
            if (c == ' ' || c == '\t' || c == '\n' || c == '\u000C') {
                if (sb.isNotEmpty() && sb.last() != ' ' && sb.last() != '\n') sb.append(' ')
            } else {
                sb.append(c)
            }
        }
    }

    private fun tidyLines(text: String, preformatted: Boolean): String =
        text.split('\n')
            .map { if (preformatted) it.trimEnd() else it.trim(' ', '\t') }
            .dropWhile { it.isEmpty() }
            .dropLastWhile { it.isEmpty() }
            .joinToString("\n")

    private fun isBlockLevel(element: Element): Boolean = element.normalName() in BLOCKS

    private companion object {
        val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
        val CONTAINERS = setOf(
            "div", "section", "article", "main", "header", "footer", "aside", "nav", "blockquote", "ul", "ol",
            "dl", "table", "thead", "tbody", "tfoot", "tr", "figure", "body", "li", "td", "th",
        )
        val BLOCKS = CONTAINERS + HEADINGS + setOf("p", "pre", "dd", "dt", "hr", "figcaption", "caption", "address")
        val SKIPPED = setOf("script", "style", "head", "title", "template")
    }
}
