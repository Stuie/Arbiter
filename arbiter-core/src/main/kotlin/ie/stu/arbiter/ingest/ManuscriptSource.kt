package ie.stu.arbiter.ingest

import java.nio.file.Path

/**
 * A manuscript the author writes in (a Neo library book, a folder of chapter drafts, a single Markdown/Word
 * file, ...), seen as an ordered list of chapters.
 *
 * Sources are **read-only**: they never create, modify or lock anything in the manuscript (plan F28).
 *
 * Methods do blocking file I/O. Call them from `Dispatchers.IO` (or the CLI's `runBlocking` edge), never from a
 * UI thread. Implementations re-read the files on every call (no stale caching), so a caller that re-invokes
 * [chapters] or [load] after a change sees the new state. Implementations must be safe to call from multiple
 * threads.
 *
 * Create sources with [ManuscriptSources.create].
 */
interface ManuscriptSource {
    /** Human-readable description for reports and errors, e.g. `neo: The Long Dark (C:/…/book-abc)`. */
    val description: String

    /**
     * The chapters in reading order (ascending [ChapterRef.order]).
     *
     * @throws ie.stu.arbiter.SourceException if the source's structure cannot be read (e.g. no such Neo book).
     * @throws ie.stu.arbiter.FileReadException if a required file cannot be read.
     */
    fun chapters(): List<ChapterRef>

    /**
     * Reads and cleans one chapter. A chapter whose file is missing or empty is returned as an empty chapter
     * with a warning rather than an exception.
     *
     * @param chapterId a [ChapterRef.id] from [chapters].
     * @throws ie.stu.arbiter.SourceException if [chapterId] is unknown.
     * @throws ie.stu.arbiter.FileReadException if a file exists but cannot be read.
     */
    fun load(chapterId: String): ManuscriptChapter

    /** Directories and globs whose changes can affect this source's chapters (for watch mode). */
    fun watchTargets(): List<WatchTarget>

    /**
     * Chapters affected by a changed file; null = cannot tell (treat as all).
     *
     * Returns an empty set when the file is irrelevant to this source (e.g. a Neo snapshot or `.bak` file).
     * A change to the source's index (Neo `book.json`) may legitimately return null.
     */
    fun affectedChapters(changedFile: Path): Set<String>?
}
