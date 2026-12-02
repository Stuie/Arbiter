package ie.stu.arbiter.ingest

import ie.stu.arbiter.SourceException
import ie.stu.arbiter.project.IngestConfig
import ie.stu.arbiter.project.IngestPreset
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FolderSourceTest {

    @TempDir
    lateinit var tmp: Path

    private val project = IngestFixtures.path("folder")
    private val chapters = project.resolve("chapters")

    @Test
    fun `chapter folders are found under the project's chapters folder in natural order`() {
        val source = FolderSource(project)
        assertEquals(
            listOf(ChapterRef("01", null, 1), ChapterRef("02", null, 2), ChapterRef("03", null, 3), ChapterRef("10", null, 4)),
            source.chapters(),
        )
        assertEquals(source.chapters(), FolderSource(chapters).chapters())
        assertEquals("folder: ${chapters.toAbsolutePath().normalize()}", source.description)
    }

    @Test
    fun `drafts are read with the preset for their extension`() {
        val source = FolderSource(project)
        val one = source.load("01")
        assertEquals("Opening\n\nThe first draft, with emphasis and a curly “quote”.", one.text)
        assertEquals("opening", one.sections.single().id)
        assertEquals(listOf(chapters.resolve("01/draft.md").toAbsolutePath().normalize()), one.sourceFiles)

        assertEquals("Plain text chapter with *asterisks* kept.\n\n* * *\n\nAfter the break.", source.load("02").text)
        assertEquals(
            "# Opening\n\nThe first draft, with *emphasis* and a curly “quote”.",
            FolderSource(project, IngestConfig(IngestPreset.NONE)).load("01").text,
        )
    }

    @Test
    fun `a chapter folder with contracts but no draft is an empty chapter with a warning`() {
        val chapter = FolderSource(project).load("03")
        assertEquals("", chapter.text)
        assertTrue(chapter.warnings.single().startsWith("No draft.md in "), chapter.warnings.toString())
    }

    @Test
    fun `folder names that are not valid ids are slugified`() {
        val root = tmp.resolve("chapters")
        root.resolve("Chapter One").createDirectories().resolve("draft.md").writeText("One.")
        root.resolve("_draft").createDirectories().resolve("draft.md").writeText("Two.")
        val source = FolderSource(tmp)
        val ids = source.chapters().map { it.id }
        assertEquals(2, ids.size)
        assertTrue("chapter-one" in ids, ids.toString())
        ids.forEach { assertTrue(ChapterRef.ID_PATTERN.matches(it), it) }
        assertEquals("One.", source.load("chapter-one").text)
    }

    @Test
    fun `watch targets and affected chapters cover the drafts`() {
        val source = FolderSource(project)
        val target = source.watchTargets().single()
        assertTrue(target.matches(chapters.resolve("01/draft.md")))
        assertTrue(target.matches(chapters.resolve("02/draft.txt")))
        assertTrue(target.matches(chapters.resolve("11/draft.md")), "new chapters are seen")
        assertFalse(target.matches(chapters.resolve("01/contracts.yaml")))
        assertFalse(target.matches(chapters.resolve("01/resources/draft.md")))

        assertEquals(setOf("01"), source.affectedChapters(chapters.resolve("01/draft.md")))
        assertEquals(setOf("11"), source.affectedChapters(chapters.resolve("11/draft.md")))
        assertEquals(emptySet(), source.affectedChapters(chapters.resolve("01/contracts.yaml")))
        assertEquals(emptySet(), source.affectedChapters(tmp.resolve("elsewhere/draft.md")))
    }

    @Test
    fun `missing folder and unknown chapter are source errors`() {
        assertFailsWith<SourceException> { FolderSource(tmp.resolve("absent")).chapters() }
        assertFailsWith<SourceException> { FolderSource(project).load("99") }
    }
}
