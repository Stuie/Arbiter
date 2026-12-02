package ie.stu.arbiter.ingest

import ie.stu.arbiter.FileReadException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

/**
 * Read-only file helpers shared by the sources (plan F28: sources never write).
 *
 * Text is read as strict UTF-8 (malformed bytes are an error, decision 0104), a leading BOM is removed and line
 * endings become `\n`.
 */
internal object SourceFiles {

    /** Reads [file] as text. @throws FileReadException if it is missing or unreadable. */
    fun readText(file: Path): String = readTextOrNull(file) ?: throw FileReadException(file.toString(), NoSuchFileException(file.toString()))

    /** Reads [file] as text, or returns null if it does not exist. @throws FileReadException if it cannot be read. */
    fun readTextOrNull(file: Path): String? {
        val raw = try {
            Files.readString(file)
        } catch (e: NoSuchFileException) {
            return null
        } catch (e: IOException) {
            throw FileReadException(file.toString(), e)
        }
        return normalizeNewlines(raw.removePrefix("\uFEFF"))
    }

    /** [text] with `\r\n` and lone `\r` turned into `\n`. */
    fun normalizeNewlines(text: String): String =
        if (text.indexOf('\r') < 0) text else text.replace("\r\n", "\n").replace('\r', '\n')

    /** [file] made absolute and normalized. */
    fun absolute(file: Path): Path = file.toAbsolutePath().normalize()

    /** Number of words in [text] (runs of letters/digits with inner apostrophes or hyphens). */
    fun wordCount(text: String): Int = WORD.findAll(text).count()

    private val WORD = Regex("[\\p{L}\\p{N}]+(?:['’\\-][\\p{L}\\p{N}]+)*")
}
