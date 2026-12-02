package ie.stu.arbiter.ingest

import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.pipeline.IngestPipeline
import ie.stu.arbiter.project.IngestConfig
import java.nio.file.Path
import kotlin.io.path.nameWithoutExtension

/**
 * Source type `file`: one `.md` or `.txt` file is exactly one chapter (also what legacy mode uses for
 * `draft.md`). Plan F21.
 *
 * The text goes through the ingest pipeline: with the `markdown` preset (the default for anything but `.txt`)
 * front matter, comments and emphasis markers are removed and every heading starts a section (the heading stays
 * in the text as its own paragraph); with `plain` (the default for `.txt`) the text is taken as written, apart
 * from scene-break lines, which become `* * *`. A chapter without headings has the single section `main`.
 *
 * Read-only; re-reads the file on every [load].
 *
 * @param file the chapter file.
 * @param chapterId the chapter id; defaults to the slugified file name without extension (`draft.md` → `draft`).
 * @param title the chapter title, or null.
 * @param ingest the `ingest:` settings; `auto` resolves by extension.
 */
class SingleFileSource(
    file: Path,
    chapterId: String = ChapterRef.slugify(file.nameWithoutExtension),
    title: String? = null,
    ingest: IngestConfig = IngestConfig(),
) : ManuscriptSource {

    private val file: Path = SourceFiles.absolute(file)
    private val ref = ChapterRef(id = chapterId, title = title, order = 1)
    private val pipeline = IngestPipeline.forTextFile(ingest, this.file)

    override val description: String = "file: ${this.file}"

    override fun chapters(): List<ChapterRef> = listOf(ref)

    override fun load(chapterId: String): ManuscriptChapter {
        if (chapterId != ref.id) throw SourceException("No chapter '$chapterId' in $description")
        val text = SourceFiles.readText(file)
        return pipeline.render(ref, pipeline.readText(text), listOf(file), description)
    }

    override fun watchTargets(): List<WatchTarget> = listOf(WatchTarget.forFile(file))

    override fun affectedChapters(changedFile: Path): Set<String> =
        if (SourceFiles.absolute(changedFile) == file) setOf(ref.id) else emptySet()
}
