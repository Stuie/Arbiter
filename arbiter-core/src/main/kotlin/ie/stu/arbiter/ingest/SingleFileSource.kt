package ie.stu.arbiter.ingest

import ie.stu.arbiter.FileReadException
import ie.stu.arbiter.SourceException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.nameWithoutExtension

/**
 * Phase 1 stand-in (replaced by ING's `SingleFileSource` with ingest rules): one `.md`/`.txt` file is exactly
 * one chapter with one section.
 *
 * Text handling: strips a BOM, converts line endings to `\n`, removes trailing whitespace from lines, and joins
 * paragraphs (runs of non-blank lines) with [ManuscriptChapter.PARAGRAPH_SEPARATOR]. No ingest rules are applied.
 *
 * @param file the chapter file.
 * @param chapterId the chapter id; defaults to the slugified file name without extension (`draft.md` → `draft`).
 * @param title the chapter title, or null.
 */
class SingleFileSource(
    file: Path,
    chapterId: String = ChapterRef.slugify(file.nameWithoutExtension),
    title: String? = null,
) : ManuscriptSource {

    private val file: Path = file.toAbsolutePath().normalize()
    private val ref = ChapterRef(id = chapterId, title = title, order = 1)

    override val description: String = "file: ${this.file}"

    override fun chapters(): List<ChapterRef> = listOf(ref)

    override fun load(chapterId: String): ManuscriptChapter {
        if (chapterId != ref.id) throw SourceException("No chapter '$chapterId' in $description")
        val raw = try {
            Files.readString(file) // strict UTF-8: malformed input throws instead of being replaced
        } catch (e: IOException) {
            throw FileReadException(file.toString(), e)
        }
        return ManuscriptChapter.singleSection(
            ref = ref,
            text = clean(raw),
            sourceFiles = listOf(file),
            sourceDescription = description,
        )
    }

    override fun watchTargets(): List<WatchTarget> = listOf(WatchTarget.forFile(file))

    override fun affectedChapters(changedFile: Path): Set<String> =
        if (changedFile.toAbsolutePath().normalize() == file) setOf(ref.id) else emptySet()

    private fun clean(raw: String): String =
        raw.removePrefix("﻿")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lines()
            .joinToString("\n") { it.trimEnd() }
            .split(Regex("\n{2,}"))
            .map { it.trim('\n') }
            .filter { it.isNotBlank() }
            .joinToString(ManuscriptChapter.PARAGRAPH_SEPARATOR)
}
