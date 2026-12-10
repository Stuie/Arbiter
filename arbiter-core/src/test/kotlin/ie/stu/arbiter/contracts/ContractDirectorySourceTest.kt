package ie.stu.arbiter.contracts

import ie.stu.arbiter.testing.TestChapters
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContractDirectorySourceTest {

    @TempDir
    lateinit var project: Path

    private val one = TestChapters.chapter(id = "ch-one", title = "The Road", order = 1)
    private val two = TestChapters.chapter(id = "ch-two", title = "The Storm", order = 2)
    private val three = TestChapters.chapter(id = "ch-three", title = null, order = 3)
    private val refs = listOf(one.ref, two.ref, three.ref)

    private val dir: Path get() = project.resolve("contracts")

    private fun file(name: String, text: String): Path = dir.createDirectories().resolve(name).apply { writeText(text) }

    private fun source() = ContractDirectorySource(dir, project)

    @Test
    fun `each file applies to the chapter it declares by id, order or title`() {
        file("a-by-id.yaml", "chapter: ch-one\nmust_occur:\n  - \"Renick leaves town\"\n")
        file("b-by-order.md", "---\nchapter: 2\n---\n## Must occur\n- The storm breaks\n")
        file("c-by-title.yaml", "chapter: Chapter 3\nmust_occur:\n  - \"Mara returns home\"\n")

        val source = source()

        assertEquals(listOf("Renick leaves town"), source.contractsFor(one).contracts.map { it.description })
        assertEquals(listOf("The storm breaks"), source.contractsFor(two).contracts.map { it.description })
        assertEquals(listOf("Mara returns home"), source.contractsFor(three).contracts.map { it.description })
        assertEquals(listOf("contracts/b-by-order.md"), source.contractsFor(two).sources)
        assertEquals("contracts/b-by-order.md", source.contractsFor(two).contracts.single().origin?.file)
        assertTrue(source.lint(refs).isEmpty(), source.lint(refs).toString())
    }

    @Test
    fun `files for the same chapter merge in file-name order`() {
        file("b-craft.md", "---\nchapter: ch-one\n---\n## Must achieve\n- hook: First line earns the second\n")
        file("a-plot.yaml", "chapter: ch-one\nmust_occur:\n  - \"Renick leaves town\"\n")

        val set = source().contractsFor(one)

        assertEquals(listOf("must_occur[0]", "must_achieve[0].hook"), set.contracts.map { it.path.value })
        assertEquals(listOf("contracts/a-plot.yaml", "contracts/b-craft.md"), set.sources)
        assertFalse(set.hasErrors)
    }

    @Test
    fun `duplicate paths across files are an ERROR and the later contract is dropped`() {
        file("a.yaml", "chapter: ch-one\nmust_occur:\n  - \"First file's beat\"\n")
        file("b.md", "---\nchapter: The Road\n---\n## Must occur\n- Second file's beat\n- Another beat\n")

        val set = source().contractsFor(one)

        assertEquals(
            listOf("must_occur[0]" to "First file's beat", "must_occur[1]" to "Another beat"),
            set.contracts.map { it.path.value to it.description },
        )
        val error = set.warnings.single()
        assertEquals(Severity.ERROR, error.severity)
        assertEquals("contracts/b.md", error.file)
        assertEquals(5, error.line)
        assertTrue("contracts/a.yaml:3" in error.message, error.message)
        assertTrue(set.hasErrors)
        assertEquals(set.contracts.size, set.contracts.map { it.path }.toSet().size)
    }

    @Test
    fun `parse warnings travel with the file's chapter`() {
        file("a.yaml", "chapter: ch-one\npacing:\n  - \"brisk\"\nmust_occur:\n  - \"x happens here\"\n")

        assertEquals(listOf(2), source().contractsFor(one).warnings.map { it.line })
        assertTrue(source().contractsFor(two).warnings.isEmpty())
    }

    @Test
    fun `lint reports unknown and ambiguous chapters with suggestions`() {
        file("a.yaml", "chapter: the storm\nmust_occur:\n  - \"x happens here\"\n")
        file("b.yaml", "chapter: ch-onee\nmust_occur:\n  - \"y happens here\"\n")
        file("c.yaml", "chapter: zzz-unrelated-name\nmust_occur:\n  - \"z happens here\"\n")
        val twoAsId = TestChapters.ref("2", "Folder two", 4)
        file("d.yaml", "chapter: 2\nmust_occur:\n  - \"w happens here\"\n")

        val lint = source().lint(refs + twoAsId)

        assertEquals(listOf("contracts/a.yaml", "contracts/b.yaml", "contracts/c.yaml", "contracts/d.yaml"), lint.map { it.file })
        assertTrue(lint.all { it.severity == Severity.WARNING && it.line == 1 })
        assertTrue("did you mean 'ch-two' (The Storm)?" in lint[0].message, lint[0].message)
        assertTrue("did you mean 'ch-one' (The Road)?" in lint[1].message, lint[1].message)
        assertFalse("did you mean" in lint[2].message, lint[2].message)
        assertTrue("matches 2 chapters" in lint[3].message, lint[3].message)
        assertTrue("'ch-two' (The Storm) by order" in lint[3].message && "'2' (Folder two) by id" in lint[3].message, lint[3].message)
        // The ambiguous file applies to both chapters it names.
        assertEquals(1, source().contractsFor(two).contracts.size)
    }

    @Test
    fun `a file with contracts but no chapter is an ERROR for every chapter and in lint`() {
        file("orphan.yaml", "must_occur:\n  - \"x happens here\"\n")
        file("ok.yaml", "chapter: ch-one\nmust_occur:\n  - \"y happens here\"\n")

        val source = source()
        for (chapter in listOf(one, two)) {
            val set = source.contractsFor(chapter)
            assertTrue(set.hasErrors)
            assertTrue(set.warnings.any { it.file == "contracts/orphan.yaml" && "declares no chapter" in it.message.lowercase() })
        }
        assertEquals(1, source.contractsFor(one).contracts.size)
        val error = source.lint(refs).single()
        assertEquals(Severity.ERROR, error.severity)
        assertTrue("its 1 contract applies to no chapter" in error.message, error.message)

        file("orphan.yaml", "must_occur:\n  - \"x happens here\"\n  - \"z happens later\"\n")
        val plural = source().lint(refs).single().message
        assertTrue("its 2 contracts apply to no chapter" in plural, plural)
    }

    @Test
    fun `a malformed file goes to the chapter its chapter line names, or to every chapter`() {
        file("a.yaml", "chapter: ch-two\nmust_occur:\n  - \"unterminated\nmust_not: [\n")

        assertTrue(source().contractsFor(two).hasErrors)
        assertEquals(listOf("contracts/a.yaml"), source().contractsFor(two).sources)
        assertFalse(source().contractsFor(one).hasErrors)
        assertEquals(Severity.ERROR, source().lint(refs).single().severity)

        file("a.yaml", "must_occur:\n  - \"unterminated\nmust_not: [\n")
        assertTrue(source().contractsFor(one).hasErrors)
        assertTrue(source().contractsFor(two).hasErrors)
    }

    @Test
    fun `unreadable files are reported by lint and never thrown`() {
        dir.createDirectories().resolve("bad.md").writeBytes(byteArrayOf(0x2D, 0x20, 0xFF.toByte(), 0xFE.toByte()))

        val set = source().contractsFor(one)
        assertTrue(set.hasErrors)
        val lint = source().lint(refs)
        assertEquals(Severity.ERROR, lint.single().severity)
        assertTrue("UTF-8" in lint.single().message)
    }

    @Test
    fun `files with nothing in them and no chapter are ignored with a lint warning`() {
        file("empty.yaml", "")
        file("notes.md", "Some notes the author keeps here.\n")

        assertEquals(ContractSet.EMPTY, source().contractsFor(one))
        val lint = source().lint(refs)
        assertEquals(listOf(Severity.WARNING, Severity.WARNING), lint.map { it.severity })
    }

    @Test
    fun `README, arbiter yaml, hidden and other files are skipped`() {
        file("README.md", "## Must occur\n- not a contract\n")
        file("arbiter.yaml", "source:\n  type: file\n  path: x.md\n")
        file(".hidden.yaml", "chapter: ch-one\nmust_occur:\n  - \"hidden\"\n")
        file("notes.txt", "chapter: ch-one\n")
        dir.resolve("sub.yaml").createDirectories()

        assertTrue(source().contractsFor(one).isEmpty())
        assertTrue(source().lint(refs).isEmpty(), source().lint(refs).toString())
    }

    @Test
    fun `a missing directory gives no contracts and an INFO in lint unless told not to`() {
        assertEquals(ContractSet.EMPTY, source().contractsFor(one))
        assertEquals(Severity.INFO, source().lint(refs).single().severity)
        assertTrue(ContractDirectorySource(dir, project, reportMissingDirectory = false).lint(refs).isEmpty())
    }

    @Test
    fun `a contracts path that is a file is an ERROR`() {
        project.resolve("contracts").writeText("oops")

        assertTrue(source().contractsFor(one).hasErrors)
        assertEquals(Severity.ERROR, source().lint(refs).single().severity)
    }

    @Test
    fun `watch target covers contract files directly in the directory`() {
        val target = source().watchTargets().single()

        assertTrue(target.matches(dir.resolve("a.yaml")))
        assertTrue(target.matches(dir.resolve("b.md")))
        assertFalse(target.matches(dir.resolve("sub").resolve("c.yaml")))
        assertFalse(target.matches(dir.resolve("notes.txt")))
        assertFalse(target.matches(dir.resolve(".a.yaml")))
    }

    @Test
    fun `affected chapters include the chapter a file named before and after an edit`() {
        val a = file("a.yaml", "chapter: ch-one\nmust_occur:\n  - \"x happens here\"\n")
        val source = source()
        source.contractsFor(one)   // reads every file, remembering what each declares

        a.writeText("chapter: ch-two\nmust_occur:\n  - \"x happens here\"\n")
        assertEquals(setOf("ch-one", "ch-two"), source.affectedChapters(a, refs))
        assertEquals(setOf("ch-two"), source.affectedChapters(a, refs))

        a.deleteExisting()
        assertEquals(setOf("ch-two"), source.affectedChapters(a, refs))
        assertNull(source.affectedChapters(a, refs), "deleted and never seen: cannot tell")

        val orphan = file("orphan.yaml", "must_occur:\n  - \"x happens here\"\n")
        assertNull(source.affectedChapters(orphan, refs), "unattributed files affect every chapter")

        assertEquals(emptySet(), source.affectedChapters(dir.resolve("README.md"), refs))
        assertEquals(emptySet(), source.affectedChapters(project.resolve("draft.md"), refs))
    }

    @Test
    fun `a read between an edit and its routing does not lose the chapter the file used to name`() {
        // Watch mode: a run still in progress re-reads the directory after the edit, before the change is routed.
        val a = file("a.yaml", "chapter: ch-one\nmust_occur:\n  - \"x happens here\"\n")
        val source = source()
        source.contractsFor(three)

        a.writeText("chapter: ch-two\nmust_occur:\n  - \"x happens here\"\n")
        source.contractsFor(three)
        source.lint(refs)

        assertEquals(setOf("ch-one", "ch-two"), source.affectedChapters(a, refs))
        assertEquals(setOf("ch-two"), source.affectedChapters(a, refs), "the routed state is now the new one")
    }
}
