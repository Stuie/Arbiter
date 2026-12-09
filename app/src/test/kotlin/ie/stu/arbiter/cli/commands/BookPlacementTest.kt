package ie.stu.arbiter.cli.commands

import ie.stu.arbiter.cli.CliTestSupport
import ie.stu.arbiter.cli.CliTestSupport.Answer
import ie.stu.arbiter.cli.CliTestSupport.cli
import ie.stu.arbiter.cli.CliTestSupport.run
import ie.stu.arbiter.cli.CliTestSupport.write
import ie.stu.arbiter.cli.ScriptedWatcher
import ie.stu.arbiter.llm.LlmRequest
import ie.stu.arbiter.testing.FakeLlmClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Placed book contracts, canon and continuity, checked chapter by chapter (decisions 1006 and 1008). */
class BookPlacementTest {

    @TempDir
    lateinit var dir: Path

    private val json = Json { ignoreUnknownKeys = true }

    private val texts = mapOf(
        "01" to "Ilse boarded the ferry at dawn and paid with her brother's last coin.\n",
        "02" to "At the salt works Orrin limped across the yard. It was Orrin who forged the manifest, she realised.\n",
        "03" to "In the reckoning Ilse named the forger before the magistrate.\n",
    )

    private val bookFile = """
        ---
        book: true
        ---
        ## Must occur
        ### In 1 and 3
        - Ilse mentions her brother
        ### Somewhere
        - Orrin limps
        ### First in 3
        - The forger is named
        ## Must not
        - A mobile phone appears
        ## Continuity
        - state_after
    """.trimIndent() + "\n"

    private fun project() {
        write(dir, "arbiter.yaml", "source:\n  type: folder\n  path: chapters\n")
        texts.forEach { (n, text) -> write(dir, "chapters/$n/draft.md", text) }
        write(dir, "chapters/01/contracts.md", "## State after\n- Ilse is on the ferry\n")
        write(dir, "chapters/02/contracts.md", "## Must occur\n- Orrin appears\n")
        write(dir, "contracts/book.md", bookFile)
    }

    private val CONTRACT = Regex("<contract id=\"(c\\d+)\" name=\"([^\"]*)\" category=\"([^\"]*)\"")

    /** The chapter a request is about, by its text. */
    private fun chapterOf(request: LlmRequest): String = texts.entries.first { (_, t) -> t.trim().take(30) in request.user }.key

    /**
     * A model that answers from the texts: Ilse mentions her brother only in 1 (so "in 1 and 3" fails in 3), Orrin
     * limps in 2, and the forger is named in 2 (too early) and 3.
     */
    private fun storyModel(): FakeLlmClient = FakeLlmClient().respondWith { request ->
        val chapter = chapterOf(request)
        val categories = CONTRACT.findAll(request.user).associate { it.groupValues[2] to it.groupValues[3] }
        CliTestSupport.reply(request) { path ->
            val text = texts.getValue(chapter)
            when {
                path == "book.must_occur[0]" -> if ("brother" in text) Answer("fully_met", listOf("her brother's last coin")) else Answer("not_addressed")
                path == "book.must_occur[1]" -> if ("limped" in text) Answer("fully_met", listOf("Orrin limped across the yard")) else Answer("not_addressed")
                path == "book.must_occur[2]" && categories[path] == "must_not" ->
                    if ("forged" in text) Answer("present", listOf("It was Orrin who forged the manifest")) else Answer("absent")
                path == "book.must_occur[2]" -> Answer("fully_met", listOf("Ilse named the forger"))
                else -> CliTestSupport.allMet(path)
            }
        }
    }

