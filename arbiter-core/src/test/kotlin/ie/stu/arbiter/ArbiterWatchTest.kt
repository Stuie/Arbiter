package ie.stu.arbiter

import ie.stu.arbiter.FacadeFixtures.write
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.contracts.ContractSource
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.ManuscriptSource
import ie.stu.arbiter.ingest.WatchTarget
import ie.stu.arbiter.llm.LlmResponse
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.project.Project
import ie.stu.arbiter.project.ProjectLoader
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.testing.TestChapters
import ie.stu.arbiter.testing.TestContracts
import ie.stu.arbiter.verifier.Replies
import ie.stu.arbiter.verifier.VerificationEvent
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** [Arbiter.watch]: runs, routing, deltas and failures (finding F29, decision 0805). */
class ArbiterWatchTest {

    @TempDir
    lateinit var root: Path

    private val loader by lazy { ProjectLoader(fallbackCacheRoot = root.resolve("user-cache"), userHome = root) }

    /** The CLAUDE.md layout: chapters/01 and chapters/02, each with a draft and a contracts file. */
    private fun folderNovel(): Project {
        val dir = root.resolve("novel")
        write(dir, "chapters/01/draft.md", "Renick Val wiped the sweat from his forehead.\n")
        write(dir, "chapters/01/contracts.yaml", "must_occur:\n  - \"Renick wipes his forehead\"\n")
        write(dir, "chapters/02/draft.md", "The harbour was calm that night.\n")
        write(dir, "chapters/02/contracts.yaml", "must_occur:\n  - \"The harbour lies calm at night\"\n")
        return loader.load(dir)
    }

    /** Answers `contradicted`, quoting the storm, when the chapter mentions one; `fully_met` otherwise. */
    private fun stormyModel(): FakeLlmClient = FakeLlmClient().respondWith { request ->
        val storm = FacadeFixtures.chapterBlock(request).lines().firstOrNull { "storm" in it }?.trim()
        val verdict = if (storm != null) "contradicted" else "fully_met"
        val items = Replies.contractsIn(request).map { (id, _) -> Replies.item(id, verdict, *listOfNotNull(storm).toTypedArray()) }
        LlmResponse(Replies.results(*items.toTypedArray()), finishReason = LlmResponse.FINISH_STOP)
    }

    private fun ids(refs: List<ChapterRef>) = refs.map { it.id }

    @Test
    fun `the first run verifies everything, then each change re-verifies only what it affects`(): Unit = runBlocking {
        val project = folderNovel()
        val arbiter = Arbiter.open(project, llmFactory = { stormyModel() })
        val watcher = ScriptedWatcher()
        val events = Channel<WatchEvent>(Channel.UNLIMITED)
        val job = launch { arbiter.watch(settings = WatchSettings(watcher = watcher.factory)).collect { events.send(it) } }

        val first = events.receiveUntil { it is WatchEvent.RunFinished }
        val watching = assertIs<WatchEvent.Watching>(first.first())
        assertTrue(watching.targets.isNotEmpty())
        assertEquals(false, watching.polling)
        val started = first.filterIsInstance<WatchEvent.RunStarted>().single()
        assertEquals(1, started.run)
        assertEquals(listOf("01", "02"), ids(started.chapters))
        assertTrue(started.rescan)
        assertTrue(started.changedFiles.isEmpty())
        val finished = assertIs<WatchEvent.RunFinished>(first.last())
        assertEquals(listOf("01", "02"), finished.reports.map { it.chapter.id })
        assertTrue(finished.changes.all { it.before == null && it.after == VerificationStatus.SATISFIED }, finished.changes.toString())
        assertEquals(2, finished.changes.size)
        assertTrue(first.filterIsInstance<WatchEvent.Verification>().all { it.run == 1 })

        // A draft edit re-verifies only its chapter and reports what changed.
        val draft2 = write(project.dir, "chapters/02/draft.md", "A storm broke over the harbour.\n")
        watcher.send(draft2)
        val second = events.receiveUntil { it is WatchEvent.RunFinished }
        val started2 = second.filterIsInstance<WatchEvent.RunStarted>().single()
        assertEquals(2, started2.run)
        assertEquals(listOf("02"), ids(started2.chapters))
        assertEquals(setOf(draft2.toAbsolutePath().normalize()), started2.changedFiles)
        assertEquals(false, started2.rescan)
        val finished2 = assertIs<WatchEvent.RunFinished>(second.last())
        assertEquals(
            listOf(StatusChange(finished2.reports.single().chapter, ContractPath("must_occur[0]"), VerificationStatus.SATISFIED, VerificationStatus.VIOLATED)),
            finished2.changes,
        )

        // A contracts edit re-verifies only the chapter the file belongs to; unchanged verdicts are not "changes".
        val contracts1 = write(
            project.dir, "chapters/01/contracts.yaml",
            "must_occur:\n  - \"Renick wipes his forehead\"\n  - \"Renick is named in full\"\n",
        )
        watcher.send(contracts1)
        val third = events.receiveUntil { it is WatchEvent.RunFinished }
        assertEquals(listOf("01"), ids(third.filterIsInstance<WatchEvent.RunStarted>().single().chapters))
        val finished3 = assertIs<WatchEvent.RunFinished>(third.last())
        assertEquals(listOf(ContractPath("must_occur[1]")), finished3.changes.map { it.path })
        assertEquals(listOf(true, false), finished3.reports.single().results.map { it.fromCache })

        job.cancelAndJoin()
        assertTrue(watcher.cancelled, "cancelling the collection stops the watcher")
    }

