package ie.stu.arbiter.project

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NeoLibraryGuardTest {

    @TempDir
    lateinit var root: Path

    private fun file(relative: String) = root.resolve(relative).also { it.parent.createDirectories(); it.writeText("{}") }

    @Test
    fun `a library is recognised by library json or by its book folders`() {
        file("a/library.json")
        file("b/book-one/book.json")
        root.resolve("c/book-empty").createDirectories()

        assertTrue(NeoLibraryGuard.isLibraryRoot(root.resolve("a")))
        assertTrue(NeoLibraryGuard.isLibraryRoot(root.resolve("b")))
        assertFalse(NeoLibraryGuard.isLibraryRoot(root.resolve("c")), "a book- folder without book.json is not a book")
        assertTrue(NeoLibraryGuard.isBookFolder(root.resolve("b/book-one")))
        assertFalse(NeoLibraryGuard.isBookFolder(root.resolve("c/book-empty")))
    }

    @Test
    fun `paths under a library or book are found, including paths that do not exist yet`() {
        file("lib/book-one/book.json")
        assertEquals(root.resolve("lib/book-one"), NeoLibraryGuard.libraryContaining(root.resolve("lib/book-one/chapters/x/y")))
        assertEquals(root.resolve("lib"), NeoLibraryGuard.libraryContaining(root.resolve("lib/.arbiter/cache")))
        assertNull(NeoLibraryGuard.libraryContaining(root.resolve("project/.arbiter/cache")))
    }

    @Test
    fun `known roots protect a library whose markers are missing`() {
        val lib = root.resolve("lib")
        assertEquals(lib, NeoLibraryGuard.libraryContaining(lib.resolve("cache"), listOf(lib)))
        assertNull(NeoLibraryGuard.libraryContaining(root.resolve("library-notes"), listOf(lib)), "prefix is by path segment")
    }

    @Test
    fun `a book folder source protects its library too`() {
        file("lib/book-one/book.json")
        assertEquals(listOf(root.resolve("lib/book-one"), root.resolve("lib")), NeoLibraryGuard.rootsFor(root.resolve("lib/book-one")))
        assertEquals(listOf(root.resolve("lib")), NeoLibraryGuard.rootsFor(root.resolve("lib")))
    }
}
