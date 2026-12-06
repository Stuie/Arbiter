package ie.stu.arbiter.contracts

import ie.stu.arbiter.model.ContractFormat
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

/**
 * Reads contract files from disk: picks the format from the extension, decodes strict UTF-8 and turns every
 * problem into a [Severity.ERROR] warning (the [ContractSource] error policy). Never throws for file problems.
 */
object ContractFiles {

    /** File extensions (lower case) that hold contracts: `yaml` and `yml` are YAML, `md` is a Markdown checklist. */
    val EXTENSIONS: Set<String> = setOf("yaml", "yml", "md")

    private val LINE_BREAK = Regex("\r\n|\r|\n")
    private val SNIFF = Regex("^chapter[ \\t]*:[ \\t]*(.*?)[ \\t]*$", RegexOption.IGNORE_CASE)
    private val TRAILING_COMMENT = Regex("\\s+#.*$")
    private val BOOK_SNIFF = Regex("^book[ \\t]*:[ \\t]*[\"']?(true|yes|on)[\"']?[ \\t]*(#.*)?$", RegexOption.IGNORE_CASE)

    /** The format of [file], by extension: `.md` is [ContractFormat.MARKDOWN], anything else YAML. */
    fun formatOf(file: Path): ContractFormat =
        if (extensionOf(file) == "md") ContractFormat.MARKDOWN else ContractFormat.YAML

    /** True when [file]'s extension is one of [EXTENSIONS] (ignoring case). */
    fun isContractFile(file: Path): Boolean = extensionOf(file) in EXTENSIONS

    /**
     * True for files in a contracts directory that are never contract files: hidden files (editor temp files),
     * `README.md` and `arbiter.yaml` (decision 0303).
     */
    fun isIgnoredName(fileName: String): Boolean =
        fileName.startsWith(".") || fileName.equals("README.md", ignoreCase = true) ||
            fileName.equals("arbiter.yaml", ignoreCase = true)

    /**
     * Reads and parses [file] as YAML or Markdown by extension. A missing, unreadable or non-UTF-8 file becomes an
     * unusable [ContractFileContent] with a [Severity.ERROR] warning.
     *
     * @param display how [file] is shown in origins and warnings.
     */
    fun read(file: Path, display: String = file.toString()): ContractFileContent {
        val markdown = formatOf(file) == ContractFormat.MARKDOWN
        val bytes = try {
            Files.readAllBytes(file)
        } catch (e: NoSuchFileException) {
            return failure("Contracts file not found", display)
        } catch (e: AccessDeniedException) {
            return failure("Cannot read contracts file: access denied", display)
        } catch (e: IOException) {
            val reason = if (Files.isDirectory(file)) "it is a directory" else (e.message ?: e::class.simpleName)
            return failure("Cannot read contracts file: $reason", display)
        }
        val text = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: CharacterCodingException) {
            val latin = String(bytes, StandardCharsets.ISO_8859_1)
            return failure("Contracts file is not valid UTF-8 text; save it as UTF-8", display, sniffChapter(latin, markdown), sniffBook(latin, markdown))
        }
        return if (markdown) MarkdownContractParser.read(text, display) else YamlContractParser.read(text, display)
    }

    /**
     * A best-effort `chapter:` declaration for a file that could not be parsed, so its error can be attached to the
     * right chapter: the first line of the form `chapter: value` (inside the front matter for Markdown), with a
     * trailing ` # comment` and surrounding quotes removed. Null when there is none.
     */
    internal fun sniffChapter(text: String, markdown: Boolean): ChapterDeclaration? {
        val lines = text.removePrefix("﻿").split(LINE_BREAK)
        val range = if (markdown) {
            if (lines.firstOrNull()?.trimEnd() != "---") return null
            val end = (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" || lines[it].trimEnd() == "..." }
            1 until (end ?: lines.size)
        } else {
            lines.indices
        }
        for (i in range) {
            val match = SNIFF.matchEntire(lines[i]) ?: continue
            val value = match.groupValues[1].replace(TRAILING_COMMENT, "").trim()
                .let { if (it.length >= 2 && (it.first() == '"' || it.first() == '\'') && it.last() == it.first()) it.substring(1, it.length - 1) else it }
                .trim()
            if (value.isNotEmpty()) return ChapterDeclaration(value, i + 1)
        }
        return null
    }

    /**
     * True when a file that could not be parsed looks like a book file: a `book: true` line (inside the front matter
     * for Markdown), so its error is reported once instead of in every chapter.
     */
    internal fun sniffBook(text: String, markdown: Boolean): Boolean {
        val lines = text.removePrefix("﻿").split(LINE_BREAK)
        val range = if (markdown) {
            if (lines.firstOrNull()?.trimEnd() != "---") return false
            val end = (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" || lines[it].trimEnd() == "..." }
            1 until (end ?: lines.size)
        } else {
            lines.indices
        }
        return range.any { BOOK_SNIFF.matches(lines[it].trim()) }
    }

    /**
     * How a project file is shown in origins, warnings and sources: relative to [projectDir] with `/` separators
     * when it lies inside it (`contracts/ch01.md`), otherwise the absolute path (decision 0303).
     */
    internal fun display(file: Path, projectDir: Path?): String {
        val absolute = file.toAbsolutePath().normalize()
        val base = projectDir?.toAbsolutePath()?.normalize()
        if (base != null && absolute.startsWith(base) && absolute != base) {
            return base.relativize(absolute).joinToString("/")
        }
        return absolute.toString()
    }

    /**
     * The entries of [dir] accepted by [filter]. Errors while iterating (which `Files.list` wraps in
     * [UncheckedIOException]) are rethrown as their [IOException], so callers handle a single exception type.
     *
     * @throws IOException if the directory cannot be listed.
     */
    internal fun list(dir: Path, filter: (Path) -> Boolean): List<Path> = try {
        Files.list(dir).use { stream -> stream.filter(filter).toList() }
    } catch (e: UncheckedIOException) {
        throw e.cause ?: IOException(e.message, e)
    }

    private fun failure(message: String, display: String, chapter: ChapterDeclaration? = null, book: Boolean = false) =
        ContractFileContent.failure(ContractWarning(message, Severity.ERROR, display), chapter, book)

    private fun extensionOf(file: Path): String =
        file.fileName?.toString()?.substringAfterLast('.', "")?.lowercase() ?: ""
}
