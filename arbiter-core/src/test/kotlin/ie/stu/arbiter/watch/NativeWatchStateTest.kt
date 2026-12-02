package ie.stu.arbiter.watch

import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.WatchTarget
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Deterministic tests of the native watcher's event handling, driven by scripted events. */
class NativeWatchStateTest {

    @TempDir
    lateinit var tmp: Path

    private lateinit var root: Path
    private val files = FileWriter()

    @BeforeTest
    fun setUp() {
        root = tmp.resolve("book").norm()
        Files.createDirectories(root)
    }

    private fun state(vararg targets: WatchTarget, tree: Boolean = false): Pair<NativeWatchState, FakeWatchBackend> {
        val backend = FakeWatchBackend(supportsTree = tree)
        return NativeWatchState(targets.toList(), backend).also { it.start() } to backend
    }

    private fun recursive(vararg exclude: String) = WatchTarget(root, recursive = true, exclude = exclude.toList())

    private fun RawChanges.kinds(): Map<Path, ChangeKind> = changes.associate { it.path to it.kind }

    @Test
    fun `start indexes existing matched files and registers every covered directory`() {
        files.write(root.resolve("book.json"))
        files.write(root.resolve("chapters/ch-1.html"))
        files.write(root.resolve("book.json.bak"))
        files.write(root.resolve("snapshots/s1/chapters/ch-1.html"))
        val (state, backend) = state(recursive("*.bak", "**/*.bak", "snapshots/**"))

        assertEquals(setOf(root.resolve("book.json"), root.resolve("chapters/ch-1.html")), state.knownFiles)
        assertEquals(setOf(root, root.resolve("chapters")), state.registeredDirectories)
        assertFalse(backend.isRegistered(root.resolve("snapshots")), "an excluded subtree is never registered")
        assertTrue(backend.registrations.none { it.second }, "per-directory mode never uses tree registrations")
    }

    @Test
    fun `tree mode registers each target directory once, recursively`() {
        files.write(root.resolve("chapters/ch-1.html"))
        val (state, backend) = state(recursive(), WatchTarget(root, recursive = false), tree = true)

        assertEquals(listOf(root to true), backend.registrations)
        assertEquals(setOf(root.resolve("chapters/ch-1.html")), state.knownFiles)
    }

    @Test
    fun `create, modify and delete of matched files are reported`() {
        val existing = files.write(root.resolve("a.md"))
        val (state, backend) = state(recursive())
        val created = files.write(root.resolve("b.md"))

        backend.signal(root, CREATE on "b.md", MODIFY on "a.md")
        assertEquals(
            mapOf(created to ChangeKind.CREATED, existing to ChangeKind.MODIFIED),
            state.onKey(backend.keyOf(root)).kinds(),
        )

        Files.delete(existing)
        backend.signal(root, DELETE on "a.md")
        assertEquals(mapOf(existing to ChangeKind.DELETED), state.onKey(backend.keyOf(root)).kinds())
        assertEquals(setOf(created), state.knownFiles)
    }

    @Test
    fun `unmatched files, excluded files and directories themselves are ignored`() {
        val (state, backend) = state(
            WatchTarget(root, recursive = true, include = listOf("**.html", "**.bak"), exclude = listOf("**.bak")),
        )
        files.write(root.resolve("notes.txt"))
        files.write(root.resolve("ch-1.html.bak"))
        Files.createDirectories(root.resolve("chapters"))

        backend.signal(root, CREATE on "notes.txt", CREATE on "ch-1.html.bak", MODIFY on "chapters")
        assertTrue(state.onKey(backend.keyOf(root)).isEmpty())
        assertTrue(state.knownFiles.isEmpty())
    }

    @Test
    fun `a temporary file that is gone before its event is handled leaves no trace`() {
        val draft = files.write(root.resolve("draft.md"))
        val (state, backend) = state(recursive())
        // The editor wrote draft.md.tmp and renamed it over draft.md before the watcher looked.
        files.write(draft, "new text")

        backend.signal(root, CREATE on "draft.md.tmp", MODIFY on "draft.md.tmp", DELETE on "draft.md.tmp", CREATE on "draft.md")
        val out = state.onKey(backend.keyOf(root))

        assertEquals(mapOf(draft to ChangeKind.CREATED), out.kinds())
    }

    @Test
    fun `a new directory is registered and the files already in it are reported`() {
        val (state, backend) = state(recursive())
        // Moved in (or written before the registration took effect): no events for the files themselves.
        val file = files.write(root.resolve("part-2/chapters/ch-9.html"))

        backend.signal(root, CREATE on "part-2")
        val out = state.onKey(backend.keyOf(root))

        assertEquals(mapOf(file to ChangeKind.CREATED), out.kinds())
        assertTrue(backend.isRegistered(root.resolve("part-2")))
        assertTrue(backend.isRegistered(root.resolve("part-2/chapters")))

        // Later events in the new directory arrive through its own registration.
        val second = files.write(root.resolve("part-2/chapters/ch-10.html"))
        backend.signal(root.resolve("part-2/chapters"), CREATE on "ch-10.html")
        assertEquals(mapOf(second to ChangeKind.CREATED), state.onKey(backend.keyOf(root.resolve("part-2/chapters"))).kinds())
    }

