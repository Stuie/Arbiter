package ie.stu.arbiter.ingest

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChapterRefTest {

    @Test
    fun `accepts typical ids from every source`() {
        listOf("ch-musykuvn-8x5a", "01", "draft", "chapter-1.v2", "my_chapter", "café").forEach {
            assertEquals(it, ChapterRef(it, null, 1).id)
        }
    }

    @Test
    fun `rejects ids that are unsafe as file names`() {
        listOf("", " ", "a b", "a/b", "a\\b", "-lead", ".hidden", "c:x", "x?").forEach {
            assertFailsWith<IllegalArgumentException>("id '$it'") { ChapterRef(it, null, 1) }
        }
    }

    @Test
    fun `order is one-based`() {
        assertFailsWith<IllegalArgumentException> { ChapterRef("a", null, 0) }
    }

    @Test
    fun `slugify produces valid ids`() {
        assertEquals("chapter-one-the-road", ChapterRef.slugify("Chapter One: The Road!"))
        assertEquals("café-noir", ChapterRef.slugify("  Café   Noir  "))
        assertEquals("chapter", ChapterRef.slugify("***"))
        assertEquals("x", ChapterRef.slugify("", fallback = "x"))
        listOf("Chapter One: The Road!", "  Café   Noir  ", "***", "../etc/passwd", "Ünïcödé 42").forEach {
            assertTrue(ChapterRef.ID_PATTERN.matches(ChapterRef.slugify(it)), it)
        }
    }

    @Test
    fun `display name prefers the title then falls back by kind`() {
        assertEquals("The Road", ChapterRef("a", "The Road", 3).displayName)
        assertEquals("Chapter 3", ChapterRef("a", null, 3).displayName)
        assertEquals("Chapter 3", ChapterRef("a", "  ", 3).displayName)
        assertEquals("Prologue", ChapterRef("a", null, 1, ChapterKind.PROLOGUE).displayName)
        assertEquals("Epilogue", ChapterRef("a", null, 9, ChapterKind.EPILOGUE).displayName)
        assertEquals("interlude", ChapterRef("interlude", null, 5, ChapterKind.OTHER).displayName)
    }
}
