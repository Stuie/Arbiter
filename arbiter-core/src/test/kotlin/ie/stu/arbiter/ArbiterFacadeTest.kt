package ie.stu.arbiter

import ie.stu.arbiter.FacadeFixtures.write
import ie.stu.arbiter.cache.ChapterCache
import ie.stu.arbiter.cache.JsonDirectoryCacheStore
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.llm.ReasoningEffort
import ie.stu.arbiter.project.LlmConfig
import ie.stu.arbiter.project.Project
import ie.stu.arbiter.project.ProjectLoader
import ie.stu.arbiter.project.ReasoningSetting
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.verifier.VerificationEvent
import ie.stu.arbiter.verifier.VerificationStrategy
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The facade over a real project on disk, with a fake model (plan §4 INT, finding F13). */
class ArbiterFacadeTest {

    @TempDir
    lateinit var root: Path

    private val loader by lazy { ProjectLoader(fallbackCacheRoot = root.resolve("user-cache"), userHome = root) }

    private val book = """
        # The Ferry

        Ilse boarded the ferry at dawn, and the harbour fell away behind them.

        TK fix this paragraph later.

        She saw the distant lighthouse.

        # The Tide

        The tide turned against them before noon.
    """.trimIndent()

    private val ferryContracts = """
        chapter: the-ferry
        must_occur:
          - "Ilse boards the ferry at dawn"
          - "The ferry leaves the harbour behind"
          - "Ilse sees the distant lighthouse"
    """.trimIndent()

    private val tideContracts = """
        ---
        chapter: the-tide
        ---
        # Must occur
        - The tide turns against them
    """.trimIndent()

    /** A two-chapter Markdown project with [config] as its arbiter.yaml. */
    private fun novel(config: String, dir: Path = root.resolve("novel")): Project {
        write(dir, "book.md", book)
        write(dir, "plans/ferry.yaml", ferryContracts)
        write(dir, "plans/tide.md", tideContracts)
        write(dir, "arbiter.yaml", config.trimIndent())
        return loader.load(dir)
    }

    private val fullConfig = """
        source: {type: markdown, path: book.md, split: heading1}
        ingest:
          rules:
            - type: drop-blocks-matching
              pattern: "^TK\\b"
        contracts: {dir: plans}
        llm:
          model: test-model
          base_url: "http://example.invalid:1234"
          timeout_seconds: 99
          temperature: 0.3
          seed: 7
          context_tokens: 16384
          reasoning: high
        verify: {strategy: batched, max_batch: 2}
        cache: {dir: cache-here}
    """

    @Test
    fun `every configuration value reaches its component`() = runTest {
        val project = novel(fullConfig)
        val configs = mutableListOf<LlmConfig>()
        val llm = FacadeFixtures.allMet()
        val arbiter = Arbiter.open(project, llmFactory = { configs += it; llm })

        val events = arbiter.verify().toList()

        // llm: backend, model, URL and timeout go to the client factory
        val config = configs.single()
        assertEquals("test-model", config.model)
        assertEquals("http://example.invalid:1234", config.baseUrl)
        assertEquals(99, config.timeoutSeconds)
        // llm: temperature, seed, context window and reasoning go into every request
        assertTrue(llm.requests.isNotEmpty())
        for (request in llm.requests) {
            assertEquals(0.3, request.options.temperature)
            assertEquals(7, request.options.seed)
            assertEquals(16384, request.options.contextTokens)
            assertEquals(ReasoningEffort.HIGH, request.options.reasoning)
        }
        // verify.max_batch: the ferry's three contracts take two calls, the tide's one
        assertEquals(3, llm.requestCount)
        // ingest rules: the TK paragraph is never sent
        assertTrue(llm.requests.none { "TK fix" in it.user })
        assertTrue(llm.requests.any { "distant lighthouse" in it.user })
        // contracts.dir: both the YAML and the Markdown file are read
        val ferry = FacadeFixtures.completed(events, "the-ferry")
        val tide = FacadeFixtures.completed(events, "the-tide")
        assertEquals(listOf("must_occur[0]", "must_occur[1]", "must_occur[2]"), ferry.results.map { it.contract.path.value })
        assertEquals(listOf("must_occur[0]"), tide.results.map { it.contract.path.value })
        // cache.dir: one file per chapter where the config says
        assertEquals(2, project.dir.resolve("cache-here").listDirectoryEntries("*.json").size)
        assertEquals(project.dir.resolve("cache-here"), arbiter.cacheDir)

        // a second run is answered from the cache
        val again = arbiter.verify().toList()
        assertEquals(3, llm.requestCount)
        assertTrue(again.filterIsInstance<VerificationEvent.Completed>().all { c -> c.report.results.all { it.fromCache } })
    }

