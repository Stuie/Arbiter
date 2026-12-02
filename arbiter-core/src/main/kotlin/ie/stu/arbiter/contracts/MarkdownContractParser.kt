package ie.stu.arbiter.contracts

import com.charleskorn.kaml.YamlException
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlNull
import com.charleskorn.kaml.YamlScalar
import ie.stu.arbiter.ContractParseException
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractFormat
import ie.stu.arbiter.model.ContractOrigin
import ie.stu.arbiter.model.ContractPath

/**
 * Parses Markdown checklist contract files (plan §4 CON item 2, finding F25; decision 0302):
 *
 * ```markdown
 * ---
 * chapter: ch-musykuvn-8x5a
 * ---
 * ## Must establish
 * - Renick's name
 * - trait: stubborn but fair
 * ## Must occur
 * - [ ] Renick finds the forged letter
 * ```
 *
 * - Optional YAML front matter between `---` lines; its `chapter:` key is the [ChapterDeclaration].
 * - A heading whose text names a category (case- and punctuation-insensitive: `Must not`, `must_not`,
 *   `MUST NOT:`) starts that category. Deeper headings inside it become path segments, like YAML map keys.
 *   Headings named `chapter`, `title`, `meta` or `notes` start a section that is ignored. Any other heading is
 *   skipped with a WARNING (did-you-mean), and so are its items; the first heading may instead be a document
 *   title.
 * - Each top-level list item (`-`, `*`, `+` or `1.`) is one contract at `<category>[index]`, exactly like an
 *   item of a YAML list, so equivalent `.md` and `.yaml` files give equal contracts. Checkbox markers (`[ ]`,
 *   `[x]`) are stripped. A leading single-word `key:` becomes a path segment: `- trait: stubborn` is
 *   `must_establish[1].trait` with description `stubborn`, like the YAML item `- trait: stubborn`.
 * - Nested list items are details of their parent: the description becomes `parent: detail one; detail two`.
 * - Text that is not a list item inside a category is ignored with a WARNING. HTML comments and fenced code
 *   blocks are ignored silently. Empty items are skipped with a WARNING.
 *
 * Each contract's [ContractOrigin] records the file and the 1-based line of its list item.
 */
object MarkdownContractParser {

    private val LINE_BREAK = Regex("\r\n|\r|\n")
    private val HTML_COMMENT = Regex("<!--[\\s\\S]*?-->")

    /**
     * Parses [text] and returns just the contracts, dropping warnings. Prefer [read], which never throws and keeps
     * the warnings.
     *
     * @throws ContractParseException if the front matter is malformed.
     */
    fun parse(text: String, file: String? = null): List<Contract> {
        val content = read(text, file)
        if (!content.usable) {
            val error = content.errors.first()
            val where = if (file != null) " in $file" else ""
            throw ContractParseException("${error.message}$where", null, file, error.line)
        }
        return content.contracts
    }

