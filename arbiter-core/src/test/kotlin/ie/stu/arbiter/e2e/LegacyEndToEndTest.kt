package ie.stu.arbiter.e2e

import ie.stu.arbiter.Arbiter
import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.FacadeFixtures
import ie.stu.arbiter.FacadeFixtures.write
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.project.ProjectLoader
import ie.stu.arbiter.project.ProjectOrigin
import ie.stu.arbiter.verifier.VerificationEvent
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Projects without an `arbiter.yaml` (the v1 layouts in CLAUDE.md) still work end to end: a chapter folder with
 * `draft.md` and `contracts.yaml`, and a novel folder with `chapters/NN/`.
 */
class LegacyEndToEndTest {

    @TempDir
    lateinit var root: Path

    private val loader by lazy { ProjectLoader(fallbackCacheRoot = root.resolve("user-cache"), userHome = root) }

    /** The contracts example from CLAUDE.md, shortened. */
    private val contracts = """
        must_establish:
          protagonist:
            - name: "Renick Val is named"
            - trait: "Renick is tired of the work"
          world:
            - detail: "The planet Orbis is hot"
        must_occur:
          - "Renick finishes a shift"
        must_achieve:
          - hook: "First line earns the second"
        must_not:
          - exposition_dump: "No unfiltered blocks of world history"
        state_after:
          renick:
            location: "The mine on Orbis"
    """.trimIndent()

    private val draft = """
        Renick Val wiped the sweat from his forehead. Orbis never cooled, not even at the end of a shift.

        He was only a couple more days from securing his own claim, and he was tired of all of it.
    """.trimIndent()

    @Test
    fun `a chapter folder with draft and contracts verifies every leaf contract`() = runTest {
        val dir = root.resolve("01")
        write(dir, "draft.md", draft)
        write(dir, "contracts.yaml", contracts)

        val project = loader.load(dir)
        assertIs<ProjectOrigin.LegacyPair>(project.origin)
        assertTrue(project.isLegacy)
        val llm = FacadeFixtures.allMet()
        val arbiter = Arbiter.open(project, llmFactory = { llm })

        val chapter = arbiter.chapters().single()
        val events = arbiter.verify().toList()

        val report = FacadeFixtures.completed(events, chapter.id)
        assertEquals(7, report.results.size, report.results.map { it.contract.path.value }.toString())
        assertTrue(report.results.all { it.status == VerificationStatus.SATISFIED })
        assertTrue(llm.requests.all { "Renick Val wiped the sweat" in FacadeFixtures.chapterBlock(it) })
        assertEquals(dir.resolve(".arbiter/cache").toAbsolutePath().normalize(), project.cacheDir)
        assertEquals(1, project.cacheDir!!.listDirectoryEntries("*.json").size)
    }

    @Test
    fun `explicit draft and contracts paths work like the v1 command line`() = runTest {
        val draftFile = write(root, "work/my-draft.md", draft)
        val contractsFile = write(root, "plans/one.yaml", contracts)
        val llm = FacadeFixtures.allMet()

        val arbiter = Arbiter.open(loader.legacy(draftFile, contractsFile), llmFactory = { llm })
        val events = arbiter.verify().toList()

        assertEquals(7, events.filterIsInstance<VerificationEvent.Completed>().single().report.results.size)
        assertTrue(Files.isDirectory(root.resolve("plans/.arbiter/cache")), "the cache sits beside the contracts file")
    }

    @Test
    fun `a chapters folder of numbered chapter folders is a whole novel`() = runTest {
        val dir = root.resolve("my-novel")
        write(dir, "chapters/01/draft.md", draft)
        write(dir, "chapters/01/contracts.yaml", contracts)
        write(dir, "chapters/01/resources/map.txt", "not prose")
        write(dir, "chapters/02/draft.md", "The dust storm came in from the east.\n")
        write(dir, "chapters/02/contracts.yaml", "must_occur:\n  - \"A dust storm arrives\"\n")
        write(dir, "notes/ideas.md", "Not a chapter.\n")

        val project = loader.load(dir)
        assertIs<ProjectOrigin.LegacyFolder>(project.origin)
        val llm = FacadeFixtures.allMet()
        val arbiter = Arbiter.open(project, llmFactory = { llm })

        assertEquals(listOf("01", "02"), arbiter.chapters().map { it.id })
        val events = arbiter.verify().toList()
        assertEquals(7, FacadeFixtures.completed(events, "01").results.size)
        assertEquals(1, FacadeFixtures.completed(events, "02").results.size)
        assertTrue(llm.requests.none { "not prose" in it.user || "Not a chapter" in it.user })
        assertEquals(listOf("02"), arbiter.selectChapters(listOf("2")).map { it.id })
        assertEquals(dir.resolve(".arbiter/cache").toAbsolutePath().normalize(), project.cacheDir)
        assertEquals(2, project.cacheDir!!.listDirectoryEntries("*.json").size)
    }

    @Test
    fun `a folder that is no project says how to make one`() {
        val e = assertFailsWith<ConfigException> { loader.load(Files.createDirectories(root.resolve("empty"))) }
        assertTrue(e.message!!.contains("arbiter init") && e.message!!.contains("--draft"), e.message)
    }
}