    @Test
    fun `strategy and reasoning settings change the calls`() = runTest {
        val project = novel(fullConfig)
        fun copy(strategy: VerificationStrategy, reasoning: ReasoningSetting) = project.copy(
            config = project.config.copy(
                verify = project.config.verify.copy(strategy = strategy),
                llm = project.config.llm.copy(reasoning = reasoning),
            ),
        )

        val single = FacadeFixtures.allMet()
        Arbiter.open(copy(VerificationStrategy.SINGLE, ReasoningSetting.AUTO), llmFactory = { single }).verify().toList()
        assertEquals(4, single.requestCount, "one call per contract")
        assertTrue(single.requests.all { it.options.reasoning == ReasoningEffort.LOW }, "auto: must_occur is in the low tier")

        val off = FacadeFixtures.allMet()
        val arbiter = Arbiter.open(copy(VerificationStrategy.BATCHED, ReasoningSetting.OFF), llmFactory = { off })
        arbiter.verify(options = arbiter.defaultOptions.copy(useCache = false)).toList()
        assertEquals(3, off.requestCount)
        assertTrue(off.requests.all { it.options.reasoning == null })
    }

    @Test
    fun `with the cache off nothing is written and every run asks the model`() = runTest {
        val project = novel("source: {type: markdown, path: book.md}\ncontracts: {dir: plans}\ncache: {enabled: false}\n")
        assertNull(project.cacheDir)
        val llm = FacadeFixtures.allMet()
        val arbiter = Arbiter.open(project, llmFactory = { llm })

        arbiter.verify().toList()
        val first = llm.requestCount
        arbiter.verify().toList()

        assertEquals(2 * first, llm.requestCount)
        assertFalse(project.dir.resolve(".arbiter").exists())
    }

    @Test
    fun `verify selects chapters by id and rejects unknown ids before any event`() = runTest {
        val arbiter = Arbiter.open(novel(fullConfig), llmFactory = { FacadeFixtures.allMet() })

        val events = arbiter.verify(listOf("the-tide")).toList()
        assertEquals(listOf("the-tide"), events.filterIsInstance<VerificationEvent.Started>().map { it.chapter.id })

        val e = assertFailsWith<ConfigException> { arbiter.verify(listOf("the-tide", "nope")).toList() }
        assertTrue(e.message!!.contains("'nope'") && e.message!!.contains("the-ferry"), e.message)
        assertEquals(listOf("the-tide"), arbiter.selectChapters(listOf("2")).map { it.id })
    }

    @Test
    fun `a chapter whose contracts have errors fails on its own unless errors are allowed`() = runTest {
        val project = novel(fullConfig)
        write(project.dir, "plans/tide-broken.yaml", "chapter: the-tide\nmust_occur: [unclosed\n")
        val llm = FacadeFixtures.allMet()
        val arbiter = Arbiter.open(project, llmFactory = { llm })

        val events = arbiter.verify(options = arbiter.defaultOptions.copy(useCache = false)).toList()

        FacadeFixtures.completed(events, "the-ferry")
        val failed = events.filterIsInstance<VerificationEvent.Failed>().single()
        assertEquals("the-tide", failed.chapter.id)
        assertIs<ConfigException>(failed.error)
        assertTrue(failed.error.message!!.contains("tide-broken.yaml"), failed.error.message)
        assertNull(failed.partialReport)
        assertEquals(1, events.count { it is VerificationEvent.Started }, "the failed chapter has no Started")

        val allowed = arbiter.verify(listOf("the-tide"), arbiter.defaultOptions.copy(useCache = false), allowContractErrors = true).toList()
        val report = FacadeFixtures.completed(allowed, "the-tide")
        assertTrue(report.warnings.any { "tide-broken.yaml" in it && "error" in it }, report.warnings.toString())
    }

