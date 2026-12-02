package ie.stu.arbiter.watch

import ie.stu.arbiter.ingest.WatchTarget
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResolvedTargetTest {

    @TempDir
    lateinit var tmp: Path

    private val files = FileWriter()

    private fun walk(target: ResolvedTarget, start: Path = target.dir): Triple<WalkOutcome, List<Path>, Set<Path>> {
        val dirs = mutableListOf<Path>()
        val found = mutableSetOf<Path>()
        val outcome = target.walk(start, onDirectory = { dirs.add(it) }, onFile = { file, _ -> found.add(file) })
        return Triple(outcome, dirs, found)
    }

    @Test
    fun `directory is made absolute and normalized`() {
        val target = ResolvedTarget(WatchTarget(tmp.resolve("a/../b"), recursive = true))
        assertEquals(tmp.resolve("b").norm(), target.dir)
    }

    @Test
    fun `a recursive walk visits matched files at every depth and skips excluded subtrees`() {
        val root = tmp.norm()
        val keep = files.write(root.resolve("chapters/ch-1.html"))
        val top = files.write(root.resolve("book.json"))
        files.write(root.resolve("book.json.bak"))
        files.write(root.resolve("snapshots/s1/chapters/ch-1.html"))
        val target = ResolvedTarget(WatchTarget(root, recursive = true, exclude = listOf("*.bak", "snapshots/**")))

        val (outcome, dirs, found) = walk(target)

        assertEquals(WalkOutcome.OK, outcome)
        assertEquals(setOf(keep, top), found)
        assertEquals(setOf(root, root.resolve("chapters")), dirs.toSet(), "snapshots is pruned, not walked")
    }

    @Test
    fun `a non-recursive walk sees only direct children`() {
        val root = tmp.norm()
        val direct = files.write(root.resolve("a.md"))
        files.write(root.resolve("sub/b.md"))
        val (_, dirs, found) = walk(ResolvedTarget(WatchTarget(root, recursive = false)))
        assertEquals(setOf(direct), found)
        assertEquals(listOf(root), dirs)
    }

    @Test
    fun `a target directory that is a symbolic link is walked, with paths reported under the link`() {
        val real = tmp.resolve("real").norm()
        files.write(real.resolve("chapters/ch-1.html"))
        val link = tmp.resolve("link").norm()
        try {
            Files.createSymbolicLink(link, real)
        } catch (e: Exception) {
            // Creating symbolic links needs a privilege on Windows (Developer Mode); nothing to test without it.
            assumeTrue(false, "cannot create symbolic links here: $e")
        }
        val (outcome, _, found) = walk(ResolvedTarget(WatchTarget(link, recursive = true)))
        assertEquals(WalkOutcome.OK, outcome)
        assertEquals(setOf(link.resolve("chapters/ch-1.html")), found)
    }

    @Test
    fun `walking a missing directory or a file reports MISSING`() {
        val target = ResolvedTarget(WatchTarget(tmp.resolve("absent"), recursive = true))
        assertEquals(WalkOutcome.MISSING, walk(target).first)
        val file = files.write(tmp.resolve("plain.txt"))
        assertEquals(WalkOutcome.MISSING, walk(ResolvedTarget(WatchTarget(file, recursive = true))).first)
    }

    @Test
    fun `covers checks recursion and pruning at every level`() {
        val root = tmp.norm()
        val target = ResolvedTarget(WatchTarget(root, recursive = true, exclude = listOf("snapshots/**", "**/drafts/**")))
        assertTrue(target.covers(root))
        assertTrue(target.covers(root.resolve("chapters/03")))
        assertFalse(target.covers(root.resolve("snapshots")))
        assertFalse(target.covers(root.resolve("snapshots/s1/chapters")), "below a pruned directory")
        assertFalse(target.covers(root.resolve("part/drafts")))
        assertFalse(target.covers(root.parent))

        val flat = ResolvedTarget(WatchTarget(root, recursive = false))
        assertTrue(flat.covers(root))
        assertFalse(flat.covers(root.resolve("chapters")))
    }

    @Test
    fun `only excludes ending in a double star prune, and only where they match the directory itself`() {
        val root = tmp.norm()
        val target = ResolvedTarget(WatchTarget(root, recursive = true, exclude = listOf("snapshots/*.html", "**")))
        // "snapshots/*.html" excludes some files under snapshots but not all; a bare double star has no prefix.
        assertTrue(target.covers(root.resolve("snapshots")))
        assertTrue(target.covers(root.resolve("x")))
    }
}