    @Test
    fun `only the selected chapters are verified`(): Unit = runBlocking {
        val project = folderNovel()
        val arbiter = Arbiter.open(project, llmFactory = { stormyModel() })
        val watcher = ScriptedWatcher()
        val events = Channel<WatchEvent>(Channel.UNLIMITED)
        val job = launch { arbiter.watch(listOf("01"), settings = WatchSettings(watcher = watcher.factory)).collect { events.send(it) } }

        val first = events.receiveUntil { it is WatchEvent.RunFinished }
        assertEquals(listOf("01"), ids(first.filterIsInstance<WatchEvent.RunStarted>().single().chapters))

        watcher.send(write(project.dir, "chapters/02/draft.md", "Changed.\n"))
        watcher.send(write(project.dir, "chapters/01/draft.md", "Renick Val, changed.\n"))
        val next = events.receiveUntil { it is WatchEvent.RunFinished }
        val started = next.filterIsInstance<WatchEvent.RunStarted>().single()
        assertEquals(2, started.run, "the chapter 02 edit did not start a run")
        assertEquals(listOf("01"), ids(started.chapters))
        job.cancelAndJoin()
    }

    @Test
    fun `a backend failure ends the run but not the watch`(): Unit = runBlocking {
        val project = folderNovel()
        val llm = stormyModel().enqueueError(LlmConnectionException("Ollama is not running"))
        val arbiter = Arbiter.open(project, llmFactory = { llm })
        val watcher = ScriptedWatcher()
        val events = Channel<WatchEvent>(Channel.UNLIMITED)
        val job = launch { arbiter.watch(settings = WatchSettings(watcher = watcher.factory)).collect { events.send(it) } }

        val first = assertIs<WatchEvent.RunFinished>(events.receiveUntil { it is WatchEvent.RunFinished }.last())
        assertEquals(listOf("01"), first.failures.map { it.chapter.id })
        assertEquals(listOf("02"), ids(first.skipped))
        assertTrue(first.reports.isEmpty())

        watcher.send(project.dir.resolve("chapters/01/draft.md"))
        val second = assertIs<WatchEvent.RunFinished>(events.receiveUntil { it is WatchEvent.RunFinished }.last())
        assertEquals(listOf("01"), second.reports.map { it.chapter.id })
        assertTrue(second.failures.isEmpty())
        job.cancelAndJoin()
    }

    /** A source whose chapter list can be made to fail. */
    private class FlakySource(private val chapter: ManuscriptChapter, private val dir: Path) : ManuscriptSource {
        @Volatile
        var broken = false
        override val description = "flaky"
        override fun chapters(): List<ChapterRef> = if (broken) throw SourceException("book.json is being saved") else listOf(chapter.ref)
        override fun load(chapterId: String) = chapter
        override fun watchTargets() = listOf(WatchTarget(dir, recursive = false))
        override fun affectedChapters(changedFile: Path): Set<String>? = null
    }

    private class FixedContracts(private val set: ContractSet, private val targets: List<WatchTarget> = emptyList()) : ContractSource {
        override fun contractsFor(chapter: ManuscriptChapter) = set
        override fun watchTargets() = targets
        override fun lint(chapters: List<ChapterRef>) = emptyList<ContractWarning>()
    }

