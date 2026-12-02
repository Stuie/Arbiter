package ie.stu.arbiter

import ie.stu.arbiter.DoctorCheck.Kind
import ie.stu.arbiter.DoctorCheck.Status
import ie.stu.arbiter.FacadeFixtures.write
import ie.stu.arbiter.llm.LlmHealth
import ie.stu.arbiter.project.Project
import ie.stu.arbiter.project.ProjectLoader
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.testing.TestChapters
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [Arbiter.doctor] (finding F12, decision 0806). */
class ArbiterDoctorTest {

    @TempDir
    lateinit var root: Path

    private val loader by lazy { ProjectLoader(fallbackCacheRoot = root.resolve("user-cache"), userHome = root) }

    private fun project(config: String = "", draft: String = "Ilse boarded the ferry at dawn.\n"): Project {
        val dir = root.resolve("novel")
        write(dir, "chapter.md", draft)
        write(dir, "contracts/one.yaml", "chapter: chapter\nmust_occur:\n  - \"Ilse boards the ferry at dawn\"\n")
        write(dir, "arbiter.yaml", "source: {type: file, path: chapter.md}\n$config")
        return loader.load(dir)
    }

    private suspend fun doctor(project: Project, llm: FakeLlmClient = FakeLlmClient()) =
        Arbiter.open(project, llmFactory = { llm }).doctor()

    @Test
    fun `a healthy setup passes every check, in order, without verifying anything`() = runTest {
        val llm = FakeLlmClient()
        val report = doctor(project(), llm)

        assertEquals(Kind.entries, report.checks.map { it.kind })
        assertTrue(report.ok, report.checks.toString())
        assertFalse(report.backendUnavailable)
        assertEquals(Status.OK, report.worst)
        assertTrue(report[Kind.CONFIG]!!.message.endsWith("arbiter.yaml"))
        assertTrue(report[Kind.CHAPTERS]!!.message.startsWith("1 chapter, 6 words"), report[Kind.CHAPTERS]!!.message)
        assertTrue(report[Kind.CONTRACTS]!!.message.startsWith("1 contract for 1 chapter"), report[Kind.CONTRACTS]!!.message)
        assertTrue(report[Kind.BACKEND]!!.message.startsWith("fake fake-model"))
        assertTrue(report[Kind.CONTEXT]!!.message.contains("131,072"), report[Kind.CONTEXT]!!.message)
        assertTrue(report[Kind.CACHE]!!.message.contains("created on the first save"))
        assertEquals(0, llm.requestCount)
        assertEquals(1, llm.healthChecks)
        assertFalse(root.resolve("novel/.arbiter").exists(), "doctor creates no cache folder")
    }

    @Test
    fun `an unreachable backend or a missing model is a backend problem`() = runTest {
        val down = doctor(project(), FakeLlmClient().apply { health = LlmHealth(false, false, message = "Cannot connect to Ollama") })
        assertEquals(Status.ERROR, down[Kind.BACKEND]!!.status)
        assertTrue(down[Kind.BACKEND]!!.message.contains("Cannot connect to Ollama"))
        assertEquals(Status.INFO, down[Kind.MODEL]!!.status)
        assertEquals(Status.INFO, down[Kind.CONTEXT]!!.status)
        assertTrue(down.backendUnavailable)

        val missing = doctor(project(), FakeLlmClient().apply { health = LlmHealth(true, false, message = "Run: ollama pull gpt-oss:20b") })
        assertEquals(Status.OK, missing[Kind.BACKEND]!!.status)
        assertEquals(Status.ERROR, missing[Kind.MODEL]!!.status)
        assertTrue(missing[Kind.MODEL]!!.message.contains("ollama pull"))
        assertTrue(missing.backendUnavailable)
    }

    @Test
    fun `a model without reasoning support is a warning unless reasoning is off`() = runTest {
        val noThinking = { FakeLlmClient().apply { health = LlmHealth(true, true, 131072, supportsReasoning = false) } }
        assertEquals(Status.WARNING, doctor(project(), noThinking())[Kind.MODEL]!!.status)
        assertEquals(Status.OK, doctor(project("llm: {reasoning: off}\n"), noThinking())[Kind.MODEL]!!.status)
    }

    @Test
    fun `the context window is checked against the configuration and the longest chapter`() = runTest {
        val small = { FakeLlmClient().apply { health = LlmHealth(true, true, modelContextLength = 8192) } }

        val tooLarge = doctor(project("llm: {context_tokens: 32768}\n"), small())[Kind.CONTEXT]!!
        assertEquals(Status.WARNING, tooLarge.status)
        assertTrue(tooLarge.message.contains("more than the model's maximum"), tooLarge.message)

        val longChapter = "word ".repeat(30_000)
        val wontFit = doctor(project(draft = longChapter), small())[Kind.CONTEXT]!!
        assertEquals(Status.WARNING, wontFit.status)
        assertTrue(wontFit.message.contains("does not fit"), wontFit.message)
    }

