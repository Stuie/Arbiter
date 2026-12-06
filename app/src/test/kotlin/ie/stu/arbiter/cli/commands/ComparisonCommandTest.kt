package ie.stu.arbiter.cli.commands

import ie.stu.arbiter.cli.CliTestSupport
import ie.stu.arbiter.cli.CliTestSupport.cli
import ie.stu.arbiter.cli.CliTestSupport.run
import ie.stu.arbiter.cli.CliTestSupport.write
import ie.stu.arbiter.cli.ScriptedWatcher
import ie.stu.arbiter.llm.LlmRequest
import ie.stu.arbiter.llm.LlmResponse
import ie.stu.arbiter.testing.FakeLlmClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Comparisons in steps: `see` in chapter contracts and `across` in the book file (decisions 1009–1011). */
class ComparisonCommandTest {

    @TempDir
    lateinit var dir: Path

    private val texts = mapOf(
        "01" to "Ilse boarded the ferry at dawn.\n\nCaptain Orrin limped on his left leg as he took the rope.\n\nShe promised Jonah she would clear his debt by midsummer.\n",
        "02" to "The salt works stank of brine.\n\nOrrin came down the steps, favouring his right leg.\n\nIlse counted the coins onto Harrow's desk.\n",
    )

    private fun project() {
        write(dir, "arbiter.yaml", "source:\n  type: folder\n  path: chapters\n")
        texts.forEach { (n, text) -> write(dir, "chapters/$n/draft.md", text) }
        write(dir, "chapters/02/contracts.md", "## Must occur\n- Ilse keeps the promise she made to her brother (see 1)\n- Orrin appears\n")
        write(dir, "contracts/book.md", "---\nbook: true\n---\n## Across chapters\n- Captain Orrin's limp is described the same way throughout\n")
    }

    private val QUESTION = Regex("<question id=\"(q\\d+)\">([\\s\\S]*?)</question>")
    private val NOTE_ID = Regex("(?m)^(n\\d+): ")

    /** Notes from sentences with the topic's keywords; the promise partly kept; the limp contradicted and upheld. */
    private fun model(): FakeLlmClient = FakeLlmClient().respondWith { request -> LlmResponse(answer(request)) }

    private fun answer(request: LlmRequest): String {
        val system = request.system.orEmpty()
        return when {
            "taking notes on one chapter" in system -> {
                val text = texts.values.first { it.lines().first() in request.user }
                val answers = QUESTION.findAll(request.user).map { m ->
                    val keywords = if ("limp" in m.groupValues[2]) listOf("leg") else listOf("promised", "coins")
                    val notes = text.trim().split("\n\n").filter { s -> keywords.any { it in s } }.map { s ->
                        buildJsonObject {
                            put("fact", s.substringBefore(" ", s) + " " + s.substringAfter(" ").take(20))
                            put("quote", s)
                        }
                    }
                    buildJsonObject {
                        put("id", m.groupValues[1])
                        put("notes", JsonArray(notes))
                    }
                }.toList()
                buildJsonObject { put("answers", JsonArray(answers)) }.toString()
            }
            "You decide whether a requirement" in system -> buildJsonObject {
                val limp = "limp" in request.user.substringBefore("</requirement>")
                put("notes", JsonArray(NOTE_ID.findAll(request.user).map { JsonPrimitive(it.groupValues[1]) }.toList()))
                put("verdict", if (limp) "contradicted" else "partially_met")
                put("confidence", "high")
                put("explanation", if (limp) "Chapter 1 has the left leg, chapter 2 the right." else "The debt is paid, but the promise is not mentioned.")
            }.toString()
            "A first reading of notes" in system -> """{"answer": "upheld", "reason": "The legs differ."}"""
            else -> CliTestSupport.reply(request, CliTestSupport::allMet).text
        }
    }

    private fun chapterTags(request: LlmRequest): Int = Regex("<chapter[ >]").findAll(request.user).count()

