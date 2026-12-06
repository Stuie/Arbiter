package ie.stu.arbiter.cli.commands

import ie.stu.arbiter.cli.CliTestSupport.cli
import ie.stu.arbiter.cli.CliTestSupport.model
import ie.stu.arbiter.cli.CliTestSupport.project
import ie.stu.arbiter.cli.CliTestSupport.run
import ie.stu.arbiter.cli.CliTestSupport.twoChapterProject
import ie.stu.arbiter.cli.CliTestSupport.write
import ie.stu.arbiter.cli.output.VerifyRun
import ie.stu.arbiter.project.FailOn
import ie.stu.arbiter.model.VerificationStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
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
import kotlin.test.assertTrue

/** The book section of `verify`, `--final`, and book files in `contracts` and `chapters` (decisions 1000–1005). */
class BookCommandTest {

    @TempDir
    lateinit var dir: Path

    private val json = Json { ignoreUnknownKeys = true }

    private fun book(text: String) = write(dir, "contracts/book.md", "---\nbook: true\n---\n$text")

    @Test
    fun `without a book file or final there is no book section`() {
        project(dir)
        val result = cli(dir).run("verify")
        assertEquals(0, result.statusCode, result.output)
        assertFalse(result.stdout.contains("Book"), result.stdout)

        val report = json.parseToJsonElement(cli(dir).run("verify", "--format", "json").stdout).jsonObject
        assertEquals(JsonNull, report["book"])
    }

    @Test
    fun `a book file adds progress and its targets, and a limit that is passed fails the run`() {
        project(dir)
        book("## Targets\n- words: 80,000 to 95,000\n- chapter words: at most 10\n- \"tavern\": at most 3\n")
        val result = cli(dir).run("verify")

        assertEquals(1, result.statusCode, result.output)
        assertContains(result.stdout, "Book   1 passed, 1 failed")
        assertContains(result.stdout, "  Progress: 29 of 80,000–95,000 words (0%); 1 chapter")
        assertContains(result.stdout, "  VIOLATED   Chapter words: at most 10\n")
        assertContains(result.stdout, "1 chapter over 10")
        assertContains(result.stdout, "1. Chapter 1: 29 words")
        assertContains(result.stdout, "  PASS       \"tavern\": at most 3  (used 1 time)")
        assertFalse(result.stdout.contains("Words: 80,000"), "a minimum not yet reached is progress, not a result")
        assertContains(result.stdout, "Book: 1 passed, 1 failed")
    }

    @Test
    fun `final makes minimums requirements and adds the finishing checks`() {
        project(dir)
        book("## Targets\n- words: at least 20\n")
        assertEquals(0, cli(dir).run("verify").statusCode)
        val final = cli(dir).run("verify", "--final")
        assertEquals(0, final.statusCode, final.output)
        assertContains(final.stdout, "PASS       Words: at least 20  (29 words)")
        assertContains(final.stdout, "PASS       No placeholders left")
        assertContains(final.stdout, "PASS       Every chapter written")

        book("## Targets\n- words: at least 2,000\n")
        assertEquals(0, cli(dir).run("verify").statusCode)
        val short = cli(dir).run("verify", "--final")
        assertEquals(1, short.statusCode, short.output)
        assertContains(short.stdout, "VIOLATED   Words: at least 2,000")
        assertContains(short.stdout, "29 words, 1,971 short")
    }

    @Test
    fun `final fails a run with an unwritten chapter, even without a book file`() {
        twoChapterProject(dir)
        write(dir, "chapters/02/draft.md", "")

        val drafting = cli(dir).run("verify")
        assertEquals(0, drafting.statusCode, drafting.output)
        assertFalse(drafting.stdout.contains("Book"), drafting.stdout)

        val final = cli(dir).run("verify", "--final")
        assertEquals(1, final.statusCode, final.output)
        assertContains(final.stdout, "Book   1 passed, 1 failed")
        assertContains(final.stdout, "VIOLATED   Every chapter written")
        assertContains(final.stdout, "2. Chapter 2: not written yet")
        assertContains(final.stdout, "Progress: ")
        assertContains(final.stdout, "1 chapter not written yet")
    }

