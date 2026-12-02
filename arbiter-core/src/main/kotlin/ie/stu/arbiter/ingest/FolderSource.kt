package ie.stu.arbiter.ingest

import ie.stu.arbiter.FileReadException
import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.pipeline.IngestPipeline
import ie.stu.arbiter.project.IngestConfig
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/**
 * Source type `folder`: the per-chapter layout from CLAUDE.md, `chapters/NN/draft.md` (plan F21).
 *
 * - [root] is the chapters folder. If it has no chapter folders but holds a `chapters` folder, that is used
 *   instead (so the novel's own folder works too).
 * - A chapter is a subfolder (not hidden) holding `draft.md` or `draft.txt`, or a contracts file
 *   (`contracts.yaml`/`.yml`/`.md`) without a draft yet; the latter loads as an empty chapter with a warning.
 * - Chapter ids are the folder names (slugified when they are not valid ids, made unique with `-2`, …), ordered
 *   by name with numbers compared numerically (`2` before `10`). Titles are null, so chapters show as
 *   `Chapter N`.
 * - Each draft goes through the ingest pipeline; `auto` resolves per file (`.txt` → plain, `.md` → markdown).
 *
 * Read-only; lists and reads the folders on every call.
 *
 * @param root the chapters folder.
 * @param ingest the `ingest:` settings.
 */
class FolderSource(
    root: Path,
    private val ingest: IngestConfig = IngestConfig(),
) : ManuscriptSource {

    private val configuredRoot: Path = SourceFiles.absolute(root)

    init {
        // Validate the rules once (ConfigException at creation time).
        IngestPipeline.forTextFile(ingest, configuredRoot.resolve(DRAFT_MD))
    }

    override val description: String get() = "folder: ${root()}"

    private class Entry(val ref: ChapterRef, val dir: Path)

    /** The effective chapters folder. */
    private fun root(): Path = chaptersRoot(configuredRoot)

    private fun entries(): List<Entry> {
        val root = root()
        if (!root.isDirectory()) throw SourceException("Chapters folder not found: $root")
        val dirs = listChapterDirs(root).sortedWith { a, b -> naturalCompare(a.name, b.name) }
        val used = HashSet<String>()
        return dirs.mapIndexed { i, dir ->
            val base = dir.name.takeIf { ChapterRef.ID_PATTERN.matches(it) } ?: ChapterRef.slugify(dir.name)
            var id = base
            var k = 2
            while (!used.add(id)) id = "$base-${k++}"
            Entry(ChapterRef(id = id, title = null, order = i + 1), dir)
        }
    }

    override fun chapters(): List<ChapterRef> = entries().map { it.ref }

    override fun load(chapterId: String): ManuscriptChapter {
        val entry = entries().firstOrNull { it.ref.id == chapterId }
            ?: throw SourceException("No chapter '$chapterId' in $description")
        val draft = DRAFTS.map { entry.dir.resolve(it) }.firstOrNull { it.isRegularFile() }
        if (draft == null) {
            return ManuscriptChapter.singleSection(
                ref = entry.ref,
                text = "",
                sourceFiles = listOf(entry.dir.resolve(DRAFT_MD)),
                warnings = listOf("No draft.md in ${entry.dir}; the chapter is empty"),
                sourceDescription = description,
            )
        }
        val pipeline = IngestPipeline.forTextFile(ingest, draft)
        val text = SourceFiles.readText(draft)
        return pipeline.render(entry.ref, pipeline.readText(text), listOf(draft), description)
    }

    override fun watchTargets(): List<WatchTarget> =
        listOf(WatchTarget(root(), recursive = true, include = DRAFTS.map { "*/$it" }))

    override fun affectedChapters(changedFile: Path): Set<String> {
        val root = root()
        val file = SourceFiles.absolute(changedFile)
        if (!file.startsWith(root) || file == root) return emptySet()
        val relative = root.relativize(file)
        if (relative.nameCount != 2 || relative.getName(1).toString() !in DRAFTS) return emptySet()
        val dirName = relative.getName(0).toString()
        val known = try {
            entries().firstOrNull { it.dir.name == dirName }?.ref?.id
        } catch (e: SourceException) {
            null
        }
        return setOf(known ?: dirName.takeIf { ChapterRef.ID_PATTERN.matches(it) } ?: ChapterRef.slugify(dirName))
    }

    internal companion object {
        private const val DRAFT_MD = "draft.md"
        private val DRAFTS = listOf(DRAFT_MD, "draft.txt")
        private val CONTRACT_FILES = listOf("contracts.yaml", "contracts.yml", "contracts.md")

        /**
         * The effective chapters folder for a `folder` source configured with [configured]: [configured] itself,
         * or its `chapters` subfolder when [configured] has no chapter folders but holds a `chapters` folder (so
         * the novel's own folder works too). Shared with the per-folder contract source so both agree.
         *
         * @throws FileReadException if [configured] cannot be listed.
         */
        fun chaptersRoot(configured: Path): Path {
            val nested = configured.resolve("chapters")
            return if (nested.isDirectory() && listChapterDirs(configured).isEmpty()) nested else configured
        }

        /** The chapter folders directly in [dir]: not hidden, holding a draft or a contracts file. */
        private fun listChapterDirs(dir: Path): List<Path> {
            if (!dir.isDirectory()) return emptyList()
            return try {
                Files.list(dir).use { stream ->
                    stream.filter { it.isDirectory() && !it.name.startsWith(".") && isChapterDir(it) }.toList()
                }
            } catch (e: IOException) {
                throw FileReadException(dir.toString(), e)
            }
        }

        private fun isChapterDir(dir: Path): Boolean =
            (DRAFTS + CONTRACT_FILES).any { dir.resolve(it).isRegularFile() }

        /** Compares names with digit runs compared as numbers (`2` < `10`), then case-insensitively. */
        fun naturalCompare(a: String, b: String): Int {
            val pa = CHUNK.findAll(a).map { it.value }.toList()
            val pb = CHUNK.findAll(b).map { it.value }.toList()
            for (i in 0 until minOf(pa.size, pb.size)) {
                val x = pa[i]
                val y = pb[i]
                val cmp = if (x[0].isDigit() && y[0].isDigit()) {
                    compareValuesBy(x, y, { it.trimStart('0').length }, { it.trimStart('0') }).takeIf { it != 0 }
                        ?: x.length.compareTo(y.length)
                } else {
                    x.compareTo(y, ignoreCase = true)
                }
                if (cmp != 0) return cmp
            }
            return pa.size.compareTo(pb.size).takeIf { it != 0 } ?: a.compareTo(b)
        }

        val CHUNK = Regex("\\d+|\\D+")
    }
}