    @Test
    fun `a new directory inside an excluded subtree is ignored`() {
        val (state, backend) = state(recursive("snapshots/**"))
        Files.createDirectories(root.resolve("snapshots"))
        files.write(root.resolve("snapshots/s2/ch-1.html"))

        backend.signal(root, CREATE on "snapshots")
        assertTrue(state.onKey(backend.keyOf(root)).isEmpty())
        assertFalse(backend.isRegistered(root.resolve("snapshots/s2")))
    }

    @Test
    fun `a deleted or moved-away directory reports the files that were inside it`() {
        val one = files.write(root.resolve("chapters/03/draft.md"))
        val two = files.write(root.resolve("chapters/03/contracts.yaml"))
        val other = files.write(root.resolve("chapters/04/draft.md"))
        val (state, backend) = state(recursive())
        root.resolve("chapters/03").toFile().deleteRecursively()

        backend.signal(root.resolve("chapters"), DELETE on "03")
        val out = state.onKey(backend.keyOf(root.resolve("chapters")))

        assertEquals(mapOf(one to ChangeKind.DELETED, two to ChangeKind.DELETED), out.kinds())
        assertEquals(setOf(other), state.knownFiles)
    }

    @Test
    fun `overflow asks for a rescan of the targets concerned and registers directories it missed`() {
        val book = recursive()
        val elsewhere = WatchTarget(tmp.resolve("contracts").also { Files.createDirectories(it) }, recursive = false)
        val (state, backend) = state(book, elsewhere)
        val missed = files.write(root.resolve("new-part/ch-1.html"))

        backend.overflow(root)
        val out = state.onKey(backend.keyOf(root))

        assertEquals(setOf(book), out.rescan)
        assertTrue(out.changes.isEmpty(), "after an overflow the rescan replaces individual paths")
        assertTrue(backend.isRegistered(root.resolve("new-part")))
        assertTrue(missed in state.knownFiles)
    }

    @Test
    fun `overflow on a tree registration covers targets inside it`() {
        val inner = WatchTarget(root.resolve("chapters").also { Files.createDirectories(it) }, recursive = false)
        val book = recursive()
        val (state, backend) = state(book, inner, tree = true)

        backend.overflow(root)
        assertEquals(setOf(book, inner), state.onKey(backend.keyOf(root)).rescan)
    }

    @Test
    fun `a missing target directory is retried and its files are reported when it appears`() {
        val contracts = tmp.resolve("contracts").norm()
        val target = WatchTarget(contracts, recursive = true)
        val (state, _) = state(target)
        assertTrue(state.hasPendingRoots)
        assertTrue(state.retryPendingRoots().isEmpty())

        val file = files.write(contracts.resolve("ch-1.yaml"))
        val out = state.retryPendingRoots()

        assertEquals(mapOf(file to ChangeKind.CREATED), out.kinds())
        assertFalse(state.hasPendingRoots)
        assertEquals(setOf(file), state.knownFiles)
    }

    @Test
    fun `a target directory that becomes invalid is rescanned and retried`() {
        files.write(root.resolve("a.md"))
        val target = recursive()
        val (state, backend) = state(target)
        backend.keyOf(root).invalidate()

        backend.signal(root)
        val out = state.onKey(backend.keyOf(root))

        assertEquals(setOf(target), out.rescan)
        assertTrue(state.hasPendingRoots)
        assertTrue(state.knownFiles.isEmpty())

        // Still there (it was only inaccessible): the retry registers it again and reports what it finds.
        assertEquals(mapOf(root.resolve("a.md") to ChangeKind.CREATED), state.retryPendingRoots().kinds())
    }

    @Test
    fun `an existing directory that cannot be registered is a SourceException`() {
        val backend = FakeWatchBackend().apply { failRegistration(root, IOException("User limit of inotify watches reached")) }
        val state = NativeWatchState(listOf(recursive()), backend)

        val error = assertFailsWith<SourceException> { state.start() }
        assertTrue("inotify" in error.message.orEmpty(), error.message)
    }

    @Test
    fun `non-recursive targets ignore subdirectories`() {
        val (state, backend) = state(WatchTarget(root, recursive = false))
        files.write(root.resolve("sub/a.md"))

        backend.signal(root, CREATE on "sub")
        assertTrue(state.onKey(backend.keyOf(root)).isEmpty())
        assertFalse(backend.isRegistered(root.resolve("sub")))
    }

    @Test
    fun `a stale key is cancelled and ignored`() {
        val (state, _) = state(recursive())
        val stranger = FakeKey(tmp)
        assertTrue(state.onKey(stranger).isEmpty())
        assertFalse(stranger.isValid)
    }
}
