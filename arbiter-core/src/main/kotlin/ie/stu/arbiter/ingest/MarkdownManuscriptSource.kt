package ie.stu.arbiter.ingest

import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.pipeline.BlockKind
import ie.stu.arbiter.ingest.pipeline.ChapterSplitter
import ie.stu.arbiter.ingest.pipeline.ExtractedChapter
import ie.stu.arbiter.ingest.pipeline.IngestPipeline
import ie.stu.arbiter.ingest.pipeline.TextBlockParser
import ie.stu.arbiter.project.IngestConfig
import ie.stu.arbiter.project.SplitMode
import java.nio.file.Path
import kotlin.io.path.nameWithoutExtension

/**
 * Source type `markdown`: one Markdown or text manuscript holding many chapters, split according to `split`
 * (plan F21; split rules in decision 0203).
 *
 * - Chapter headings are ATX headings (`# Title`, `## Title`) outside fenced code (and, with the `markdown`
 *   preset, outside HTML and `%%` comments); in `pattern` mode any line matching the pattern starts a chapter.
 * - A chapter's id is its slugified title, made unique with `-2`, `-3`, …; its title is the heading text with the
 *   preset's inline clean-up applied. The heading line itself is not part of the chapter text; lower-level
 *   headings inside the chapter start sections.
 * - Text before the first chapter heading, or under a higher-level heading between chapters, is not part of any
 *   chapter; when it holds prose the next chapter gets a warning saying how many words were left out.
 * - With `split: none` the file is one chapter whose id is the slugified file name.
 *
 * Read-only; re-reads and re-splits the file on every call.
 *
 * @param file the manuscript.
 * @param split how to split (null means auto).
 * @param splitPattern regex for `split: pattern`.
 * @param pipeline the ingest pipeline.
 */
class MarkdownManuscriptSource(
    file: Path,
    private val split: SplitMode = SplitMode.AUTO,
    splitPattern: Regex? = null,
    private val pipeline: IngestPipeline = IngestPipeline.forTextFile(IngestConfig(), file),
) : ManuscriptSource {

    private val file: Path = SourceFiles.absolute(file)
    private val pattern: Regex? = splitPattern

    init {
        require(split != SplitMode.PATTERN || pattern != null) { "split: pattern needs a split pattern" }
    }

    override val description: String = "markdown: ${this.file}"

    private class Parsed(
        val lines: List<String>,
        val plan: ChapterSplitter.Plan,
        val refs: List<ChapterRef>,
    )

    private fun parse(): Parsed {
        val raw = SourceFiles.readText(file)
        val body = if (pipeline.markdownSyntax) TextBlockParser.stripFrontMatter(raw) else raw
        val lines = body.split('\n')
        val plan = ChapterSplitter.plan(units(lines), split, pattern)
        val titles = plan.chapters.map { seg -> seg.title?.let { pipeline.cleanInline(it) ?: it } }
        val refs = ChapterSplitter.refs(titles, ChapterRef.slugify(file.nameWithoutExtension))
        return Parsed(lines, plan, refs)
    }

    /** One unit per line; headings detected outside fenced code and (with Markdown syntax) outside comments. */
    private fun units(lines: List<String>): List<ChapterSplitter.Unit> {
        var inFence = false
        var inHtmlComment = false
        var inPercentComment = false
        return lines.map { line ->
            val trimmed = line.trim()
            val inside = inFence || inHtmlComment || inPercentComment
            val heading = if (inside || trimmed.startsWith("```")) null else TextBlockParser.atxHeading(line)
            if (trimmed.startsWith("```")) inFence = !inFence
            if (!inFence && pipeline.markdownSyntax) {
                inHtmlComment = commentStateAfter(line, inHtmlComment)
                if ((line.split("%%").size - 1) % 2 == 1) inPercentComment = !inPercentComment
            }
            if (heading != null) ChapterSplitter.Unit(heading.first, heading.second) else ChapterSplitter.Unit(null, line)
        }
    }

    private fun commentStateAfter(line: String, startInside: Boolean): Boolean {
        var inside = startInside
        var pos = 0
        while (true) {
            if (inside) {
                val end = line.indexOf("-->", pos)
                if (end < 0) return true
                inside = false
                pos = end + 3
            } else {
                val start = line.indexOf("<!--", pos)
                if (start < 0) return false
                inside = true
                pos = start + 4
            }
        }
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
        val extracted = extract(parsed.lines.subList(segment.from, segment.to))
        return pipeline.render(
            parsed.refs[index],
            extracted.copy(warnings = extracted.warnings + warnings),
            listOf(file),
            description,
        )
    }

    private fun extract(lines: List<String>): ExtractedChapter = ExtractedChapter(
        TextBlockParser.parseLines(lines, pipeline.markdownSyntax),
        warnings = pipeline.elementRuleWarnings(),
    )

    /** Prose words in a non-chapter segment (paragraphs only; headings do not count). */
    private fun proseWords(parsed: Parsed, segment: ChapterSplitter.Segment): Int {
        val blocks = TextBlockParser.parseLines(parsed.lines.subList(segment.from, segment.to), pipeline.markdownSyntax)
            .filter { it.kind == BlockKind.PARAGRAPH }
        return SourceFiles.wordCount(pipeline.renderText(ExtractedChapter(blocks)))
    }

    override fun watchTargets(): List<WatchTarget> = listOf(WatchTarget.forFile(file))

    /** The manuscript file may move text between chapters, so a change to it affects all chapters (null). */
    override fun affectedChapters(changedFile: Path): Set<String>? =
        if (SourceFiles.absolute(changedFile) == file) null else emptySet()
}
