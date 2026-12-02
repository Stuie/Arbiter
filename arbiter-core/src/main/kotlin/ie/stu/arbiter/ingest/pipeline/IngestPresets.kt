package ie.stu.arbiter.ingest.pipeline

import ie.stu.arbiter.project.IngestPreset
import ie.stu.arbiter.project.IngestRule

/**
 * The rules each built-in preset contributes (decision 0202). They run before the rules in `arbiter.yaml`.
 *
 * Structural reading is not part of a preset: the Neo reader always removes ghost paragraphs and turns
 * placeholder and footnote marks into notes, and the Word reader always reads tracked insertions as text and
 * comments and footnotes as notes. The presets add cleaning on top.
 */
object IngestPresets {

    /**
     * `neo`: drop ghost paragraphs (unwritten outline-card notes), placeholder flags, footnote markers and old
     * darling anchors. Scene breaks (`p.scene-break`) are recognised by the reader. These element rules repeat what
     * the Neo reader already does structurally, so they also protect Neo HTML read with `preset: neo` elsewhere.
     */
    val NEO: List<IngestRule> = listOf(
        IngestRule.DropElements("p.ghost, .ghost"),
        IngestRule.DropElements("span.ph-mark, .ph-mark"),
        IngestRule.DropElements("span.fn, .fn"),
        IngestRule.DropElements(".darling-anchor"),
    )

    /**
     * `markdown`: HTML comments and Obsidian `%%` comments out (across paragraphs), `[//]: #` comment lines out,
     * images out, links and inline code reduced to their text, footnote references and definitions out, emphasis
     * markers removed (the words stay), backslash escapes resolved. YAML front matter is stripped and Markdown
     * block syntax (headings, scene breaks, block quotes) read by the text reader when this preset is active.
     */
    val MARKDOWN: List<IngestRule> = listOf(
        IngestRule.DropBetween("<!--", "-->"),
        IngestRule.DropBetween("%%", "%%"),
        IngestRule.Replace("""(?m)^\[[^\]\n]*\]:[ \t]*(?:#|<>)(?:[ \t].*)?$""", ""),
        IngestRule.DropBlocksMatching("""^\[\^[^\]\s]+\]:"""),
        IngestRule.Replace("""!\[[^\]\n]*\]\([^)\n]*\)""", ""),
        IngestRule.Replace("""\[\^[^\]\s]+\]""", ""),
        IngestRule.Replace("""\[([^\]\n]+)\]\([^)\n]*\)""", "$1"),
        IngestRule.Replace("""`([^`\n]+)`""", "$1"),
        IngestRule.Replace("""(?<![\\*])\*\*(?=\S)(.+?)(?<=\S)\*\*""", "$1"),
        IngestRule.Replace("""(?<![\p{L}\p{N}\\_])__(?=\S)(.+?)(?<=\S)__(?![\p{L}\p{N}_])""", "$1"),
        IngestRule.Replace("""(?<![\\*])\*(?=[^\s*])(.+?)(?<=[^\s*\\])\*(?!\*)""", "$1"),
        IngestRule.Replace("""(?<![\p{L}\p{N}\\_])_(?=[^\s_])(.+?)(?<=[^\s_])_(?![\p{L}\p{N}_])""", "$1"),
        IngestRule.Replace("""\\([\\`*_{}\[\]()#+\-.!>~|%])""", "$1"),
        IngestRule.Replace("""(?m)\\$""", ""),
    )

    /**
     * `docx`: tracked deletions out (the reader marks them as `del`), hidden text (`w:vanish`) out. Insertions
     * are kept; comments and footnotes are never part of the body text (they become notes).
     */
    val DOCX: List<IngestRule> = listOf(
        IngestRule.DropElements("del"),
        IngestRule.DropElements("span.hidden"),
    )

    /** The preset's rules; empty for `plain` and `none`. */
    fun rulesFor(preset: IngestPreset): List<IngestRule> = when (preset) {
        IngestPreset.NEO -> NEO
        IngestPreset.MARKDOWN -> MARKDOWN
        IngestPreset.DOCX -> DOCX
        IngestPreset.PLAIN, IngestPreset.NONE -> emptyList()
        IngestPreset.AUTO -> throw IllegalArgumentException("resolve the AUTO preset before asking for its rules")
    }
}
