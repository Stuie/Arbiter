package ie.stu.arbiter.e2e

import ie.stu.arbiter.Arbiter
import ie.stu.arbiter.FacadeFixtures
import ie.stu.arbiter.eval.BookOracle
import ie.stu.arbiter.eval.CaseSourceFactory
import ie.stu.arbiter.eval.CorpusLocation
import ie.stu.arbiter.eval.EvalCase
import ie.stu.arbiter.eval.EvalCorpus
import ie.stu.arbiter.eval.ExpectedVerdict
import ie.stu.arbiter.llm.LlmResponse
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.project.ProjectLoader
import ie.stu.arbiter.project.ProjectOrigin
import ie.stu.arbiter.project.SourceType
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.verifier.Polarity
import ie.stu.arbiter.verifier.Replies
import ie.stu.arbiter.verifier.Verdict
import ie.stu.arbiter.verifier.VerificationEvent
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Every eval corpus case folder is an ordinary Arbiter project: copied to a temporary folder, loaded with
 * [ProjectLoader] from its own `arbiter.yaml`, opened with [Arbiter.open] and verified through the facade with a
 * fake model that answers each contract with its expected verdict and quote. The whole production path runs:
 * ingest, contract files, outline cards, prompt v2, reply parsing, evidence location and the cache on disk.
 *
 * A book case (decision 0707) verifies every chapter, with each chapter's shares of the book contracts in its
 * batches and the comparisons answered by [BookOracle]; then its Book section must give the expected verdicts.
 */
class CorpusEndToEndTest {

    @TempDir
    lateinit var root: Path

    @TestFactory
    fun `every corpus case verifies end to end through the facade`(): List<DynamicTest> =
        EvalCorpus.loadAll(CorpusLocation.corpusDir).map { case -> DynamicTest.dynamicTest(case.name) { check(case) } }

    private fun check(case: EvalCase) = if (case.manifest.book) checkBook(case) else runTest {
        val dir = FacadeFixtures.copyTree(case.dir, root.resolve(case.name))
        val neo = case.config.source.type == SourceType.NEO
        val library = dir.resolve(case.config.source.path)
        val libraryBefore = if (neo) FacadeFixtures.snapshot(library) else emptyMap()

        val project = ProjectLoader(fallbackCacheRoot = root.resolve("fallback")).load(dir)
        assertEquals(ProjectOrigin.ConfigFile(dir.resolve("arbiter.yaml").toAbsolutePath().normalize()), project.origin)
        assertTrue(project.warnings.isEmpty(), project.warnings.toString())
        val llm = FacadeFixtures.perfectModel(case)
        val arbiter = Arbiter.open(project, llmFactory = { llm })

        val chapter = arbiter.selectChapters(listOfNotNull(case.manifest.chapter)).single()
        val events = arbiter.verify(listOf(chapter.id)).toList()

        assertTrue(events.none { it is VerificationEvent.Failed }, events.filterIsInstance<VerificationEvent.Failed>().toString())
        val report = FacadeFixtures.completed(events, chapter.id)
        assertEquals(
            case.expected.associate { it.path to it.preferred },
            report.results.associate { it.contract.path to it.status },
            "${case.name}: every contract gets its expected verdict",
        )
        for (expected in case.expected.filter { it.quotes.isNotEmpty() }) {
            val result = report.results.single { it.contract.path == expected.path }
            assertTrue(result.evidence.single().verified, "${case.name} ${expected.path}: quote located in the text")
            val span = result.evidence.single().span!!
            assertTrue(span.end <= arbiter.load(chapter.id).text.length)
        }
        assertTrue(report.results.none { it.status == VerificationStatus.ERROR })
        assertTrue(llm.requestCount < case.expected.size, "${case.name}: contracts are batched")

        // The cache is written in the case's project folder, then reused.
        assertEquals(dir.resolve(".arbiter/cache").toAbsolutePath().normalize(), project.cacheDir)
        assertEquals(1, project.cacheDir!!.listDirectoryEntries("*.json").size)
        val calls = llm.requestCount
        val again = FacadeFixtures.completed(arbiter.verify(listOf(chapter.id)).toList(), chapter.id)
        assertTrue(again.results.all { it.fromCache }, "${case.name}: second run answered from the cache")
        assertEquals(calls, llm.requestCount)

        if (neo) {
            val html = Files.walk(library).use { files -> files.filter { it.name == "${chapter.id}.html" }.toList() }.single()
            val ghosts = Jsoup.parse(html.toFile(), "UTF-8").select("p.ghost").map { squash(it.text()) }.filter { it.isNotEmpty() }
            assertTrue(ghosts.isNotEmpty(), "the fixture has ghost paragraphs")
            for (request in llm.requests) {
                val prose = squash(FacadeFixtures.chapterBlock(request))
                for (ghost in ghosts) assertFalse(ghost in prose, "ghost text reached the model: $ghost")
                assertFalse("⚑" in prose, "placeholder marks are not prose")
            }
            assertTrue(report.results.any { it.contract.path.value.startsWith("outline.") }, "outline cards are contracts")
            assertEquals(libraryBefore, FacadeFixtures.snapshot(library), "the Neo library is never written")
            assertFalse(project.cacheDir!!.startsWith(library.toAbsolutePath().normalize()))
        }
        arbiter.close()
    }