    @Test
    fun `placed contracts are combined from each chapter's answer`() {
        project()
        val llm = storyModel()
        val result = cli(dir, llm).run("verify")
        assertEquals(1, result.statusCode, result.output)
        val out = result.stdout

        assertContains(out, "2. Chapter 2   1 passed\n")
        assertContains(out, "Book   3 passed, 2 failed")
        assertContains(out, "  VIOLATED   The forger is named  (first in 3)\n")
        assertContains(out, "             already in 2. Chapter 2\n")
        assertContains(out, "             2. Chapter 2: already happens here\n")
        assertContains(out, "               \"It was Orrin who forged the manifest\"\n")
        assertContains(out, "  NOT FOUND  Ilse mentions her brother  (in 1 and 3)\n")
        assertContains(out, "             not found in 3. Chapter 3 (1 of 2 chapters)\n")
        assertContains(out, "             3. Chapter 3: not found\n")
        assertContains(out, "  PASS       Orrin limps  (somewhere in the book; in 2. Chapter 2)\n")
        assertContains(out, "  PASS       A mobile phone appears  (every chapter; 3 chapters)\n")
        assertContains(out, "  PASS       Continuity: each chapter's state after holds in the next  (1 fact carried into the next chapter)\n")
        // Chapter 2 gets its own contract, two book contracts, a first-in twin and a continuity fact.
        assertContains(result.stderr, "Checking 2/3: Chapter 2 (1 contract + 4 for the book)")
        // One LOW and one MEDIUM call per chapter, book contracts included, and one more to read the early forger in 2
        // again (decision 0504); not-found shares are read once.
        assertEquals(7, llm.requestCount)
        assertFalse(out.contains("book.must"), "derived paths stay out of the chapter reports")

        val report = json.parseToJsonElement(cli(dir, storyModel()).run("verify", "--format", "json").stdout).jsonObject
        val first = report.getValue("book").jsonObject.getValue("results").jsonArray.map { it.jsonObject }.single { it.getValue("path").jsonPrimitive.content == "must_occur[2]" }
        assertEquals("first in 3", first.getValue("placement").jsonPrimitive.content)
        assertEquals("must_occur", first.getValue("category").jsonPrimitive.content)
        val part = first.getValue("parts").jsonArray.first().jsonObject
        assertEquals("02", part.getValue("chapter").jsonObject.getValue("id").jsonPrimitive.content)
        assertEquals("VIOLATED", part.getValue("status").jsonPrimitive.content)
        assertEquals("already happens here", part.getValue("note").jsonPrimitive.content)
        assertTrue(report.getValue("reports").jsonArray.all { r -> r.jsonObject.getValue("results").jsonArray.none { "book." in it.toString() } })
    }

    @Test
    fun `a subset run takes the other chapters' shares from the cache`() {
        project()
        assertEquals(1, cli(dir, storyModel()).run("verify").statusCode)

        val llm = storyModel()
        val subset = cli(dir, llm).run("verify", "3")
        assertEquals(0, llm.requestCount, "everything is cached")
        assertContains(subset.stdout, "Book   2 passed, 2 failed")
        assertContains(subset.stdout, "already in 2. Chapter 2")
        // "Orrin limps" (somewhere) involves chapter 3 too; continuity is limited to chapter 3's facts.
        assertContains(subset.stdout, "Orrin limps")
        assertFalse(subset.stdout.contains("Continuity"), subset.stdout)

        // Without a cache, the other chapters' shares are not checked in this run.
        val fresh = cli(dir, storyModel()).run("verify", "--no-cache", "3")
        assertContains(fresh.stdout, "  SKIPPED    Orrin limps  (somewhere in the book; not found yet; 1. Chapter 1, 2. Chapter 2 not checked in this run)")
    }

    @Test
    fun `an unwritten chapter's shares are skipped`() {
        project()
        write(dir, "chapters/03/draft.md", "")
        val result = cli(dir, storyModel()).run("verify")
        assertContains(result.stdout, "  SKIPPED    Ilse mentions her brother  (in 1 and 3; 1 of 2 chapters checked; 3. Chapter 3 not written yet)")
        // The early reveal in chapter 2 is still found.
        assertContains(result.stdout, "  VIOLATED   The forger is named  (first in 3)")
        assertContains(result.stdout, "  PASS       A mobile phone appears  (every chapter; 2 chapters)")
    }

    @Test
    fun `watch shows how the book changed`() {
        project()
        val watcher = ScriptedWatcher(listOf(setOf(dir.resolve("chapters/03/draft.md"))))
        var thirdChapterCalls = 0
        val llm = FakeLlmClient().respondWith { request ->
            val chapter = chapterOf(request)
            val categories = CONTRACT.findAll(request.user).associate { it.groupValues[2] to it.groupValues[3] }
            val first = chapter == "03" && categories.values.contains("must_occur") && thirdChapterCalls++ == 0
            CliTestSupport.reply(request) { path ->
                when {
                    categories[path] == "must_not" || categories[path] == "canon" -> Answer("absent")
                    path == "book.must_occur[0]" && first -> Answer("not_addressed")
                    else -> CliTestSupport.allMet(path)
                }
            }
        }
        val result = cli(dir, llm, watcher = watcher.factory).run("watch", "--no-cache")
        assertEquals(0, result.statusCode, result.output)
        val (initial, second) = result.stdout.split("Re-checked Chapter 3").also { assertEquals(2, it.size, result.stdout) }
        assertContains(initial, "Book   4 passed, 1 failed")
        assertContains(initial, "  NOT FOUND  Ilse mentions her brother  (in 1 and 3)")
        assertContains(second, "Book   5 passed  (was 4 passed, 1 failed)\n")
        assertContains(second, "  PASS       Ilse mentions her brother  (in 1 and 3; 2 chapters)  (was not found)\n")
        assertFalse(second.contains("Orrin limps"), "book results that did not change and pass are not repeated")
    }
}
