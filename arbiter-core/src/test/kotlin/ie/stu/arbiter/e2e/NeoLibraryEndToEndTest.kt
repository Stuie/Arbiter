package ie.stu.arbiter.e2e

import ie.stu.arbiter.Arbiter
import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.FacadeFixtures
import ie.stu.arbiter.FacadeFixtures.write
import ie.stu.arbiter.project.ProjectLoader
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.verifier.VerificationEvent
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The whole facade over a copy of the synthetic Neo library (ING's fixture; never the owner's real library): every
 * chapter of a book verified with a fake model that records what it is sent. Ghost paragraphs, `.bak` files,
 * snapshots and backups carry the marker `GHOSTLEAK`, which must never reach the model (findings F20, F22); the
 * library must not change at all (F28).
 */
class NeoLibraryEndToEndTest {

    @TempDir
    lateinit var root: Path

    private val saltRoad = "book-the-salt-road-mf3k2a1-x9q2b"
    private val winterLedger = "book-winter-ledger-mg7p1q2-k4m8n"
    private val ferry = "ch-mf3k2b2-ferr"

    private val loader by lazy { ProjectLoader(fallbackCacheRoot = root.resolve("user-cache"), userHome = root) }

    private fun library(): Path = FacadeFixtures.copyTree(FacadeFixtures.resource("/ingest/neo-library"), root.resolve("NEO Library"))

    /** A project folder beside the library, with contracts for the ferry chapter on top of the outline cards. */
    private fun projectBeside(library: Path, book: String): Path {
        val dir = root.resolve("salt-road-checks")
        write(
            dir, "arbiter.yaml",
            "source: {type: neo, path: \"../${library.fileName}\", book: $book}\ncontracts: {dir: contracts, outline_cards: true}\n",
        )
        write(
            dir, "contracts/ferry.yaml",
            """
            chapter: $ferry
            must_occur:
              - "Ilse pays the ferryman"
            must_not:
              - "No storm in this chapter"
            """.trimIndent(),
        )
        return dir
    }

    private fun assertNothingLeaked(llm: FakeLlmClient) {
        assertTrue(llm.requests.isNotEmpty())
        for (request in llm.requests) {
            assertFalse("GHOSTLEAK" in request.system.orEmpty(), "a never-read file or ghost reached the system prompt")
            assertFalse("GHOSTLEAK" in request.user, "a never-read file or ghost reached the model:\n${request.user}")
            assertFalse("⚑" in FacadeFixtures.chapterBlock(request), "placeholder marks are not prose")
        }
    }

    @Test
    fun `every chapter of a Neo book is verified without ghost text and without touching the library`() = runTest {
        val library = library()
        val before = FacadeFixtures.snapshot(library)
        val project = loader.load(projectBeside(library, saltRoad))
        assertTrue(project.warnings.isEmpty(), project.warnings.toString())
        val llm = FacadeFixtures.allMet()
        val arbiter = Arbiter.open(project, llmFactory = { llm })

        val chapters = arbiter.chapters()
        assertTrue(chapters.size >= 5, chapters.toString())
        val events = arbiter.verify().toList()

        assertTrue(events.none { it is VerificationEvent.Failed }, events.filterIsInstance<VerificationEvent.Failed>().toString())
        assertEquals(chapters.map { it.id }, events.filterIsInstance<VerificationEvent.Completed>().map { it.chapter.id })
        assertNothingLeaked(llm)

        // The ferry chapter: real prose in, the ghost section's note only as an outline contract.
        val ferryRequests = llm.requests.filter { "Two crowns" in FacadeFixtures.chapterBlock(it) }
        assertTrue(ferryRequests.isNotEmpty())
        assertTrue(ferryRequests.none { "forged manifest" in FacadeFixtures.chapterBlock(it) })
        assertTrue(ferryRequests.any { "forged manifest" in it.user }, "the ghost's note is still checked, as a contract")
        val report = FacadeFixtures.completed(events, ferry)
        assertEquals(
            setOf("outline.chapter", "outline.sec-mf3k2c1aaa", "outline.sec-mf3k2c2bbb", "outline.sec-mf3k2c3ccc", "must_occur[0]", "must_not[0]"),
            report.results.map { it.contract.path.value }.toSet(),
        )

        // A missing chapter file is an empty chapter with a warning, not a failure.
        val missing = FacadeFixtures.completed(events, "ch-mf3k2b4-miss")
        assertTrue(missing.warnings.any { "missing" in it }, missing.warnings.toString())

        // The library is byte-for-byte unchanged, with nothing added; the cache lives in the project folder.
        assertEquals(before, FacadeFixtures.snapshot(library))
        assertEquals(project.dir.resolve(".arbiter/cache"), project.cacheDir)
        assertTrue(project.cacheDir!!.listDirectoryEntries("*.json").isNotEmpty())
        arbiter.close()
    }

    @Test
    fun `a ghost for an unwritten last section never reaches the model`() = runTest {
        val library = library()
        val before = FacadeFixtures.snapshot(library)
        val llm = FacadeFixtures.allMet()
        val arbiter = Arbiter.open(loader.load(projectBeside(library, winterLedger)), llmFactory = { llm })

        val events = arbiter.verify().toList()

        assertTrue(events.none { it is VerificationEvent.Failed }, events.toString())
        assertNothingLeaked(llm)
        val snow = FacadeFixtures.completed(events, "ch-mg7p1r1-snow")
        assertTrue(snow.results.any { it.contract.path.value == "outline.sec-mg7p1s2bbb" })
        assertEquals(before, FacadeFixtures.snapshot(library))
    }

    @Test
    fun `a project file inside the library keeps the cache out of it`() = runTest {
        val library = library()
        write(library, "arbiter.yaml", "source: {type: neo, path: \".\", book: $saltRoad}\n")
        val before = FacadeFixtures.snapshot(library)
        val project = loader.load(library.resolve(saltRoad).resolve("chapters"))
        assertEquals(library.resolve("arbiter.yaml"), (project.origin as ie.stu.arbiter.project.ProjectOrigin.ConfigFile).file)
        assertTrue(project.warnings.single().contains("inside the Neo library"), project.warnings.toString())
        assertTrue(project.cacheDir!!.startsWith(root.resolve("user-cache")), project.cacheDir.toString())
        val llm = FacadeFixtures.allMet()
        val arbiter = Arbiter.open(project, llmFactory = { llm })

        arbiter.verify().toList()

        assertNothingLeaked(llm)
        assertEquals(before, FacadeFixtures.snapshot(library))
        assertFalse(library.resolve(".arbiter").exists())
        assertTrue(project.cacheDir!!.listDirectoryEntries("*.json").isNotEmpty())
    }

    @Test
    fun `a screenplay is refused before anything is sent`() = runTest {
        val library = library()
        val llm = FakeLlmClient()
        val arbiter = Arbiter.open(loader.load(projectBeside(library, "book-harbour-lights-mh2s9t3-p0q1r")), llmFactory = { llm })

        val e = assertFailsWith<ArbiterException> { arbiter.verify().toList() }

        assertTrue(e.message!!.contains("screenplay"), e.message)
        assertEquals(0, llm.requestCount)
    }
}