    @Test
    fun `a chapter list that cannot be read is a Problem and watching continues`(): Unit = runBlocking {
        val source = FlakySource(TestChapters.chapter(), root)
        val arbiter = Arbiter(source, FixedContracts(TestContracts.set(TestContracts.contract("must_occur[0]"))), FacadeFixtures.allMet())
        val watcher = ScriptedWatcher()
        val events = Channel<WatchEvent>(Channel.UNLIMITED)
        val job = launch { arbiter.watch(settings = WatchSettings(watcher = watcher.factory)).collect { events.send(it) } }
        events.receiveUntil { it is WatchEvent.RunFinished }

        source.broken = true
        watcher.send(root.resolve("a.md"))
        val problem = assertIs<WatchEvent.Problem>(events.receiveUntil { it is WatchEvent.Problem }.last())
        assertIs<SourceException>(problem.error)

        source.broken = false
        watcher.send(root.resolve("a.md"))
        val next = events.receiveUntil { it is WatchEvent.RunFinished }
        assertEquals(2, next.filterIsInstance<WatchEvent.RunStarted>().single().run)
        job.cancelAndJoin()
    }

    @Test
    fun `with nothing to watch there is one run and the flow stops`(): Unit = runBlocking {
        val chapter = TestChapters.chapter()
        val source = object : ManuscriptSource {
            override val description = "memory"
            override fun chapters() = listOf(chapter.ref)
            override fun load(chapterId: String) = chapter
            override fun watchTargets() = emptyList<WatchTarget>()
            override fun affectedChapters(changedFile: Path) = emptySet<String>()
        }
        val arbiter = Arbiter(source, FixedContracts(TestContracts.set(TestContracts.contract("must_occur[0]"))), FacadeFixtures.allMet())

        val events = withTimeout(30.seconds) { arbiter.watch().toList() }

        assertEquals(emptyList(), assertIs<WatchEvent.Watching>(events.first()).targets)
        assertEquals(1, events.count { it is WatchEvent.RunStarted })
        assertIs<WatchEvent.Stopped>(events.last())
    }

    @Test
    fun `unknown chapter ids fail before watching`(): Unit = runBlocking {
        val arbiter = Arbiter.open(folderNovel(), llmFactory = { stormyModel() })
        val e = runCatching { arbiter.watch(listOf("99")).toList() }.exceptionOrNull()
        assertIs<ConfigException>(e)
    }

    private fun legacyPair(): Project {
        val dir = root.resolve("chapter")
        write(dir, "draft.md", "The harbour was calm that night.\n")
        write(dir, "contracts.yaml", "must_occur:\n  - \"The harbour lies calm at night\"\n")
        return loader.load(dir)
    }

    private fun realWatcherRun(settings: WatchSettings): Unit = runBlocking {
        val project = legacyPair()
        val arbiter = Arbiter.open(project, llmFactory = { stormyModel() })
        val events = Channel<WatchEvent>(Channel.UNLIMITED)
        val job = launch { arbiter.watch(settings = settings).collect { events.send(it) } }
        events.receiveUntil { it is WatchEvent.RunFinished }

        val draft = write(project.dir, "draft.md", "A storm broke over the harbour.\n")
        Files.setLastModifiedTime(draft, FileTime.fromMillis(System.currentTimeMillis() + 5_000))
        val second = events.receiveUntil { it is WatchEvent.RunFinished }
        val started = second.filterIsInstance<WatchEvent.RunStarted>().single()
        assertEquals(2, started.run)
        assertTrue(draft.toAbsolutePath().normalize() in started.changedFiles, started.changedFiles.toString())
        val finished = assertIs<WatchEvent.RunFinished>(second.last())
        assertEquals(VerificationStatus.VIOLATED, finished.changes.single().after)
        assertTrue(second.filterIsInstance<WatchEvent.Verification>().any { it.event is VerificationEvent.Completed })
        job.cancelAndJoin()
    }

    @Test
    fun `the polling watcher picks up a real edit`() =
        realWatcherRun(WatchSettings(debounce = 100.milliseconds, polling = true, pollInterval = 100.milliseconds))

    @Test
    fun `the native watcher picks up a real edit`() = realWatcherRun(WatchSettings(debounce = 200.milliseconds))
}
