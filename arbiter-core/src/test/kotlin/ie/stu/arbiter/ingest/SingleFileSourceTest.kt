package ie.stu.arbiter.ingest

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.FileReadException
import ie.stu.arbiter.SourceException
import ie.stu.arbiter.project.IngestConfig
import ie.stu.arbiter.project.SourceConfig
import ie.stu.arbiter.project.SourceType
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SingleFileSourceTest {

    @TempDir
    lateinit var dir: Path

    @Test
    fun `one file is one chapter with one section`() {
        val file = dir.resolve("draft.md").apply { writeText("First paragraph.\n\nSecond paragraph.\n") }
        val source = SingleFileSource(file)

        val refs = source.chapters()
        assertEquals(listOf(ChapterRef("draft", null, 1)), refs)

        val chapter = source.load("draft")
        assertEquals("First paragraph.\n\nSecond paragraph.", chapter.text)
        assertEquals(listOf(file.toAbsolutePath().normalize()), chapter.sourceFiles)
        assertEquals(source.description, chapter.sourceDescription)
        assertTrue(source.description.startsWith("file: "))
    }

    @Test
    fun `cleans BOM, CRLF, trailing spaces and extra blank lines`() {
        val file = dir.resolve("Chapter One.txt")
        file.writeText("﻿  Indented line   \r\nsame paragraph\r\n\r\n\r\n   \r\nNext.  \r\n\r\n")

        val source = SingleFileSource(file)
        val chapter = source.load(source.chapters().single().id)

        assertEquals("chapter-one", chapter.ref.id)
        assertEquals("  Indented line\nsame paragraph\n\nNext.", chapter.text)
    }

    @Test
    fun `unknown chapter id is a SourceException`() {
        val file = dir.resolve("draft.md").apply { writeText("x") }
        assertFailsWith<SourceException> { SingleFileSource(file).load("other") }
    }

    @Test
    fun `missing file is a FileReadException`() {
        assertFailsWith<FileReadException> { SingleFileSource(dir.resolve("missing.md")).load("missing") }
    }

    @Test
    fun `watch targets and affected chapters cover only the file`() {
        val file = dir.resolve("draft.md").apply { writeText("x") }
        val source = SingleFileSource(file)

        assertTrue(source.watchTargets().single().matches(file))
        assertEquals(setOf("draft"), source.affectedChapters(file))
        assertEquals(emptySet(), source.affectedChapters(dir.resolve("contracts.yaml")))
    }

    @Test
    fun `ManuscriptSources creates file sources relative to the project directory`() {
        dir.resolve("draft.md").writeText("Hello.")
        val source = ManuscriptSources.create(SourceConfig(SourceType.FILE, "draft.md"), IngestConfig(), dir)

        assertIs<SingleFileSource>(source)
        assertEquals("Hello.", source.load("draft").text)
    }

    @Test
    fun `ManuscriptSources stand-in rejects source types it does not support yet`() {
        assertFailsWith<ConfigException> {
            ManuscriptSources.create(SourceConfig(SourceType.NEO, "lib"), IngestConfig(), dir)
        }
    }
}
