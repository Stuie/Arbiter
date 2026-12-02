package ie.stu.arbiter.e2e

import ie.stu.arbiter.Arbiter
import ie.stu.arbiter.FacadeFixtures
import ie.stu.arbiter.eval.CorpusLocation
import ie.stu.arbiter.eval.EvalCase
import ie.stu.arbiter.eval.EvalCorpus
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.project.ProjectLoader
import ie.stu.arbiter.project.ProjectOrigin
import ie.stu.arbiter.project.SourceType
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
 */
class CorpusEndToEndTest {

    @TempDir
    lateinit var root: Path

    @TestFactory
    fun `every corpus case verifies end to end through the facade`(): List<DynamicTest> =
        EvalCorpus.loadAll(CorpusLocation.corpusDir).map { case -> DynamicTest.dynamicTest(case.name) { check(case) } }

    private fun check(case: EvalCase) = runTest {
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

    private fun squash(text: String) = text.replace(Regex("\\s+"), " ").trim()
}
