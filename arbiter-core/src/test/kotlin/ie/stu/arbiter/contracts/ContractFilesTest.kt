package ie.stu.arbiter.contracts

import ie.stu.arbiter.model.ContractFormat
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContractFilesTest {

    @TempDir
    lateinit var dir: Path

    @Test
    fun `format and candidates by extension, ignoring case`() {
        assertEquals(ContractFormat.MARKDOWN, ContractFiles.formatOf(Path.of("a.md")))
        assertEquals(ContractFormat.MARKDOWN, ContractFiles.formatOf(Path.of("a.MD")))
        assertEquals(ContractFormat.YAML, ContractFiles.formatOf(Path.of("a.yml")))
        assertTrue(ContractFiles.isContractFile(Path.of("a.YAML")))
        assertFalse(ContractFiles.isContractFile(Path.of("a.txt")))
        assertFalse(ContractFiles.isContractFile(Path.of("yaml")))
        assertTrue(ContractFiles.isIgnoredName("README.md"))
        assertTrue(ContractFiles.isIgnoredName("readme.MD"))
        assertTrue(ContractFiles.isIgnoredName("arbiter.yaml"))
        assertTrue(ContractFiles.isIgnoredName(".ch01.md.swp"))
        assertFalse(ContractFiles.isIgnoredName("ch01.md"))
    }

    @Test
    fun `reads YAML and Markdown by extension`() {
        val yaml = dir.resolve("a.yaml").apply { writeText("must_occur:\n  - \"x happens\"\n") }
        val md = dir.resolve("b.md").apply { writeText("## Must occur\n- x happens\n") }

        assertEquals(ContractFormat.YAML, ContractFiles.read(yaml, "a.yaml").contracts.single().origin?.format)
        assertEquals(ContractFormat.MARKDOWN, ContractFiles.read(md, "b.md").contracts.single().origin?.format)
        assertEquals("b.md", ContractFiles.read(md, "b.md").contracts.single().origin?.file)
    }

    @Test
    fun `a UTF-8 BOM is accepted`() {
        val file = dir.resolve("bom.yaml").apply {
            writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "must_occur:\n  - \"x\"\n".toByteArray())
        }
        val content = ContractFiles.read(file)
        assertTrue(content.usable)
        assertEquals(1, content.contracts.size)
    }

    @Test
    fun `missing, directory and non-UTF-8 files are unusable with an ERROR`() {
        val missing = ContractFiles.read(dir.resolve("nope.yaml"), "nope.yaml")
        assertFalse(missing.usable)
        assertEquals("Contracts file not found", missing.warnings.single().message)
        assertEquals("nope.yaml", missing.warnings.single().file)

        val directory = ContractFiles.read(dir.resolve("sub.yaml").createDirectories())
        assertFalse(directory.usable)
        assertEquals(Severity.ERROR, directory.warnings.single().severity)

        val latin1 = dir.resolve("latin1.yaml").apply {
            writeBytes("chapter: caf".toByteArray() + byteArrayOf(0xE9.toByte()) + "\nmust_occur:\n  - x\n".toByteArray())
        }
        val bad = ContractFiles.read(latin1)
        assertFalse(bad.usable)
        assertTrue("UTF-8" in bad.warnings.single().message)
        assertEquals(ChapterDeclaration("café", 1), bad.chapter)
    }

    @Test
    fun `sniffing finds a chapter line, strips comments and quotes, and respects front matter`() {
        assertEquals(ChapterDeclaration("ch-2", 3), ContractFiles.sniffChapter("# x\n\nchapter: \"ch-2\"  # comment\n", markdown = false))
        assertEquals(ChapterDeclaration("The Storm", 2), ContractFiles.sniffChapter("---\nChapter: 'The Storm'\n---\n", markdown = true))
        assertNull(ContractFiles.sniffChapter("## Must occur\nchapter: 3\n", markdown = true))
        assertNull(ContractFiles.sniffChapter("---\ntitle: x\n---\nchapter: 3\n", markdown = true))
        assertNull(ContractFiles.sniffChapter("  chapter: 3\n", markdown = false))
        assertNull(ContractFiles.sniffChapter("chapter:\n", markdown = false))
    }

    @Test
    fun `display paths are project-relative with forward slashes, else absolute`() {
        val project = dir.resolve("project")
        assertEquals("contracts/ch01.md", ContractFiles.display(project.resolve("contracts").resolve("ch01.md"), project))
        val outside = dir.resolve("elsewhere.md")
        assertEquals(outside.toAbsolutePath().normalize().toString(), ContractFiles.display(outside, project))
        assertEquals(outside.toAbsolutePath().normalize().toString(), ContractFiles.display(outside, null))
    }
}