    @Test
    fun `final makes skipped contracts count as not found`() {
        val drafting = VerifyRun(emptyList())
        val final = VerifyRun(emptyList(), final = true)
        assertFalse(drafting.triggers(VerificationStatus.SKIPPED))
        assertTrue(final.triggers(VerificationStatus.SKIPPED))
        assertFalse(final.copy(failOn = FailOn.VIOLATED).triggers(VerificationStatus.SKIPPED))
        assertFalse(final.triggers(VerificationStatus.SATISFIED))
    }

    @Test
    fun `the json report carries the book with its progress and results`() {
        project(dir)
        book("## Targets\n- words: 80,000 to 95,000\n- chapter words: at most 10\n")
        val report = json.parseToJsonElement(cli(dir).run("verify", "--format", "json").stdout).jsonObject
        val book = report.getValue("book").jsonObject
        assertFalse(book.getValue("final").jsonPrimitive.boolean)
        assertEquals(listOf("contracts/book.md"), book.getValue("sources").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(29, book.getValue("progress").jsonObject.getValue("words").jsonPrimitive.int)
        assertEquals(80_000, book.getValue("progress").jsonObject.getValue("wordsTarget").jsonObject.getValue("min").jsonPrimitive.int)
        val result = book.getValue("results").jsonArray.single().jsonObject
        assertEquals("targets.chapter_words", result.getValue("path").jsonPrimitive.content)
        assertEquals("VIOLATED", result.getValue("status").jsonPrimitive.content)
        assertEquals("chapter", result.getValue("parts").jsonArray.single().jsonObject.getValue("chapter").jsonObject.getValue("id").jsonPrimitive.content)
        assertEquals(1, book.getValue("summary").jsonObject.getValue("violated").jsonPrimitive.int)
    }

    @Test
    fun `contracts lists the book with what each placement selects`() {
        twoChapterProject(dir)
        write(
            dir, "contracts/book.md",
            "---\nbook: true\n---\n## Targets\n- words: 80k to 95k\n## Groups\n- opening: 1\n" +
                "## Must occur\n### Somewhere in opening\n- Mara finds the letter\n### In 2 and 3\n- Renick leaves\n",
        )
        val result = cli(dir).run("contracts")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "Book\n  From: contracts/book.md")
        assertContains(result.stdout, "    Words: 80,000 to 95,000")
        assertContains(result.stdout, "    opening: 1 = 1. Chapter 1")
        assertContains(result.stdout, "somewhere in opening: 1. Chapter 1")
        assertContains(result.stdout, "in 2 and 3: 2. Chapter 2")
        assertContains(result.output, "'3' matches no chapter")

        val listing = json.parseToJsonElement(cli(dir).run("contracts", "--format", "json").stdout).jsonObject
        val contracts = listing.getValue("book").jsonObject.getValue("contracts").jsonArray
        assertEquals(listOf("01"), contracts[0].jsonObject.getValue("chapters").jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `chapters shows the words target`() {
        project(dir)
        book("## Targets\n- words: 80,000 to 95,000\n")
        val result = cli(dir).run("chapters")
        assertContains(result.stdout, "1 chapter, 29 words (target 80,000–95,000)")
        val listing = json.parseToJsonElement(cli(dir).run("chapters", "--format", "json").stdout).jsonObject
        assertEquals(95_000, listing.getValue("wordsTarget").jsonObject.getValue("max").jsonPrimitive.int)
    }

    @Test
    fun `a book contract rides in the chapter's own call and is reported in the book, not the chapter`() {
        project(dir)
        book("## Must occur\n- Something in every chapter\n## Canon\n- Mara is left-handed\n")
        val llm = model()
        val result = cli(dir, llm).run("verify")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "1. Chapter 1   3 passed\n")
        assertContains(result.stdout, "Book   2 passed")
        assertContains(result.stdout, "  PASS       Something in every chapter  (every chapter; in 1. Chapter 1)")
        assertContains(result.stdout, "  PASS       Canon: Mara is left-handed  (every chapter; in 1. Chapter 1)")
        assertContains(result.stdout, "Total: 3 passed (3 contracts in 1 chapter). Book: 2 passed")
        assertContains(result.stderr, "Checking Chapter 1 (3 contracts + 2 for the book)")
        // must_occur rides with the chapter's LOW batch, canon with its MEDIUM batch: still two calls.
        assertEquals(2, llm.requestCount)
    }
}
