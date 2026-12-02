package ie.stu.arbiter.ingest

import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.docx.DocxContent
import ie.stu.arbiter.ingest.docx.DocxReader
import ie.stu.arbiter.ingest.pipeline.Block
import ie.stu.arbiter.ingest.pipeline.BlockKind
import ie.stu.arbiter.ingest.pipeline.ChapterSplitter
import ie.stu.arbiter.ingest.pipeline.ExtractedChapter
import ie.stu.arbiter.ingest.pipeline.HtmlBlockExtractor
import ie.stu.arbiter.ingest.pipeline.IngestPipeline
import ie.stu.arbiter.ingest.pipeline.NoteAnchors
import ie.stu.arbiter.ingest.pipeline.PendingNote
import ie.stu.arbiter.project.IngestPreset
import ie.stu.arbiter.project.SplitMode
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.nio.file.Path
import kotlin.io.path.nameWithoutExtension

/**
 * Source type `docx`: one Word manuscript split into chapters by heading styles (plan F21; reading rules in
 * decision 0206, split rules in decision 0203).
 *
 * The document is read with [DocxReader] (no Apache POI) into HTML-like paragraphs; the `docx` preset then drops
 * tracked deletions and hidden text. Chapter headings (Heading 1 / Heading 2 by `split`, or paragraphs matching
 * `split_pattern`) give each chapter its title and id and are not part of the chapter text; lower headings start
 * sections. Word comments, footnotes and endnotes become [NoteKind.COMMENT] notes anchored at their reference.
 *
 * Read-only (the file is opened as a zip for reading only); re-read on every call.
 *
 * @param file the `.docx` manuscript.
 * @param split how to split.
 * @param splitPattern regex for `split: pattern`.
 * @param pipeline the ingest pipeline.
 */
class DocxManuscriptSource(
    file: Path,
    private val split: SplitMode = SplitMode.AUTO,
    private val splitPattern: Regex? = null,
    private val pipeline: IngestPipeline = IngestPipeline(IngestPreset.DOCX),
) : ManuscriptSource {

    private val file: Path = SourceFiles.absolute(file)
    private val extractor = HtmlBlockExtractor()

    init {
        require(split != SplitMode.PATTERN || splitPattern != null) { "split: pattern needs a split pattern" }
    }

    override val description: String = "docx: ${this.file}"

    private class Parsed(
        val content: DocxContent,
        val elements: List<Element>,
        val plan: ChapterSplitter.Plan,
        val refs: List<ChapterRef>,
    )

    private fun parse(): Parsed {
        val content = DocxReader.read(file)
        // Element rules first, so headings (titles, ids, pattern matches) never include tracked deletions or
        // hidden text (decision 0902).
        pipeline.applyElementRules(content.body)
        val elements = content.body.children().toList()
        val units = elements.map { el ->
            val text = el.text()
            // A heading-styled paragraph with no text (Word leaves one around a page break) is not a heading,
            // as in Markdown; otherwise it would start an empty chapter and shift every later chapter's order.
            val level = if (el.normalName().startsWith("h") && text.isNotBlank()) el.attr("data-level").toIntOrNull() else null
            ChapterSplitter.Unit(level, text)
        }
        val plan = ChapterSplitter.plan(units, split, splitPattern)
        val titles = plan.chapters.map { seg -> seg.title?.let { pipeline.cleanInline(it) ?: it } }
        val refs = ChapterSplitter.refs(titles, ChapterRef.slugify(file.nameWithoutExtension))
        return Parsed(content, elements, plan, refs)
    }

    override fun chapters(): List<ChapterRef> = parse().refs

    override fun load(chapterId: String): ManuscriptChapter {
        val parsed = parse()
        val index = parsed.refs.indexOfFirst { it.id == chapterId }
        if (index < 0) throw SourceException("No chapter '$chapterId' in $description")
        val chapters = parsed.plan.chapters
        val segment = chapters[index]
        val warnings = ArrayList<String>()
        if (chapters.size == 1) warnings += parsed.plan.warnings
        warnings += ChapterSplitter.outsideTextWarnings(parsed.plan, segment) { proseWords(parsed, it) }
        val extracted = extract(parsed, segment)
        return pipeline.render(
            parsed.refs[index],
            extracted.copy(warnings = extracted.warnings + warnings),
            listOf(file),
            description,
        )
    }

    /** Element rules, then note anchors, then blocks, for the body of [segment]. */
    private fun extract(parsed: Parsed, segment: ChapterSplitter.Segment): ExtractedChapter {
        val container = Element("body")
        parsed.elements.subList(segment.from, segment.to).forEach { container.appendChild(it) }
        pipeline.applyElementRules(container)
        val notes = ArrayList<PendingNote>()
        for (marker in container.select(DocxReader.NOTE_ELEMENT)) {
            val note = marker.attr("data-n").toIntOrNull()?.let { parsed.content.notes.getOrNull(it) }
            if (note == null) {
                marker.remove()
                continue
            }
            val local = notes.size
            notes += note
            if (parsed.content.canAnchor && local <= NoteAnchors.MAX_INDEX) marker.replaceWith(TextNode(NoteAnchors.anchor(local)))
            else marker.remove()
        }
        val blocks = ArrayList<Block>()
        extractor.extractChildren(container, null, blocks)
        return ExtractedChapter(blocks, notes = notes)
    }

    private fun proseWords(parsed: Parsed, segment: ChapterSplitter.Segment): Int {
        val blocks = extract(parsed, segment).blocks.filter { it.kind == BlockKind.PARAGRAPH }
        return SourceFiles.wordCount(pipeline.renderText(ExtractedChapter(blocks)))
    }

    override fun watchTargets(): List<WatchTarget> = listOf(WatchTarget.forFile(file))

    /** The manuscript file may move text between chapters, so a change to it affects all chapters (null). */
    override fun affectedChapters(changedFile: Path): Set<String>? =
        if (SourceFiles.absolute(changedFile) == file) null else emptySet()
}
