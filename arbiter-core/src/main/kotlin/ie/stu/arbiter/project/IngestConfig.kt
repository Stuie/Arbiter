package ie.stu.arbiter.project

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * How source text is cleaned before verification (plan §2.3, §3; finding F24).
 *
 * Rules run in two stages, each in list order with the preset's rules first and then [rules]:
 * 1. **Element rules** ([IngestRule.DropElements]) on the DOM of HTML-based sources (Neo chapter HTML, `.docx`
 *    converted to HTML-like blocks), before blocks are extracted. Ignored for other sources (the pipeline may
 *    add a chapter warning saying so).
 * 2. **Text rules** ([IngestRule.DropBlocksMatching], [IngestRule.DropBetween], [IngestRule.Replace]) on the
 *    extracted blocks of every source. Blocks left empty are dropped.
 *
 * @property preset the built-in rule set to start from.
 * @property rules extra rules appended after the preset's rules.
 */
@Serializable
data class IngestConfig(
    val preset: IngestPreset = IngestPreset.AUTO,
    val rules: List<IngestRule> = emptyList(),
)

/** Built-in ingest rule sets (implemented by the ING workstream). */
@Serializable
enum class IngestPreset {
    /** Chosen by source type; see [resolveFor]. */
    @SerialName("auto")
    AUTO,

    /** Neo HTML: drop ghost paragraphs and placeholder marks, keep scene breaks (decision 0006). */
    @SerialName("neo")
    NEO,

    /** Markdown: strip front matter, comments and markup, keep the words. */
    @SerialName("markdown")
    MARKDOWN,

    /** Plain text: take the text as written (no Markdown processing). */
    @SerialName("plain")
    PLAIN,

    /** Word: tracked deletions out, insertions in, comments and footnotes out. */
    @SerialName("docx")
    DOCX,

    /** No preset rules at all; only [IngestConfig.rules] apply. */
    @SerialName("none")
    NONE;

    /**
     * The concrete preset for [source]: this preset unless it is [AUTO], in which case `neo` → [NEO],
     * `docx` → [DOCX], `.txt` files → [PLAIN], everything else (`.md` files, `markdown`, `folder`) → [MARKDOWN].
     */
    fun resolveFor(source: SourceConfig): IngestPreset {
        if (this != AUTO) return this
        return when (source.type) {
            SourceType.NEO -> NEO
            SourceType.DOCX -> DOCX
            SourceType.FILE, SourceType.MARKDOWN ->
                if (source.path.endsWith(".txt", ignoreCase = true)) PLAIN else MARKDOWN
            SourceType.FOLDER -> MARKDOWN
        }
    }
}

/**
 * One configurable ingest rule. In YAML each rule is a map with a `type` key naming the rule.
 *
 * Patterns are Java/Kotlin regular expressions (use `(?i)` for case-insensitive matching); [ProjectConfigParser]
 * checks that every pattern compiles and every selector parses.
 */
@Serializable
sealed interface IngestRule {
    /** True for stage-1 (DOM) rules, false for stage-2 (text) rules. */
    val isElementRule: Boolean

    /**
     * `drop-elements`: remove every element matching the jsoup CSS [selector] (block or inline) together with
     * its text. Stage 1; HTML-based sources only. Example: `selector: "p.ghost, span.ph-mark"`.
     */
    @Serializable
    @SerialName("drop-elements")
    data class DropElements(val selector: String) : IngestRule {
        override val isElementRule: Boolean get() = true
    }

    /**
     * `drop-blocks-matching`: drop every block (paragraph or heading) whose text contains a match of [pattern]
     * (`Regex.containsMatchIn`; anchor with `^`/`$` to match whole blocks). Example: `pattern: "^TK\\b"`.
     */
    @Serializable
    @SerialName("drop-blocks-matching")
    data class DropBlocksMatching(val pattern: String) : IngestRule {
        override val isElementRule: Boolean get() = false
    }

    /**
     * `drop-between`: remove everything from each literal [start] marker through the next literal [end]
     * marker, inclusive, even across blocks ([start] and [end] may be equal, e.g. Obsidian `%%`). An unmatched
     * [start] removes nothing and adds a chapter warning.
     */
    @Serializable
    @SerialName("drop-between")
    data class DropBetween(val start: String, val end: String) : IngestRule {
        override val isElementRule: Boolean get() = false
    }

    /**
     * `replace`: in each block, replace every match of [pattern] with [replacement] (YAML key `with`; Java
     * `Matcher.replaceAll` syntax, `$1` refers to group 1). An empty replacement deletes the match.
     */
    @Serializable
    @SerialName("replace")
    data class Replace(
        val pattern: String,
        @SerialName("with") val replacement: String = "",
    ) : IngestRule {
        override val isElementRule: Boolean get() = false

        /**
         * Why [replacement] cannot be used with [pattern], or null when it can (or when [pattern] itself is not a
         * valid regex, which is reported separately).
         *
         * A group the pattern does not have (`$5`), a `$` with no group after it, or a trailing `\` would
         * otherwise only fail when a chapter is read (decision 0903). The check runs the replacement against an
         * always-matching variant of [pattern] with the same groups.
         */
        fun replacementProblem(): String? {
            val probe = try {
                // The empty alternative always matches; the newline ends a `#` comment under the (?x) flag.
                Regex("(?:$pattern\n)|").toPattern().matcher("")
            } catch (e: IllegalArgumentException) {
                return null
            }
            if (!probe.find()) return null
            return try {
                probe.appendReplacement(StringBuilder(), replacement)
                null
            } catch (e: IllegalArgumentException) {
                e.message?.lineSequence()?.firstOrNull() ?: "invalid replacement"
            } catch (e: IndexOutOfBoundsException) {
                e.message?.lineSequence()?.firstOrNull() ?: "it refers to a group the pattern does not have"
            }
        }
    }
}