    @Test
    fun `INFO lint stays out of reports but contracts and lint show everything`() = runTest {
        val dir = root.resolve("short")
        write(dir, "draft.md", "Ilse waited.\n")
        write(dir, "contracts.yaml", "must_occur:\n  - \"Ilse waits\"\n")
        val arbiter = Arbiter.open(loader.load(dir), llmFactory = { FacadeFixtures.allMet() })

        val chapter = arbiter.load(arbiter.chapters().single().id)
        assertTrue(arbiter.contracts(chapter).warnings.any { it.severity == Severity.INFO })
        val report = FacadeFixtures.completed(arbiter.verify().toList(), chapter.ref.id)
        assertTrue(report.warnings.none { "info:" in it }, report.warnings.toString())
        assertTrue(arbiter.lint().none { it.severity == Severity.ERROR })
    }

    @Test
    fun `the model client is only created when needed`() = runTest {
        var attempts = 0
        val arbiter = Arbiter.open(novel(fullConfig), llmFactory = {
            attempts++
            throw LlmAuthException("Set the ANTHROPIC_API_KEY environment variable")
        })

        assertEquals(2, arbiter.chapters().size)
        val chapter = arbiter.load("the-ferry")
        assertEquals(3, arbiter.contracts(chapter).contracts.size)
        arbiter.lint()
        assertEquals(0, attempts)

        assertFailsWith<LlmAuthException> { arbiter.verify().toList() }
        assertFailsWith<LlmAuthException> { arbiter.health() }
        val doctor = arbiter.doctor()
        assertEquals(DoctorCheck.Status.ERROR, doctor[DoctorCheck.Kind.BACKEND]!!.status)
        assertTrue(doctor.backendUnavailable)
        assertEquals(DoctorCheck.Status.OK, doctor[DoctorCheck.Kind.SOURCE]!!.status)
    }

    @Test
    fun `verifying every chapter removes the cache of chapters that no longer exist`() = runTest {
        val project = novel(fullConfig)
        val store = JsonDirectoryCacheStore(project.cacheDir!!)
        store.save(ChapterCache(chapterId = "deleted-chapter"))
        val stale = store.fileFor("deleted-chapter")
        val arbiter = Arbiter.open(project, llmFactory = { FacadeFixtures.allMet() })

        arbiter.verify(listOf("the-ferry")).toList()
        assertTrue(Files.exists(stale), "a partial run keeps other chapters' caches")
        arbiter.verify(options = arbiter.defaultOptions.copy(useCache = false)).toList()
        assertTrue(Files.exists(stale), "no pruning when the cache is not in use")
        arbiter.verify().toList()
        assertFalse(Files.exists(stale))
    }

    @Test
    fun `a backend failure stops the run, other failures only their chapter`() = runTest {
        val llm = FakeLlmClient().enqueueError(LlmConnectionException("Ollama is not running"))
        val arbiter = Arbiter.open(novel(fullConfig), llmFactory = { llm })

        val events = arbiter.verify().toList()

        assertEquals(listOf("the-ferry"), events.filterIsInstance<VerificationEvent.Started>().map { it.chapter.id })
        assertIs<LlmConnectionException>(assertIs<VerificationEvent.Failed>(events.last()).error)
    }

    @Test
    fun `two runs never verify the same chapter at the same time`() = runTest {
        val llm = FacadeFixtures.allMet().apply { latency = 5.seconds }
        val arbiter = Arbiter.open(novel(fullConfig), llmFactory = { llm })
        val options = arbiter.defaultOptions.copy(useCache = false)
        val log = mutableListOf<String>()

        val a = async { arbiter.verify(listOf("the-tide"), options).collect { log += "a:${it::class.simpleName}" } }
        val b = async { arbiter.verify(listOf("the-tide"), options).collect { log += "b:${it::class.simpleName}" } }
        a.await()
        b.await()

        val firstRun = log.first().substringBefore(':')
        val firstEnd = log.indexOfFirst { it == "$firstRun:Completed" }
        assertTrue(log.take(firstEnd + 1).all { it.startsWith("$firstRun:") }, log.toString())
        assertEquals(2, log.count { it.endsWith(":Completed") })
    }

    @Test
    fun `close releases the client and the facade cannot verify afterwards`() = runTest {
        val llm = FacadeFixtures.allMet()
        val arbiter = Arbiter.open(novel(fullConfig), llmFactory = { llm })
        arbiter.verify(listOf("the-tide")).toList()

        arbiter.close()

        assertTrue(llm.closed)
        assertFailsWith<IllegalStateException> { arbiter.verify().toList() }
    }

    @Test
    fun `close without any verification creates no client`() = runTest {
        var created: LlmClient? = null
        val arbiter = Arbiter.open(novel(fullConfig), llmFactory = { FacadeFixtures.allMet().also { created = it } })
        arbiter.close()
        assertNull(created)
    }
}
