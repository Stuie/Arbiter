package ie.stu.arbiter.cli.commands

import ie.stu.arbiter.cli.CliTestSupport
import ie.stu.arbiter.cli.CliTestSupport.cli
import ie.stu.arbiter.cli.CliTestSupport.project
import ie.stu.arbiter.cli.CliTestSupport.run
import ie.stu.arbiter.cli.CliTestSupport.write
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** `chapters`, `show` and `contracts`: no model is ever called. */
class ListingCommandsTest {

    @TempDir
    lateinit var dir: Path

    private fun neoCase(): Path = CliTestSupport.copyTree(CliTestSupport.corpus().resolve("alice-ch01-neo"), dir.resolve("neo"))

    @Test
    fun `chapters lists number, id, title, words and placeholders`() {
        val case = neoCase()
        val llm = CliTestSupport.model()
        val result = cli(case, llm).run("chapters")

        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "ch-mi3k9w1b-q4zt")
        assertContains(result.stdout, "Down the Rabbit-Hole")
        assertContains(result.stdout, "1 chapter, 2,143 words, 2 placeholders")
        assertEquals(0, llm.requestCount)
        assertEquals(0, llm.healthChecks)
    }

    @Test
    fun `chapters as JSON`() {
        CliTestSupport.twoChapterProject(dir)
        val result = cli(dir).run("chapters", "--format", "json")
        assertEquals(0, result.statusCode, result.output)
        val chapters = Json.parseToJsonElement(result.stdout).jsonObject["chapters"]!!.jsonArray
        assertEquals(listOf("01", "02"), chapters.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        assertEquals(6, chapters[1].jsonObject["words"]!!.jsonPrimitive.int)
    }

    @Test
    fun `show prints exactly the chapter text on stdout`() {
        project(dir)
        val result = cli(dir).run("show", "1")
        assertEquals(0, result.statusCode, result.output)
        assertEquals(CliTestSupport.CHAPTER_TEXT.trimEnd() + "\n", result.stdout)
        assertContains(result.stderr, "Chapter 1 [id: chapter]")
        assertContains(result.stderr, "Project:", message = "show announces the project like the other project commands")
    }

    @Test
    fun `show leaves Neo ghost text out and lists the notes with --notes`() {
        val case = neoCase()
        val plain = cli(case).run("show", "Down the Rabbit-Hole")
        assertEquals(0, plain.statusCode, plain.output)
        assertFalse(plain.stdout.contains("Outline card"))

        val withNotes = cli(case).run("show", "1", "--notes")
        assertContains(withNotes.stdout, "--- Notes (not part of the text above) ---")
        assertContains(withNotes.stdout, "Placeholder (section ")
        assertContains(withNotes.stdout, "Outline card (whole chapter)")
    }

    @Test
    fun `show --normalized prints the matching form`() {
        write(dir, "arbiter.yaml", "source:\n  type: file\n  path: chapter.md\n")
        write(dir, "chapter.md", "“Hello,” she said — twice…\n")
        val result = cli(dir).run("show", "1", "--normalized")
        assertEquals(0, result.statusCode, result.output)
        assertEquals("\"hello,\" she said-twice...\n", result.stdout)
    }

    @Test
    fun `show an unknown chapter exits 2`() {
        project(dir)
        val result = cli(dir).run("show", "9")
        assertEquals(2, result.statusCode)
        assertContains(result.stderr, "No chapter matches '9'")
    }

    @Test
    fun `contracts lists each chapter's contracts`() {
        val case = neoCase()
        val result = cli(case).run("contracts")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "outline.chapter")
        assertContains(result.stdout, "15 contracts")
    }

    @Test
    fun `contracts exits 2 when a contract file has errors and lists the problem`() {
        project(dir)
        write(dir, "contracts/broken.yaml", "chapter: 1\nmust_occur: [\"unclosed\n")
        val result = cli(dir).run("contracts")
        assertEquals(2, result.statusCode, result.output)
        assertContains(result.stdout, "broken.yaml")
        assertContains(result.stdout, "error")
    }

    @Test
    fun `contracts as JSON is valid and includes the lint list`() {
        project(dir)
        val result = cli(dir).run("contracts", "--format", "json")
        assertEquals(0, result.statusCode, result.output)
        val root = Json.parseToJsonElement(result.stdout).jsonObject
        val contracts = root["chapters"]!!.jsonArray.single().jsonObject["contracts"]!!.jsonArray
        assertEquals(listOf("must_establish[0]", "must_occur[0]", "must_not[0]"), contracts.map { it.jsonObject["path"]!!.jsonPrimitive.content })
        assertContains(root.keys, "lint")
    }

    @Test
    fun `informational notes appear only with verbose`() {
        // A one-word requirement is an INFO lint note ("very short").
        project(dir, contracts = "---\nchapter: 1\n---\n## Must occur\n- Letter\n")
        val quiet = cli(dir).run("contracts")
        assertFalse(quiet.stdout.contains("info:"), quiet.stdout)
        val verbose = cli(dir).run("--verbose", "contracts")
        assertContains(verbose.stdout, "info:")
    }
}
