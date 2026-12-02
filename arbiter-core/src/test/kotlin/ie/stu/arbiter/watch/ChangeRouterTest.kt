package ie.stu.arbiter.watch

import ie.stu.arbiter.SourceException
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.contracts.ContractSource
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.contracts.SingleFileContractSource
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.ManuscriptSource
import ie.stu.arbiter.ingest.SingleFileSource
import ie.stu.arbiter.ingest.WatchTarget
import ie.stu.arbiter.testing.TestChapters
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class ChangeRouterTest {

    @TempDir
    lateinit var tmp: Path

    private val chaptersDir get() = tmp.resolve("chapters").norm()
    private val contractsDir get() = tmp.resolve("contracts").norm()

    private val refs = listOf(TestChapters.ref("ch-1", order = 1), TestChapters.ref("ch-2", order = 2), TestChapters.ref("ch-3", order = 3))

    /** Chapter files are `chapters/<id>.html`; `book.json` is the index (null = cannot tell). */
    private inner class FakeManuscript : ManuscriptSource {
        var chapterListings = 0
        val asked = mutableListOf<Path>()
        var failListing = false
        var failAnswer = false

        override val description = "fake"

        override fun chapters(): List<ChapterRef> {
            chapterListings++
            if (failListing) throw SourceException("book.json is half-written")
            return refs
        }

        override fun load(chapterId: String): ManuscriptChapter = TestChapters.chapter(id = chapterId)

        override fun watchTargets() = listOf(WatchTarget(chaptersDir, recursive = true))

        override fun affectedChapters(changedFile: Path): Set<String>? {
            asked.add(changedFile)
            if (failAnswer) throw UncheckedIOException(java.io.IOException("disk on fire"))
            if (!changedFile.startsWith(chaptersDir)) return emptySet()
            if (changedFile.fileName.toString() == "book.json") return null
            return setOf(changedFile.fileName.toString().removeSuffix(".html"))
        }
    }

    /** Contract files are `contracts/<chapter order>.yaml`; `shared.yaml` applies to every chapter (null). */
    private inner class FakeContracts : ContractSource {
        val asked = mutableListOf<Path>()

        override fun contractsFor(chapter: ManuscriptChapter) = ContractSet.EMPTY
        override fun watchTargets() = listOf(WatchTarget(contractsDir, recursive = false, include = listOf("*.yaml")))
        override fun lint(chapters: List<ChapterRef>): List<ContractWarning> = emptyList()

        override fun affectedChapters(changedFile: Path, chapters: List<ChapterRef>): Set<String>? {
            asked.add(changedFile)
            val name = changedFile.fileName.toString().removeSuffix(".yaml")
            if (name == "shared") return null
            return chapters.filter { it.order.toString() == name }.map { it.id }.toSet()
        }
    }

    private val manuscript = FakeManuscript()
    private val contracts = FakeContracts()
    private val router = ChangeRouter(manuscript, contracts)

    private fun changed(vararg paths: Path) = FileChanges(paths.toSet())

    @Test
    fun `chapter files map to their chapters`() {
        val result = router.route(changed(chaptersDir.resolve("ch-1.html"), chaptersDir.resolve("ch-3.html")))
        assertEquals(AffectedChapters.Only(setOf("ch-1", "ch-3")), result)
        assertEquals(0, manuscript.chapterListings, "no contract file changed, so chapters are not listed")
    }

    @Test
    fun `a contract file change affects the chapters it declares`() {
        val result = router.route(changed(contractsDir.resolve("2.yaml"), chaptersDir.resolve("ch-1.html")))
        assertEquals(AffectedChapters.Only(setOf("ch-1", "ch-2")), result)
        assertEquals(1, manuscript.chapterListings, "chapters are listed once, for the contract source")
    }

    @Test
    fun `contract sources are only asked about files under their watch targets`() {
        router.route(changed(chaptersDir.resolve("ch-1.html"), contractsDir.resolve("notes.txt")))
        assertEquals(emptyList(), contracts.asked)
    }

    @Test
    fun `cannot tell means every chapter`() {
        assertEquals(AffectedChapters.All, router.route(changed(chaptersDir.resolve("book.json"))))
        assertEquals(AffectedChapters.All, router.route(changed(contractsDir.resolve("shared.yaml"))))
    }

    @Test
    fun `a rescan means every chapter, without asking the sources`() {
        val target = manuscript.watchTargets().single()
        assertEquals(AffectedChapters.All, router.route(FileChanges(setOf(chaptersDir.resolve("ch-1.html")), setOf(target))))
        assertEquals(AffectedChapters.All, router.route(FileChanges.rescanOf(listOf(target))))
        assertEquals(emptyList(), manuscript.asked)
    }

    @Test
    fun `unrelated files affect nothing`() {
        assertEquals(AffectedChapters.NONE, router.route(changed(tmp.resolve("elsewhere.md"))))
        assertEquals(AffectedChapters.NONE, router.route(FileChanges.NONE))
    }

    @Test
    fun `source failures while routing mean every chapter`() {
        manuscript.failListing = true
        assertEquals(AffectedChapters.All, router.route(changed(contractsDir.resolve("1.yaml"))))

        manuscript.failListing = false
        manuscript.failAnswer = true
        assertEquals(AffectedChapters.All, router.route(changed(chaptersDir.resolve("ch-1.html"))))
    }

    @Test
    fun `an explicit chapter list is used instead of listing`() {
        val result = router.route(changed(contractsDir.resolve("3.yaml")), refs.take(2))
        assertEquals(AffectedChapters.NONE, result, "order 3 is not in the list given")
        assertEquals(0, manuscript.chapterListings)
    }

    @Test
    fun `the default ContractSource answer treats a covered file as affecting every chapter`() {
        val plain = object : ContractSource {
            override fun contractsFor(chapter: ManuscriptChapter) = ContractSet.EMPTY
            override fun watchTargets() = listOf(WatchTarget(contractsDir, recursive = true))
            override fun lint(chapters: List<ChapterRef>): List<ContractWarning> = emptyList()
        }
        assertEquals(AffectedChapters.All, ChangeRouter(manuscript, plain).route(changed(contractsDir.resolve("x.yaml"))))
    }

    @Test
    fun `watch targets combine every source without duplicates`() {
        val again = FakeContracts()
        assertEquals(
            manuscript.watchTargets() + contracts.watchTargets(),
            ChangeRouter(manuscript, listOf(contracts, again)).watchTargets(),
        )
    }

    @Test
    fun `with the legacy single-file sources, the draft and its contracts both map to the chapter`() {
        val draft = tmp.resolve("draft.md").also { Files.writeString(it, "Text.") }
        val yaml = tmp.resolve("contracts.yaml").also { Files.writeString(it, "must_occur:\n  - \"Something\"\n") }
        val legacy = ChangeRouter(SingleFileSource(draft), SingleFileContractSource(yaml))

        assertEquals(AffectedChapters.Only(setOf("draft")), legacy.route(changed(draft.norm())))
        assertEquals(AffectedChapters.Only(setOf("draft")), legacy.route(changed(yaml.norm())))
        assertEquals(AffectedChapters.NONE, legacy.route(changed(tmp.resolve("notes.md").norm())))
        assertEquals(
            setOf(WatchTarget.forFile(draft), WatchTarget.forFile(yaml)),
            legacy.watchTargets().toSet(),
        )
    }

    @Test
    fun `routeWith pairs batches with their chapters and drops batches that affect none`() = runTest {
        val first = changed(chaptersDir.resolve("ch-2.html"))
        val irrelevant = changed(tmp.resolve("elsewhere.md"))
        val everything = changed(chaptersDir.resolve("book.json"))

        val routed = flowOf(first, irrelevant, everything)
            .routeWith(router, StandardTestDispatcher(testScheduler))
            .toList()

        assertEquals(
            listOf(
                RoutedChanges(first, AffectedChapters.Only(setOf("ch-2"))),
                RoutedChanges(everything, AffectedChapters.All),
            ),
            routed,
        )
    }
}