    /**
     * Reads a Markdown checklist without throwing: malformed front matter becomes an unusable
     * [ContractFileContent] with a [Severity.ERROR] warning.
     *
     * @param text the file content.
     * @param file display path of the file, recorded in origins and warnings.
     */
    fun read(text: String, file: String? = null): ContractFileContent {
        val lines = text.removePrefix("﻿").split(LINE_BREAK)
        val warnings = ArrayList<ContractWarning>()
        var bodyStart = 0
        var chapter: ChapterDeclaration? = null

        if (lines.isNotEmpty() && lines[0].trimEnd() == "---") {
            val end = (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" || lines[it].trimEnd() == "..." }
            if (end == null) {
                warnings += ContractWarning(
                    "Front matter opened on line 1 is never closed with '---'; reading the file as plain Markdown",
                    Severity.WARNING, file, 1,
                )
            } else {
                val frontMatter = FrontMatter(file, lineOffset = 1)
                val ok = frontMatter.parse(lines.subList(1, end).joinToString("\n"))
                if (!ok) {
                    return ContractFileContent.failure(frontMatter.warnings.first(), ContractFiles.sniffChapter(text, markdown = true))
                }
                chapter = frontMatter.chapter
                warnings += frontMatter.warnings
                bodyStart = end + 1
            }
        }

        val body = lines.subList(bodyStart, lines.size).joinToString("\n")
            .replace(HTML_COMMENT) { match -> "\n".repeat(match.value.count { it == '\n' }) }
        val parser = BodyParser(file)
        body.split("\n").forEachIndexed { index, line -> parser.line(line, bodyStart + index + 1) }
        parser.finish()

        val (contracts, duplicates) = ContractMerger.dedupe(parser.contracts)
        return ContractFileContent(chapter, contracts, warnings + parser.warnings + duplicates)
    }

    /** Reads YAML front matter: `chapter:` is the declaration, reserved keys are ignored, typos get a hint. */
    private class FrontMatter(private val file: String?, private val lineOffset: Int) {
        var chapter: ChapterDeclaration? = null
        val warnings = ArrayList<ContractWarning>()

        /** False when the front matter is malformed ([warnings] then starts with the ERROR). */
        fun parse(yaml: String): Boolean {
            val root: YamlNode? = try {
                YamlContractParser.parseRoot(yaml)
            } catch (e: YamlException) {
                warnings += ContractWarning("Malformed front matter: ${e.message}", Severity.ERROR, file, e.line + lineOffset)
                return false
            } catch (e: Exception) {
                warnings += ContractWarning("Malformed front matter: ${e.message}", Severity.ERROR, file, lineOffset + 1)
                return false
            }
            if (root == null || root is YamlNull) return true
            if (root !is YamlMap) {
                warnings += ContractWarning(
                    "Front matter must be 'key: value' lines", Severity.ERROR, file, root.location.line + lineOffset,
                )
                return false
            }
            for ((keyNode, value) in root.entries) {
                val key = keyNode.content
                val line = keyNode.location.line + lineOffset
                when {
                    ContractKeys.isChapterKey(key) -> {
                        if (value is YamlScalar && value.content.isNotBlank()) {
                            chapter = ChapterDeclaration(value.content.trim(), value.location.line + lineOffset)
                        } else {
                            val problem = if (value is YamlNull || value is YamlScalar) "is empty"
                            else "must be a single chapter id, order number or title"
                            warnings += ContractWarning(
                                "'chapter:' $problem; the file declares no chapter", Severity.WARNING, file, line,
                            )
                        }
                    }
                    ContractKeys.isReserved(key) -> Unit
                    // Other front matter keys belong to other tools (tags, aliases, ...); only flag likely typos.
                    else -> ContractKeys.suggest(key, ContractKeys.RESERVED_KEYS)?.let { suggestion ->
                        warnings += ContractWarning(
                            "Unknown front matter key '$key' ignored; did you mean '$suggestion'?",
                            Severity.WARNING, file, line,
                        )
                    }
                }
            }
            return true
        }
    }

    /** Line-by-line state machine over the Markdown body. */
    private class BodyParser(private val file: String?) {
        val contracts = ArrayList<Contract>()
        val warnings = ArrayList<ContractWarning>()

        private var category: ContractCategory? = null
        private var categoryLevel = 0
        private val subKeys = ArrayList<Pair<Int, String>>()   // (heading level, path segment)
        private var ignoreLevel: Int? = null                    // inside an ignored heading's section
        private var headings = 0
        private val counters = HashMap<String, Int>()
        private var item: Item? = null
        private var afterBlank = true
        private var strayWarned = false
        private var orphanWarned = false
        private var fence: String? = null

        /** A list item being collected; [listPath] null means it is skipped. */
        private class Item(val line: Int, val indent: Int, val listPath: String?, val category: ContractCategory?, text: String) {
            val text = StringBuilder(text)
            val details = ArrayList<StringBuilder>()
        }

        fun line(raw: String, lineNo: Int) {
            val openFence = fence
            if (openFence != null) {
                val trimmed = raw.trim()
                if (trimmed.startsWith(openFence) && trimmed.all { it == openFence[0] }) fence = null
                return
            }
            if (raw.isBlank()) {
                afterBlank = true
                strayWarned = false
                return
            }
            FENCE.matchEntire(raw)?.let {
                finishItem()
                fence = it.groupValues[1]
                afterBlank = false
                return
            }
            HEADING.matchEntire(raw)?.let {
                finishItem()
                heading(it.groupValues[1].length, it.groupValues[2].trim(), lineNo)
                afterBlank = false
                strayWarned = false
                return
            }
            if (THEMATIC_BREAK.matches(raw)) {
                finishItem()
                afterBlank = false
                return
            }
            BULLET.matchEntire(raw)?.let {
                bullet(indentOf(it.groupValues[1]), it.groupValues[3], lineNo)
                afterBlank = false
                strayWarned = false
                return
            }
            text(raw, lineNo)
            afterBlank = false
        }

        fun finish() = finishItem()

        private fun heading(level: Int, text: String, lineNo: Int) {
            headings++
            orphanWarned = false
            val ignoring = ignoreLevel
            if (ignoring != null && level > ignoring) return
            ignoreLevel = null

            val named = ContractKeys.category(text)
            if (named != null) {
                category = named
                categoryLevel = level
                subKeys.clear()
                return
            }
            if (category != null && level <= categoryLevel) {
                category = null
                subKeys.clear()
            }
            if (ContractKeys.isReserved(text)) {
                ignoreLevel = level
                return
            }
            if (category != null) {
                while (subKeys.isNotEmpty() && subKeys.last().first >= level) subKeys.removeAt(subKeys.lastIndex)
                if (ContractKeys.hasName(text)) {
                    subKeys += level to ContractKeys.segment(text)
                } else {
                    warn("Heading '$text' has no letters or digits; its items stay in the enclosing list", Severity.WARNING, lineNo)
                }
                return
            }
            val suggestion = ContractKeys.suggest(text, ContractKeys.CATEGORY_KEYS + ContractKeys.RESERVED_KEYS)
            if (headings == 1 && suggestion == null) return   // a document title
            warn(ContractKeys.unknownNameMessage("heading", text) + " Its list items are ignored too.", Severity.WARNING, lineNo)
            ignoreLevel = level
        }

        private fun bullet(indent: Int, content: String, lineNo: Int) {
            val current = item
            if (current != null && indent > current.indent) {
                current.details += StringBuilder(stripCheckbox(content).trim())
                return
            }
            finishItem()
            val cat = category
            if (ignoreLevel != null || cat == null) {
                if (ignoreLevel == null && !orphanWarned) {
                    warn("List item outside any contract category heading ignored", Severity.WARNING, lineNo)
                    orphanWarned = true
                }
                item = Item(lineNo, indent, null, null, "")
                return
            }
            val listPath = (listOf(cat.key) + subKeys.map { it.second }).joinToString(".")
            item = Item(lineNo, indent, listPath, cat, stripCheckbox(content).trim())
        }

        private fun text(raw: String, lineNo: Int) {
            val current = item
            if (current != null && (!afterBlank || indentOf(raw.takeWhile { it == ' ' || it == '\t' }) > current.indent)) {
                val target = current.details.lastOrNull() ?: current.text
                if (target.isNotEmpty()) target.append(' ')
                target.append(raw.trim())
                return
            }
            finishItem()
            if (category != null && ignoreLevel == null && !strayWarned) {
                warn("Text that is not a list item ignored (each contract is one list item)", Severity.WARNING, lineNo)
                strayWarned = true
            }
        }

        private fun finishItem() {
            val current = item ?: return
            item = null
            val listPath = current.listPath ?: return
            val category = current.category ?: return
            val index = counters.getOrDefault(listPath, 0)
            counters[listPath] = index + 1

            val (key, value) = splitKey(current.text.toString().trim())
            val details = current.details.map { it.toString().trim() }.filter { it.isNotEmpty() }
            val description = when {
                details.isEmpty() -> value
                value.isEmpty() -> details.joinToString("; ")
                else -> value.trimEnd().removeSuffix(":").trimEnd() + ": " + details.joinToString("; ")
            }
            val path = if (key != null) "$listPath[$index].$key" else "$listPath[$index]"
            if (description.isBlank()) {
                warn("Empty contract '$path' ignored", Severity.WARNING, current.line)
                return
            }
            contracts += Contract(
                path = ContractPath(path),
                description = description,
                category = category,
                origin = ContractOrigin(ContractFormat.MARKDOWN, file, current.line),
            )
        }

        private fun warn(message: String, severity: Severity, line: Int) {
            warnings += ContractWarning(message, severity, file, line)
        }
    }

    private val FENCE = Regex("^ {0,3}(`{3,}|~{3,}).*$")
    private val HEADING = Regex("^ {0,3}(#{1,6})(?:[ \\t]+(.*?))??(?:[ \\t]+#+)?[ \\t]*$")
    private val THEMATIC_BREAK = Regex("^ {0,3}([-*_])[ \\t]*(?:\\1[ \\t]*){2,}$")
    private val BULLET = Regex("^([ \\t]*)([-*+]|\\d{1,9}[.)])(?:[ \\t]+(.*))?$")
    private val CHECKBOX = Regex("^\\[[ xX]](?:[ \\t]+|$)")
    private val KEY = Regex("^[\\p{L}\\p{N}_][\\p{L}\\p{N}_'’-]{0,39}$")
    private val EMPHASIS = Regex("^(\\*\\*|__|\\*|_)")

    private fun stripCheckbox(content: String): String = content.replaceFirst(CHECKBOX, "")

    private fun indentOf(whitespace: String): Int = whitespace.sumOf { if (it == '\t') 4 else 1 }

    /**
     * Splits a leading single-word `key:` from an item: `trait: stubborn` gives (`trait`, `stubborn`). The key may
     * be wrapped in emphasis (`**trait**:` or `**trait:**`). The colon must end the text or be followed by
     * whitespace, so `http://…` and `10:30` are not keys. Returns (null, text) when there is no key.
     */
    private fun splitKey(text: String): Pair<String?, String> {
        val colon = text.indexOf(':')
        if (colon <= 0) return null to text
        var rest = text.substring(colon + 1)
        EMPHASIS.find(rest)?.let { rest = rest.substring(it.value.length) }
        if (rest.isNotEmpty() && !rest[0].isWhitespace()) return null to text
        val key = text.substring(0, colon).trim().trim('*', '_').trim()
        if (!KEY.matches(key) || key.none { it.isLetter() }) return null to text
        return ContractKeys.segment(key) to rest.trim()
    }
}