    @Test
    fun `see contracts are reported with their chapter and across comparisons in the book`() {
        project()
        val llm = model()
        val result = cli(dir, llm).run("verify")
        assertEquals(1, result.statusCode, result.output)
        val out = result.stdout

        assertContains(out, "2. Chapter 2   1 passed, 1 failed\n")
        assertContains(out, "  PARTIAL    Ilse keeps the promise she made to her brother")
        assertContains(out, "             The debt is paid, but the promise is not mentioned.\n")
        assertContains(out, "             \"She promised Jonah she would clear his debt by midsummer.\"  (in 1. Chapter 1)\n")
        assertContains(out, "             \"Ilse counted the coins onto Harrow's desk.\"\n")

        assertContains(out, "Book   1 failed")
        assertContains(out, "  VIOLATED   Captain Orrin's limp is described the same way throughout  (across every chapter)\n")
        assertContains(out, "             Chapter 1 has the left leg, chapter 2 the right.\n")
        assertContains(out, "             1. Chapter 1: 1 note\n")
        assertContains(out, "               \"Captain Orrin limped on his left leg as he took the rope.\"\n")
        assertContains(out, "             2. Chapter 2: 1 note\n")

        assertContains(result.stderr, "Checking 2/2: Chapter 2 (2 contracts)")
        assertContains(result.stderr, "Comparing: taking notes in 1 chapter")
        assertContains(result.stderr, "Comparing chapters: taking notes in 2 chapters")
        assertContains(result.stderr, "Comparing chapters: confirming possible problems")

        // Chapter 2's own call; the see contract's two notes calls and decision; the across comparison's two notes
        // calls, decision and confirmation. Never two chapters in one call.
        assertEquals(8, llm.requestCount)
        assertTrue(llm.requests.all { chapterTags(it) <= 1 }, "no call carries more than one chapter's text")

        // Everything is cached: a second run asks nothing and reports the same.
        val again = model()
        val second = cli(dir, again).run("verify")
        assertEquals(0, again.requestCount)
        assertEquals(out, second.stdout)

        // A subset run lists the comparison that involves its chapter, from the cache.
        val subset = model()
        val one = cli(dir, subset).run("verify", "1")
        assertEquals(0, subset.requestCount)
        assertContains(one.stdout, "  VIOLATED   Captain Orrin's limp is described the same way throughout  (across every chapter)\n")
    }

    @Test
    fun `JSON evidence names the chapter a quote is from`() {
        project()
        val report = Json.parseToJsonElement(cli(dir, model()).run("verify", "--format", "json").stdout).jsonObject
        val chapter2 = report.getValue("reports").jsonArray.map { it.jsonObject }.single { it.getValue("chapter").jsonObject.getValue("id").jsonPrimitive.content == "02" }
        val promise = chapter2.getValue("results").jsonArray.map { it.jsonObject }.single { it.getValue("contract").jsonObject.getValue("path").jsonPrimitive.content == "must_occur[0]" }
        val evidence = promise.getValue("evidence").jsonArray.map { it.jsonObject }
        assertEquals("01", evidence[0].getValue("chapter").jsonObject.getValue("id").jsonPrimitive.content)
        assertEquals("1", promise.getValue("contract").jsonObject.getValue("comparison").jsonObject.getValue("see").jsonPrimitive.content)
        val across = report.getValue("book").jsonObject.getValue("results").jsonArray.map { it.jsonObject }.single()
        assertEquals("across", across.getValue("category").jsonPrimitive.content)
        assertEquals("across every chapter", across.getValue("placement").jsonPrimitive.content)
        assertEquals("VIOLATED", across.getValue("status").jsonPrimitive.content)
    }

    @Test
    fun `saving a chapter that another refers to re-checks both`() {
        project()
        val watcher = ScriptedWatcher(listOf(setOf(dir.resolve("chapters/01/draft.md"))))
        val result = cli(dir, model(), watcher = watcher.factory).run("watch")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stderr, "re-checking Chapter 1, Chapter 2")
    }

    @Test
    fun `contracts shows what each comparison refers to and, with verbose, its questions`() {
        project()
        val result = cli(dir, model()).run("--verbose", "contracts")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "  must_occur[0]  Ilse keeps the promise she made to her brother\n                 compared with 1. Chapter 1\n")
        assertContains(result.stdout, "asks Chapter 1: Note every fact in this chapter that bears on this: Ilse keeps the promise she made to her brother")
        assertContains(result.stdout, "then asks Chapter 2, with those notes: ")
        assertContains(result.stdout, "decides: Ilse keeps the promise she made to her brother")
        assertContains(result.stdout, "    across[0]  Captain Orrin's limp is described the same way throughout\n               across every chapter\n")
        assertContains(result.stdout, "asks each chapter: Note every fact in this chapter that bears on this: Captain Orrin's limp")
    }
}
