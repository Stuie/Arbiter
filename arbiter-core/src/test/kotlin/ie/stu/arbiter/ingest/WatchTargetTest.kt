package ie.stu.arbiter.ingest

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WatchTargetTest {

    @TempDir
    lateinit var root: Path

    @Test
    fun `default include matches files at any depth when recursive`() {
        val target = WatchTarget(root, recursive = true)
        assertTrue(target.matches(root.resolve("a.html")))
        assertTrue(target.matches(root.resolve("chapters/a.html")))
        assertFalse(target.matches(root), "the directory itself is not a change to a file in it")
        assertFalse(target.matches(root.parent.resolve("elsewhere.html")))
    }

    @Test
    fun `non-recursive targets ignore subdirectories`() {
        val target = WatchTarget(root, recursive = false)
        assertTrue(target.matches(root.resolve("book.json")))
        assertFalse(target.matches(root.resolve("chapters/a.html")))
    }

    @Test
    fun `include and exclude globs use forward slashes on every platform`() {
        val target = WatchTarget(
            root,
            recursive = true,
            include = listOf("chapters/*.html", "book.json"),
            exclude = listOf("*.bak", "**/*.bak", "snapshots/**"),
        )
        assertTrue(target.matches(root.resolve("chapters").resolve("ch-1.html")))
        assertTrue(target.matches(root.resolve("book.json")))
        assertFalse(target.matches(root.resolve("book.json.bak")))
        assertFalse(target.matches(root.resolve("chapters/ch-1.html.bak")))
        assertFalse(target.matches(root.resolve("notes.html")))
        assertFalse(target.matches(root.resolve("snapshots/2026/chapters/ch-1.html")))
    }

    @Test
    fun `relative and unnormalized paths are compared after normalization`() {
        val target = WatchTarget(root, recursive = true, include = listOf("*.md"))
        assertTrue(target.matches(root.resolve("sub/../draft.md")))
    }

    @Test
    fun `forFile covers exactly one file even with glob metacharacters in its name`() {
        val file = root.resolve("draft [v2] {final}.md")
        val target = WatchTarget.forFile(file)
        assertTrue(target.matches(file))
        assertFalse(target.matches(root.resolve("draft v.md")))
        assertFalse(target.matches(root.resolve("other.md")))
    }

    @Test
    fun `escapeGlob escapes every metacharacter`() {
        val escaped = WatchTarget.escapeGlob("a*b?c[d]e{f,g}\\h")
        assertTrue(escaped == "a\\*b\\?c\\[d\\]e\\{f\\,g\\}\\\\h", escaped)
    }
}
