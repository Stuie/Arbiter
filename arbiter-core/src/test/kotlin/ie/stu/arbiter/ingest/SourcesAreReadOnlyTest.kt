package ie.stu.arbiter.ingest

import ie.stu.arbiter.project.SplitMode
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.io.path.isRegularFile
import kotlin.io.path.readBytes
import kotlin.io.path.relativeTo
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Plan F28: sources never write to the manuscript. Every source reads a copy of the fixtures; afterwards every
 * file has the same content hash and modification time, and no file was added or removed.
 */
class SourcesAreReadOnlyTest {

    @TempDir
    lateinit var tmp: Path

    private data class FileState(val sha256: String, val modified: Long)

    private fun snapshot(root: Path): Map<String, FileState> = Files.walk(root).use { stream ->
        stream.filter { it.isRegularFile() }.toList().associate { file ->
            val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            file.relativeTo(root).toString() to FileState(digest, Files.getLastModifiedTime(file).toMillis())
        }
    }

    private fun exercise(source: ManuscriptSource, changed: List<Path>) {
        source.description
        for (ref in source.chapters()) source.load(ref.id)
        source.watchTargets()
        changed.forEach { source.affectedChapters(it) }
    }

    @Test
    fun `no source modifies, adds or removes files`() {
        val neo = IngestFixtures.copy("neo-library", tmp)
        val markdown = IngestFixtures.copy("markdown", tmp)
        val folder = IngestFixtures.copy("folder", tmp)
        val docx = DocxBuilder().heading(1, "One").paragraph("Text.").write(tmp.resolve("novel.docx"))
        val before = snapshot(tmp)

        val salt = neo.resolve("book-the-salt-road-mf3k2a1-x9q2b")
        exercise(NeoLibrarySource(neo, "The Salt Road"), listOf(salt.resolve("book.json"), salt.resolve("stickies.json"), salt.resolve("chapters/ch-mf3k2b2-ferr.html")))
        exercise(NeoLibrarySource(neo, "Winter Ledger"), emptyList())
        exercise(MarkdownManuscriptSource(markdown.resolve("manuscript-h1.md")), listOf(markdown.resolve("manuscript-h1.md")))
        exercise(MarkdownManuscriptSource(markdown.resolve("manuscript-pattern.txt"), SplitMode.PATTERN, Regex("^CHAPTER")), emptyList())
        exercise(FolderSource(folder), listOf(folder.resolve("chapters/01/draft.md")))
        exercise(SingleFileSource(folder.resolve("chapters/02/draft.txt")), emptyList())
        exercise(DocxManuscriptSource(docx), listOf(docx))

        assertEquals(before, snapshot(tmp))
    }
}
