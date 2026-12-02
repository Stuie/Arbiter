package ie.stu.arbiter.contracts

import ie.stu.arbiter.ContractParseException
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.WatchTarget
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Phase 1 stand-in (replaced by CON's directory/legacy sources): one YAML contracts file whose contracts apply
 * to every chapter it is asked about (legacy mode has exactly one chapter).
 *
 * Follows the [ContractSource] error policy: an unreadable or malformed file yields an empty set with one
 * [Severity.ERROR] warning.
 */
class YamlFileContractSource(private val file: Path) : ContractSource {

    private val display: String = file.toString()

    override fun contractsFor(chapter: ManuscriptChapter): ContractSet {
        val text = try {
            Files.readString(file) // strict UTF-8: malformed input throws instead of being replaced
        } catch (e: CharacterCodingException) {
            return errorSet("Contracts file is not valid UTF-8", null)
        } catch (e: IOException) {
            return errorSet("Cannot read contracts file: ${e.message ?: e::class.simpleName}", null)
        }
        return try {
            ContractSet(YamlContractParser.parse(text, display), emptyList(), listOf(display))
        } catch (e: ContractParseException) {
            errorSet(e.message ?: "Malformed contracts file", e.line)
        }
    }

    override fun watchTargets(): List<WatchTarget> = listOf(WatchTarget.forFile(file))

    override fun lint(chapters: List<ChapterRef>): List<ContractWarning> = emptyList()

    override fun affectedChapters(changedFile: Path, chapters: List<ChapterRef>): Set<String> =
        if (watchTargets().any { it.matches(changedFile) }) chapters.map { it.id }.toSet() else emptySet()

    private fun errorSet(message: String, line: Int?): ContractSet =
        ContractSet(emptyList(), listOf(ContractWarning(message, Severity.ERROR, display, line)), listOf(display))
}
