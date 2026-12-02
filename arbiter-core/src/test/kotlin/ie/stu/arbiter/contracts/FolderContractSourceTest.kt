package ie.stu.arbiter.contracts

import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.testing.TestChapters
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FolderContractSourceTest {

    @TempDir
    lateinit var project: Path

    private val root: Path get() = project.resolve("chapters")

    private fun folderFile(folder: String, name: String, text: String): Path =
        root.resolve(folder).createDirectories().resolve(name).apply { writeText(text) }

    private fun chapter(id: String, order: Int, sourceFiles: List<Path> = emptyList()) =
        ManuscriptChapter.singleSection(TestChapters.ref(id, null, order), "Prose.", sourceFiles = sourceFiles)

    private fun source() = FolderContractSource(root, project)

    @Test
    fun `each chapter folder's contracts file applies to that chapter without a chapter key`() {
        folderFile("01", "draft.md", "Prose.")
        folderFile("01", "contracts.yaml", "must_occur:\n  - \"Renick leaves town\"\n")
        folderFile("02", "contracts.md", "## Must occur\n- The storm breaks\n")

        val set1 = source().contractsFor(chapter("01", 1))
        val set2 = source().contractsFor(chapter("02", 2))

        assertEquals(listOf("Renick leaves town"), set1.contracts.map { it.description })
        assertEquals(listOf("chapters/01/contracts.yaml"), set1.sources)
        assertEquals("chapters/01/contracts.yaml", set1.contracts.single().origin?.file)
        assertEquals(listOf("The storm breaks"), set2.contracts.map { it.description })
        assertTrue(source().contractsFor(chapter("03", 3)).isEmpty())
    }

    @Test
    fun `a source path naming the novel folder uses its chapters folder, like the folder manuscript source`() {
        val draft = folderFile("01", "draft.md", "Prose.")
        folderFile("01", "contracts.yaml", "must_occur:\n  - \"Renick leaves town\"\n")
        project.resolve("notes").createDirectories()
        val novel = FolderContractSource(project, project)   // `source: {type: folder, path: .}`

        assertEquals(listOf("Renick leaves town"), novel.contractsFor(chapter("01", 1, listOf(draft))).contracts.map { it.description })
        assertEquals(1, novel.contractsFor(chapter("01", 1)).contracts.size)
        assertTrue(novel.watchTargets().single().matches(root.resolve("01/contracts.yaml")))
        assertEquals(setOf("01"), novel.affectedChapters(root.resolve("01/contracts.yaml"), listOf(chapter("01", 1).ref)))

        folderFile("99", "contracts.yaml", "must_occur:\n  - \"Orphan contract\"\n")
        val lint = novel.lint(listOf(chapter("01", 1).ref))
        assertEquals("chapters/99/contracts.yaml", lint.single().file)
    }

    @Test
    fun `the folder is found from the chapter's source files first, then by slugified name`() {
        val draft = folderFile("Chapter One", "draft.md", "Prose.")
        folderFile("Chapter One", "contracts.yaml", "must_occur:\n  - \"From the folder\"\n")

        assertEquals(1, source().contractsFor(chapter("anything", 1, listOf(draft))).contracts.size)
        assertEquals(1, source().contractsFor(chapter("chapter-one", 1)).contracts.size)
    }

    @Test
    fun `several files in one folder merge and duplicate paths are an ERROR`() {
        folderFile("01", "contracts.yaml", "must_occur:\n  - \"From YAML\"\n")
        folderFile("01", "contracts.md", "## Must occur\n- From Markdown\n- Second from Markdown\n")

        val set = source().contractsFor(chapter("01", 1))

        assertEquals(listOf("From YAML", "Second from Markdown"), set.contracts.map { it.description })
        assertEquals(listOf("chapters/01/contracts.yaml", "chapters/01/contracts.md"), set.sources)
        assertEquals(Severity.ERROR, set.warnings.single().severity)
        assertEquals("chapters/01/contracts.md", set.warnings.single().file)
    }

    @Test
    fun `a chapter key naming another chapter warns but the folder decides`() {
        folderFile("01", "contracts.yaml", "chapter: 2\nmust_occur:\n  - \"x happens here\"\n")
        folderFile("02", "contracts.yaml", "chapter: 02\nmust_occur:\n  - \"y happens here\"\n")

        val set = source().contractsFor(chapter("01", 1))
        assertEquals(1, set.contracts.size)
        assertEquals(Severity.WARNING, set.warnings.single().severity)
        assertEquals(1, set.warnings.single().line)
        assertTrue(source().contractsFor(chapter("02", 2)).warnings.isEmpty())
    }

    @Test
    fun `malformed files are ERRORs for their chapter and in lint`() {
        folderFile("01", "contracts.yaml", "must_occur:\n  - \"unterminated\nmust_not: [\n")

        assertTrue(source().contractsFor(chapter("01", 1)).hasErrors)
        assertEquals(Severity.ERROR, source().lint(listOf(TestChapters.ref("01", null, 1))).single().severity)
    }

    @Test
    fun `lint reports contracts in folders that are not chapters`() {
        folderFile("01", "contracts.yaml", "must_occur:\n  - \"x happens here\"\n")
        folderFile("notes", "contracts.md", "## Must occur\n- y happens here\n")
        root.resolve("empty").createDirectories()

        val lint = source().lint(listOf(TestChapters.ref("01", null, 1)))

        assertEquals(1, lint.size)
        assertEquals(Severity.WARNING, lint.single().severity)
        assertEquals("chapters/notes/contracts.md", lint.single().file)
        assertTrue(FolderContractSource(project.resolve("missing")).lint(emptyList()).isEmpty())
    }

    @Test
    fun `watch targets and affected chapters`() {
        val refs = listOf(TestChapters.ref("01", null, 1), TestChapters.ref("chapter-two", null, 2))
        val target = source().watchTargets().single()

        assertTrue(target.matches(root.resolve("01").resolve("contracts.yaml")))
        assertTrue(target.matches(root.resolve("01").resolve("contracts.md")))
        assertFalse(target.matches(root.resolve("01").resolve("draft.md")))
        assertFalse(target.matches(root.resolve("contracts.yaml")))
        assertFalse(target.matches(root.resolve("01").resolve("deep").resolve("contracts.yaml")))

        assertEquals(setOf("01"), source().affectedChapters(root.resolve("01").resolve("contracts.yaml"), refs))
        assertEquals(setOf("chapter-two"), source().affectedChapters(root.resolve("Chapter Two").resolve("contracts.md"), refs))
        assertNull(source().affectedChapters(root.resolve("zz").resolve("contracts.md"), refs))
        assertEquals(emptySet(), source().affectedChapters(root.resolve("01").resolve("draft.md"), refs))
    }
}
