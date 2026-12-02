package ie.stu.arbiter.ingest.pipeline

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.AuthorNote
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.Section
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.project.IngestConfig
import ie.stu.arbiter.project.IngestPreset
import ie.stu.arbiter.project.IngestRule
import ie.stu.arbiter.project.SourceConfig
import org.jsoup.nodes.Element
import org.jsoup.select.Selector
import java.nio.file.Path
import java.util.regex.PatternSyntaxException

/**
 * The ingest pipeline (plan §2.3, finding F24; decision 0201): element rules on the DOM of HTML-based sources,
 * block extraction (by the source's reader), text rules on the blocks, and rendering to a [ManuscriptChapter].
 *
 * Rules run in order: the [preset]'s rules ([IngestPresets]) first, then [userRules]. Element rules
 * ([IngestRule.DropElements]) apply only to HTML-based sources (Neo, Word); text rules apply to every source:
 * - `drop-blocks-matching` drops each paragraph or heading whose text contains a match;
 * - `drop-between` removes everything from a start marker through the next end marker, across blocks (a removed
 *   range that spans whole blocks drops them, scene breaks included); a start marker without an end marker
 *   removes nothing and adds a chapter warning;
 * - `replace` rewrites each paragraph and heading.
 * Blocks left blank are dropped. Notes anchored in removed text keep their position at the cut.
 *
 * Rendering follows the [ManuscriptChapter] conventions: blocks joined by a blank line, scene breaks as
 * `* * *`, no trailing whitespace, no blank lines inside a block, sections as contiguous spans. A scene break
 * only separates prose: breaks at the start or end of a chapter are dropped, and of several breaks in a row
 * only the last is kept (it belongs to the section whose prose follows it).
 *
 * Immutable and thread-safe.
 *
 * @param preset the concrete preset (not [IngestPreset.AUTO]).
 * @param userRules the rules from `arbiter.yaml`, run after the preset's.
 * @throws ConfigException if a rule's pattern or selector is invalid.
 */