    private fun checkBook(case: EvalCase) = runTest {
        val dir = FacadeFixtures.copyTree(case.dir, root.resolve(case.name))
        val project = ProjectLoader(fallbackCacheRoot = root.resolve("fallback")).load(dir)
        assertTrue(project.warnings.isEmpty(), project.warnings.toString())
        val steps = BookOracle.of(case, CaseSourceFactory.PROJECT.create(case))
        var byKey: Map<String, ExpectedVerdict> = emptyMap()
        var orders: Map<String, Int> = emptyMap()
        var batches = 0
        val llm = FakeLlmClient().respondWith { request ->
            val contracts = BATCH_CONTRACT.findAll(request.user).toList()
            if (contracts.isEmpty()) return@respondWith steps.llm.complete(request)
            batches++
            val title = unescape(requireNotNull(CHAPTER_TITLE.find(request.user)) { "no chapter title" }.groupValues[1])
            val order = orders.getValue(title)
            val items = contracts.map { m ->
                val (id, path, category) = m.destructured
                val key = "$order/${unescape(path)}"
                val expected = requireNotNull(byKey[key]) { "${case.name}: no expected verdict for $key" }
                val polarity = Polarity.of(requireNotNull(ContractCategory.fromKey(category)))
                val verdict = Verdict.entries.first { it.polarity == polarity && it.status == expected.preferred }
                Replies.item(id, Replies.Answer(verdict.wire, expected.quotes.take(1)))
            }
            LlmResponse(text = Replies.results(*items.toTypedArray()), finishReason = LlmResponse.FINISH_STOP)
        }
        val arbiter = Arbiter.open(project, llmFactory = { llm })
        val chapters = arbiter.chapters()
        byKey = BookOracle.expectedByKey(case, chapters)
        orders = chapters.associate { requireNotNull(it.title) to it.order }

        val events = arbiter.verify().toList()
        assertTrue(events.none { it is VerificationEvent.Failed }, events.filterIsInstance<VerificationEvent.Failed>().toString())
        val reports = events.filterIsInstance<VerificationEvent.Completed>().map { it.report }
        assertEquals(chapters.map { it.id }, reports.map { it.chapter.id })
        val derived = arbiter.latestDerived()
        for (report in reports) {
            val order = report.chapter.order
            for (r in report.results + derived[report.chapter.id].orEmpty().values) {
                val key = "$order/${r.contract.path.value}"
                val expected = requireNotNull(byKey[key]) { "${case.name}: unexpected result $key" }
                assertEquals(expected.preferred, r.status, "${case.name} $key")
                if (expected.quotes.isNotEmpty() && r.contract.comparison?.see == null) {
                    assertTrue(r.evidence.firstOrNull()?.verified == true, "${case.name} $key: quote located")
                }
            }
        }
        val asked = reports.sumOf { it.results.size } + derived.values.sumOf { it.size }
        assertTrue(batches in chapters.size until asked, "${case.name}: shares ride in the chapters' batches ($batches calls)")

        val book = requireNotNull(arbiter.book(final = case.manifest.final))
        val bookExpected = byKey.filterKeys { it.startsWith("${ExpectedVerdict.BOOK_SCOPE}/") }
        assertEquals(bookExpected.keys, book.results.map { "${ExpectedVerdict.BOOK_SCOPE}/${it.path}" }.toSet(), case.name)
        for (b in book.results) {
            assertEquals(bookExpected.getValue("${ExpectedVerdict.BOOK_SCOPE}/${b.path}").preferred, b.status, "${case.name} book/${b.path}: ${b.note}")
        }

        // A second run is answered from the caches on disk: the chapters' results and the comparison steps.
        val calls = llm.requestCount
        val again = arbiter.verify().toList().filterIsInstance<VerificationEvent.Completed>()
        // `see` results are rebuilt from the step cache, which does not mark them fromCache; the call count covers them.
        val fresh = again.flatMap { c ->
            c.report.results.filter { !it.fromCache && it.contract.comparison?.see == null }.map { "${c.chapter.order}/${it.contract.path.value}" }
        }
        assertEquals(emptyList(), fresh, "${case.name}: second run from the cache")
        assertEquals(calls, llm.requestCount, "${case.name}: nothing is asked twice")
        arbiter.close()
    }

    private fun unescape(value: String) =
        value.replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    private fun squash(text: String) = text.replace(Regex("\\s+"), " ").trim()

    private companion object {
        val BATCH_CONTRACT = Regex("<contract id=\"(c\\d+)\" name=\"([^\"]*)\" category=\"([a-z_]+)\"")
        val CHAPTER_TITLE = Regex("<chapter title=\"([^\"]*)\"")
    }
}