    @Test
    fun `source, chapter and contract problems are reported and the other checks still run`() = runTest {
        val dir = root.resolve("broken")
        write(dir, "arbiter.yaml", "source: {type: markdown, path: missing.md}\n")
        val report = doctor(loader.load(dir))

        assertEquals(Status.ERROR, report[Kind.SOURCE]!!.status)
        assertTrue(report[Kind.SOURCE]!!.message.contains("missing.md"), report[Kind.SOURCE]!!.message)
        assertEquals(Status.INFO, report[Kind.CHAPTERS]!!.status)
        assertEquals(Status.INFO, report[Kind.CONTRACTS]!!.status)
        assertEquals(Status.OK, report[Kind.BACKEND]!!.status)
        assertEquals(Status.OK, report[Kind.CACHE]!!.status)
        assertFalse(report.ok)
        assertFalse(report.backendUnavailable)
    }

    @Test
    fun `contract errors and warnings are summarised`() = runTest {
        val project = project()
        write(project.dir, "contracts/broken.yaml", "chapter: chapter\nmust_occur: [unclosed\n")
        val contracts = doctor(project)[Kind.CONTRACTS]!!
        assertEquals(Status.ERROR, contracts.status)
        assertTrue(contracts.message.contains("1 error"), contracts.message)
        assertTrue(contracts.hint!!.contains("arbiter contracts"))
    }

    @Test
    fun `the cache check probes a real folder and reports when caching is off`() = runTest {
        val project = project()
        Files.createDirectories(project.cacheDir!!)
        val writable = doctor(project)[Kind.CACHE]!!
        assertEquals(Status.OK, writable.status)
        assertTrue(writable.message.endsWith("(writable)"))
        assertTrue(project.cacheDir!!.listDirectoryEntries().isEmpty(), "the probe file is removed")

        Files.delete(project.cacheDir!!)
        Files.writeString(project.cacheDir!!, "not a folder")
        assertEquals(Status.ERROR, doctor(project)[Kind.CACHE]!!.status)

        assertEquals(Status.INFO, doctor(project("cache: {enabled: false}\n"))[Kind.CACHE]!!.status)
    }

    @Test
    fun `a cache moved out of a Neo library is a config warning`() = runTest {
        val lib = root.resolve("lib")
        write(lib, "library.json", "{}")
        write(lib, "chapter.md", "Text.\n")
        write(lib, "arbiter.yaml", "source: {type: file, path: chapter.md}\n")
        val report = doctor(loader.load(lib))
        assertEquals(Status.WARNING, report[Kind.CONFIG]!!.status)
        assertTrue(report[Kind.CONFIG]!!.message.contains("inside the Neo library"))
        assertTrue(report[Kind.CACHE]!!.message.startsWith(root.resolve("user-cache").toString()), report[Kind.CACHE]!!.message)
    }

    @Test
    fun `a directly wired facade reports what it can`() = runTest {
        val chapter = TestChapters.chapter()
        val arbiter = Arbiter(
            object : ie.stu.arbiter.ingest.ManuscriptSource {
                override val description = "memory"
                override fun chapters() = listOf(chapter.ref)
                override fun load(chapterId: String) = chapter
                override fun watchTargets() = emptyList<ie.stu.arbiter.ingest.WatchTarget>()
                override fun affectedChapters(changedFile: Path) = emptySet<String>()
            },
            object : ie.stu.arbiter.contracts.ContractSource {
                override fun contractsFor(chapter: ie.stu.arbiter.ingest.ManuscriptChapter) = ie.stu.arbiter.contracts.ContractSet.EMPTY
                override fun watchTargets() = emptyList<ie.stu.arbiter.ingest.WatchTarget>()
                override fun lint(chapters: List<ie.stu.arbiter.ingest.ChapterRef>) = emptyList<ie.stu.arbiter.contracts.ContractWarning>()
            },
            FakeLlmClient(),
        )
        val report = arbiter.doctor()
        assertEquals(Status.INFO, report[Kind.CONFIG]!!.status)
        assertEquals(Status.WARNING, report[Kind.CONTRACTS]!!.status, "no contracts at all")
        assertEquals(Status.INFO, report[Kind.CACHE]!!.status)
    }
}