class IngestPipeline(
    val preset: IngestPreset,
    val userRules: List<IngestRule> = emptyList(),
) {
    init {
        require(preset != IngestPreset.AUTO) { "resolve the AUTO preset before building a pipeline" }
    }

    /** Every rule in the order it runs: the preset's, then the user's. */
    val rules: List<IngestRule> = IngestPresets.rulesFor(preset) + userRules

    private val elementRules: List<IngestRule.DropElements> = rules.filterIsInstance<IngestRule.DropElements>()
    private val textRules: List<CompiledRule> = rules.filterNot { it.isElementRule }.map(::compile)
    private val userElementRules: List<IngestRule.DropElements> = userRules.filterIsInstance<IngestRule.DropElements>()

    init {
        for (rule in elementRules) {
            if (rule.selector.isBlank()) throw ConfigException("drop-elements: selector must not be empty")
            try {
                Selector.evaluatorOf(rule.selector)
            } catch (e: RuntimeException) {
                throw ConfigException("drop-elements: invalid CSS selector '${rule.selector}': ${e.message}", cause = e)
            }
        }
    }

    /** True when the text reader should read Markdown syntax (front matter, headings, block quotes). */
    val markdownSyntax: Boolean get() = preset == IngestPreset.MARKDOWN

    /**
     * Applies the element rules to [root] (stage 1, HTML-based sources), removing every matching element with
     * its content. Returns the number of elements removed.
     */
    fun applyElementRules(root: Element): Int {
        var removed = 0
        for (rule in elementRules) {
            val matches = root.select(rule.selector).filter { it !== root }
            removed += matches.size
            matches.forEach { it.remove() }
        }
        return removed
    }

    /** Warnings to add to chapters of text-only sources when the user configured element rules. */
    fun elementRuleWarnings(): List<String> = userElementRules.map {
        "Ingest rule drop-elements '${it.selector}' only applies to Neo and Word sources and was ignored"
    }

    /**
     * Parses the text of a Markdown/plain-text chapter (line endings `\n`, no BOM) into an [ExtractedChapter]:
     * front matter stripped and Markdown syntax read when [markdownSyntax], headings sectioning the chapter.
     */
    fun readText(text: String): ExtractedChapter {
        val body = if (markdownSyntax) TextBlockParser.stripFrontMatter(text) else text
        return ExtractedChapter(TextBlockParser.parse(body, markdownSyntax), warnings = elementRuleWarnings())
    }

    /** Applies the text rules to [blocks] (stage 2), adding warnings to [warnings]. */
    fun applyTextRules(blocks: List<Block>, warnings: MutableList<String>): List<Block> {
        var current = blocks
        for (rule in textRules) current = rule.apply(current, warnings)
        return current
    }

    /**
     * A one-line text (a chapter title taken from a heading) with the `replace` and `drop-between` rules applied
     * (so comments such as `<!-- … -->` never reach a title or id; decision 0902) and whitespace collapsed.
     * `drop-blocks-matching` does not apply: a title is not a block. Returns null when nothing is left.
     */
    fun cleanInline(text: String): String? {
        var s = text
        for (rule in textRules) {
            s = when (rule) {
                is CompiledRule.Replace -> rule.replace(s)
                is CompiledRule.DropBetween -> rule.apply(listOf(Block(BlockKind.HEADING, s)), ArrayList()).firstOrNull()?.text ?: ""
                is CompiledRule.DropBlocks -> s
            }
        }
        return NoteAnchors.strip(s).replace(Regex("\\s+"), " ").trim().ifEmpty { null }
    }

    /**
     * The rendered text of [extracted] after the text rules, without building a chapter (used to see whether text
     * outside any chapter holds prose).
     */
    fun renderText(extracted: ExtractedChapter): String =
        layout(applyTextRules(extracted.blocks, ArrayList()), extracted.sections, extracted.notes.size).text

    /**
     * Applies the text rules to [extracted] and renders the chapter.
     *
     * Notes with a [PendingNote.sectionId] that names no section of the rendered chapter become chapter-level
     * notes with a warning.
     *
     * @throws SourceException if the result breaks a [ManuscriptChapter] invariant (a bug in a reader).
     */
    fun render(
        ref: ChapterRef,
        extracted: ExtractedChapter,
        sourceFiles: List<Path>,
        sourceDescription: String,
        extraWarnings: List<String> = emptyList(),
    ): ManuscriptChapter {
        val warnings = ArrayList<String>(extracted.warnings)
        val blocks = applyTextRules(extracted.blocks, warnings)
        val layout = layout(blocks, extracted.sections, extracted.notes.size)
        val sectionIds = layout.sections.map { it.id }.toSet()
        val notes = extracted.notes.mapIndexed { index, note ->
            val anchoredSection = layout.noteSections[index]
            val sectionId = when {
                anchoredSection != null -> anchoredSection
                note.sectionId == null -> null
                note.sectionId in sectionIds -> note.sectionId
                else -> {
                    warnings += "Note for section '${note.sectionId}' has no matching section in the chapter text; " +
                        "it applies to the whole chapter"
                    null
                }
            }
            AuthorNote(note.kind, note.text, sectionId, layout.notePositions[index])
        }
        warnings += extraWarnings
        return try {
            ManuscriptChapter(
                ref = ref,
                text = layout.text,
                sections = layout.sections,
                notes = notes,
                sourceFiles = sourceFiles,
                warnings = warnings.distinct(),
                sourceDescription = sourceDescription,
            )
        } catch (e: IllegalArgumentException) {
            throw SourceException("Could not build chapter '${ref.id}' from $sourceDescription: ${e.message}", e)
        }
    }

    private class Layout(
        val text: String,
        val sections: List<Section>,
        val notePositions: Array<Int?>,
        val noteSections: Array<String?>,
    )

    private class BlockText(val text: String, val anchors: List<Pair<Int, Int>>)

    private fun layout(blocks: List<Block>, declared: List<SectionDecl>, noteCount: Int): Layout {
        val (sectioned, decls) = if (declared.isEmpty()) sectionByHeadings(blocks) else blocks to declared
        val sb = StringBuilder()
        val positions = arrayOfNulls<Int>(noteCount)
        val noteSectionIndex = IntArray(noteCount) { -1 }
        val first = IntArray(decls.size) { -1 }
        val last = IntArray(decls.size) { -1 }
        val headings = arrayOfNulls<String>(decls.size)
        val renderedBlocks = sectioned.map(::renderBlock)
        val isProse = BooleanArray(sectioned.size) { sectioned[it].kind != BlockKind.SCENE_BREAK && renderedBlocks[it].text.isNotEmpty() }
        var proseSeen = false
        for ((index, block) in sectioned.withIndex()) {
            val section = block.section ?: 0
            var rendered = renderedBlocks[index]
            if (block.kind == BlockKind.SCENE_BREAK) {
                // A break separates prose from prose: none at the start or end, one between two paragraphs (the last).
                val nextNonEmpty = (index + 1 until sectioned.size).firstOrNull { renderedBlocks[it].text.isNotEmpty() }
                if (!proseSeen || nextNonEmpty == null || !isProse[nextNonEmpty]) rendered = BlockText("", emptyList())
            }
            if (isProse[index]) proseSeen = true
            if (rendered.text.isEmpty()) {
                for ((note, _) in rendered.anchors) if (note < noteCount) {
                    positions[note] = sb.length
                    noteSectionIndex[note] = section
                }
                continue
            }
            if (sb.isNotEmpty()) sb.append(ManuscriptChapter.PARAGRAPH_SEPARATOR)
            val start = sb.length
            sb.append(rendered.text)
            for ((note, offset) in rendered.anchors) if (note < noteCount) {
                positions[note] = start + offset
                noteSectionIndex[note] = section
            }
            if (section in decls.indices) {
                if (first[section] < 0) {
                    first[section] = start
                    if (block.kind == BlockKind.HEADING) headings[section] = rendered.text
                }
                last[section] = sb.length
            }
        }
        // Keep named sections and sections with text; name the unnamed ones.
        val kept = decls.indices.filter { decls[it].id != null || first[it] >= 0 }.ifEmpty { listOf(-1) }
        val used = HashSet<String>()
        kept.forEach { i -> if (i >= 0) decls[i].id?.let { used += it } }
        val finalIds = HashMap<Int, String>()
        kept.forEachIndexed { n, i ->
            val named = if (i >= 0) decls[i].id else null
            finalIds[i] = named ?: run {
                var id = if (kept.size == 1) ManuscriptChapter.DEFAULT_SECTION_ID else "section-${n + 1}"
                var k = 2
                while (id in used) id = (if (kept.size == 1) ManuscriptChapter.DEFAULT_SECTION_ID else "section-${n + 1}") + "-" + k++
                used += id
                id
            }
        }
        val sections = ArrayList<Section>()
        var cursor = 0
        for (i in kept) {
            val span = if (i >= 0 && first[i] >= 0) TextSpan(first[i], last[i]) else TextSpan(cursor, cursor)
            val heading = if (i >= 0) headings[i] ?: decls[i].heading else null
            sections += Section(finalIds.getValue(i), span, heading)
            cursor = span.end
        }
        // The first section starts at 0 and the last ends at the end, so leading/trailing gaps cannot exist.
        if (sections.first().span.start != 0) {
            sections[0] = sections[0].copy(span = TextSpan(0, sections[0].span.end))
        }
        if (sections.last().span.end != sb.length) {
            val lastSection = sections.last()
            sections[sections.lastIndex] = lastSection.copy(span = TextSpan(lastSection.span.start, sb.length))
        }
        val noteSections = Array(noteCount) { n ->
            val idx = noteSectionIndex[n]
            if (idx < 0) null else finalIds[idx]
        }
        return Layout(sb.toString(), sections, positions, noteSections)
    }

    private fun sectionByHeadings(blocks: List<Block>): Pair<List<Block>, List<SectionDecl>> {
        val decls = ArrayList<SectionDecl>()
        var current = -1
        val usedSlugs = HashSet<String>()
        val out = blocks.map { block ->
            if (block.kind == BlockKind.HEADING) {
                val heading = NoteAnchors.strip(block.text).trim()
                val base = ChapterRef.slugify(heading, fallback = "section")
                var slug = base
                var k = 2
                while (!usedSlugs.add(slug)) slug = "$base-${k++}"
                decls += SectionDecl(slug, heading)
                current = decls.lastIndex
            } else if (current < 0) {
                decls += SectionDecl(null)
                current = 0
            }
            block.copy(section = current)
        }
        if (decls.isEmpty()) decls += SectionDecl(null)
        return out to decls
    }

    /**
     * Renders one block: trailing whitespace removed from each line, blank lines dropped, anchors removed with the
     * space around them tidied, anchor offsets recorded.
     */
    private fun renderBlock(block: Block): BlockText {
        if (block.kind == BlockKind.SCENE_BREAK) return BlockText(ManuscriptChapter.SCENE_BREAK, emptyList())
        val source = block.text.replace("\r\n", "\n").replace('\r', '\n')
            .split('\n').joinToString("\n") { it.trimEnd() }
        val out = StringBuilder(source.length)
        val anchors = ArrayList<Pair<Int, Int>>()
        var i = 0
        var skipSpace = false
        while (i < source.length) {
            val cp = source.codePointAt(i)
            val width = Character.charCount(cp)
            val note = NoteAnchors.indexOf(cp)
            if (note >= 0) {
                // Look past any further anchors to the next real character.
                var j = i + width
                while (j < source.length && NoteAnchors.indexOf(source.codePointAt(j)) >= 0) {
                    j += Character.charCount(source.codePointAt(j))
                }
                val next = if (j < source.length) source[j] else '\n'
                val prevIsGap = out.isEmpty() || out.last() == ' ' || out.last() == '\t' || out.last() == '\n'
                if (next == '\n') {
                    while (out.isNotEmpty() && (out.last() == ' ' || out.last() == '\t')) out.setLength(out.length - 1)
                } else if (prevIsGap && (next == ' ' || next == '\t' || next == '\u00A0')) {
                    skipSpace = true
                } else if (next == '\u00A0') {
                    // Old Neo flags parked a no-break space after themselves; it is an ordinary space. Every
                    // anchor in the run (not only this one) sits here, since the loop jumps past them all.
                    skipSpace = false
                    var k = i
                    while (k < j) {
                        val anchorCp = source.codePointAt(k)
                        anchors += NoteAnchors.indexOf(anchorCp) to out.length
                        k += Character.charCount(anchorCp)
                    }
                    out.append(' ')
                    i = j + 1
                    continue
                }
                anchors += note to out.length
                i += width
                continue
            }
            val c = source[i]
            if (skipSpace && (c == ' ' || c == '\t' || c == '\u00A0')) {
                skipSpace = false
                i++
                continue
            }
            skipSpace = false
            if (c == '\n' && (out.isEmpty() || out.last() == '\n')) {
                i++
                continue
            }
            out.append(source, i, i + width)
            i += width
        }
        var text = out.toString().trimEnd('\n')
        if (block.preformatted) text = text.lines().joinToString("\n") { it.trimEnd() }
        if (text.isBlank()) text = ""
        val anchorList = anchors.map { (note, offset) -> note to minOf(offset, text.length) }
        return BlockText(text, anchorList)
    }

    private sealed interface CompiledRule {
        fun apply(blocks: List<Block>, warnings: MutableList<String>): List<Block>

        class DropBlocks(val regex: Regex) : CompiledRule {
            override fun apply(blocks: List<Block>, warnings: MutableList<String>): List<Block> = blocks.mapNotNull { b ->
                if (b.kind == BlockKind.SCENE_BREAK || !regex.containsMatchIn(NoteAnchors.strip(b.text))) b
                else NoteAnchors.only(b.text).takeIf { it.isNotEmpty() }?.let { b.copy(text = it) }
            }
        }

        class Replace(val regex: Regex, val replacement: String) : CompiledRule {
            fun replace(text: String): String = regex.replace(text, replacement)

            override fun apply(blocks: List<Block>, warnings: MutableList<String>): List<Block> = blocks.map { b ->
                if (b.kind == BlockKind.SCENE_BREAK) b else b.copy(text = replace(b.text))
            }
        }

        class DropBetween(val start: String, val end: String) : CompiledRule {
            override fun apply(blocks: List<Block>, warnings: MutableList<String>): List<Block> {
                if (blocks.isEmpty()) return blocks
                val texts = blocks.map { if (it.kind == BlockKind.SCENE_BREAK) "" else it.text }
                val offsets = IntArray(blocks.size)
                val joined = StringBuilder()
                texts.forEachIndexed { i, t ->
                    if (i > 0) joined.append(SEPARATOR)
                    offsets[i] = joined.length
                    joined.append(t)
                }
                val all = joined.toString()
                val ranges = ArrayList<IntRange>()
                var pos = 0
                while (true) {
                    val s = all.indexOf(start, pos)
                    if (s < 0) break
                    val e = all.indexOf(end, s + start.length)
                    if (e < 0) {
                        warnings += "Ingest rule drop-between: the start marker '$start' has no matching end marker " +
                            "'$end'; the text after it was kept"
                        break
                    }
                    ranges += s until e + end.length
                    pos = e + end.length
                }
                if (ranges.isEmpty()) return blocks
                val result = ArrayList<Block>(blocks.size)
                blocks.forEachIndexed { i, block ->
                    val from = offsets[i]
                    val to = from + texts[i].length
                    if (block.kind == BlockKind.SCENE_BREAK) {
                        if (ranges.none { it.first < from && it.last + 1 > from }) result += block
                        return@forEachIndexed
                    }
                    val overlapping = ranges.filter { it.first < to && it.last + 1 > from }
                    if (overlapping.isEmpty()) {
                        result += block
                        return@forEachIndexed
                    }
                    val text = texts[i]
                    val kept = StringBuilder()
                    var cursor = 0
                    var cut = false
                    // After a cut, spaces that would double up with the space before the cut are dropped.
                    fun appendChunk(chunk: String) {
                        val before = NoteAnchors.strip(kept.toString())
                        val gapBefore = before.isEmpty() || before.last() == ' ' || before.last() == '\t' || before.last() == '\n'
                        kept.append(if (cut && gapBefore) chunk.trimStart(' ', '\t') else chunk)
                    }
                    for (r in overlapping) {
                        val rs = maxOf(r.first, from) - from
                        val re = minOf(r.last + 1, to) - from
                        if (rs > cursor) appendChunk(text.substring(cursor, rs))
                        kept.append(NoteAnchors.only(text.substring(maxOf(rs, cursor), re)))
                        cursor = maxOf(cursor, re)
                        cut = true
                    }
                    if (cursor < text.length) appendChunk(text.substring(cursor))
                    val newText = kept.toString()
                    if (newText.isNotBlank()) result += block.copy(text = newText)
                }
                return result
            }

            private companion object {
                const val SEPARATOR = '\u0000'
            }
        }
    }

    private fun compile(rule: IngestRule): CompiledRule = when (rule) {
        is IngestRule.DropBlocksMatching -> CompiledRule.DropBlocks(regex("drop-blocks-matching", rule.pattern))
        is IngestRule.Replace -> {
            val regex = regex("replace", rule.pattern)
            rule.replacementProblem()?.let {
                throw ConfigException("replace: invalid replacement '${rule.replacement}': $it")
            }
            CompiledRule.Replace(regex, rule.replacement)
        }
        is IngestRule.DropBetween -> {
            if (rule.start.isEmpty() || rule.end.isEmpty()) {
                throw ConfigException("drop-between: start and end markers must not be empty")
            }
            CompiledRule.DropBetween(rule.start, rule.end)
        }
        is IngestRule.DropElements -> error("element rules are not text rules")
    }

    private fun regex(type: String, pattern: String): Regex = try {
        Regex(pattern)
    } catch (e: PatternSyntaxException) {
        throw ConfigException("$type: invalid regex '$pattern': ${e.description}", cause = e)
    }

    companion object {
        /** The pipeline for [source]: the configured preset resolved for the source type, plus the configured rules. */
        fun create(ingest: IngestConfig, source: SourceConfig): IngestPipeline =
            IngestPipeline(ingest.preset.resolveFor(source), ingest.rules)

        /**
         * The pipeline for one text file: [IngestPreset.AUTO] resolves by extension (`.txt` → plain, anything
         * else → markdown); other presets are used as configured.
         */
        fun forTextFile(ingest: IngestConfig, file: Path): IngestPipeline {
            val preset = if (ingest.preset != IngestPreset.AUTO) ingest.preset
            else if (file.fileName?.toString()?.endsWith(".txt", ignoreCase = true) == true) IngestPreset.PLAIN
            else IngestPreset.MARKDOWN
            return IngestPipeline(preset, ingest.rules)
        }
    }
}
