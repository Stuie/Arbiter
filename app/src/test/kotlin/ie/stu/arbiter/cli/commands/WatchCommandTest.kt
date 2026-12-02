package ie.stu.arbiter.cli.commands

import ie.stu.arbiter.cli.CliTestSupport
import ie.stu.arbiter.cli.CliTestSupport.Answer
import ie.stu.arbiter.cli.CliTestSupport.cli
import ie.stu.arbiter.cli.CliTestSupport.model
import ie.stu.arbiter.cli.CliTestSupport.project
import ie.stu.arbiter.cli.CliTestSupport.run
import ie.stu.arbiter.cli.ScriptedWatcher
import ie.stu.arbiter.llm.LlmHealth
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
import kotlin.test.assertNotEquals

class WatchCommandTest {

    @TempDir
    lateinit var dir: Path

    /** A model that does not find the letter on its first call and finds it afterwards. */
    private fun changingModel() = run {
        var calls = 0
        model { path ->
            if (path == "must_occur[0]" && calls++ == 0) Answer("not_addressed") else CliTestSupport.allMet(path)
        }
    }

    @Test
    fun `the first run prints full reports and later runs print the status changes`() {
        project(dir)
        val watcher = ScriptedWatcher(listOf(setOf(dir.resolve("chapter.md"))))
        val result = cli(dir, changingModel(), watcher = watcher.factory).run("watch", "--no-cache")

        assertEquals(0, result.statusCode, result.output)
        val (first, second) = result.stdout.split("[12:00:00] Re-checked").also { assertEquals(2, it.size, result.stdout) }
        assertContains(first, "1. Chapter 1   2 passed, 1 failed\n")
        assertContains(first, "  NOT FOUND  Mara finds the forged letter\n")
        assertContains(second, " Chapter 1  (chapter.md changed)\n")
        assertContains(second, "1. Chapter 1   3 passed  (was 2 passed, 1 failed)\n")
        assertContains(second, "  PASS       Mara finds the forged letter  (was not found)\n")
        assertFalse(second.contains("Renick"), "contracts that did not change and still pass are not repeated")
        assertContains(result.stderr, "Watching 2 folders for changes")
        assertContains(result.stderr, "chapter.md changed; re-checking Chapter 1")
        assertContains(result.stderr, "Watching for changes. Press Ctrl+C to stop.")
        assertContains(result.stderr, "Stopped watching.")
    }

    @Test
    fun `a run without changes says so`() {
        project(dir)
        val watcher = ScriptedWatcher(listOf(setOf(dir.resolve("chapter.md"))))
        val result = cli(dir, model(), watcher = watcher.factory).run("watch", "--no-cache")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "No change: 1. Chapter 1\n")
    }

    @Test
    fun `a run without changes still lists what is failing`() {
        project(dir)
        val watcher = ScriptedWatcher(listOf(setOf(dir.resolve("chapter.md"))))
        val llm = model { if (it == "must_occur[0]") Answer("not_addressed") else CliTestSupport.allMet(it) }
        val result = cli(dir, llm, watcher = watcher.factory).run("watch", "--no-cache")
        assertEquals(1, result.stdout.split("[12:00:00] Re-checked").size - 1, result.stdout)
        val second = result.stdout.substringAfter("[12:00:00] Re-checked")
        assertContains(second, "1. Chapter 1   2 passed, 1 failed  (no change)\n  NOT FOUND  Mara finds the forged letter\n")
    }

    @Test
    fun `a book shows a total over every chapter's latest results`() {
        CliTestSupport.twoChapterProject(dir)
        val watcher = ScriptedWatcher(listOf(setOf(dir.resolve("chapters/02/draft.md"))))
        val result = cli(dir, model(), watcher = watcher.factory).run("watch", "--no-cache")
        assertEquals(0, result.statusCode, result.output)
        val second = result.stdout.substringAfter("[12:00:00] Re-checked")
        assertContains(second, "Total: 2 passed (2 contracts in 2 chapters)")
    }

    @Test
    fun `json mode prints one JSON object per run`() {
        project(dir)
        val watcher = ScriptedWatcher(listOf(setOf(dir.resolve("chapter.md"))))
        val result = cli(dir, changingModel(), watcher = watcher.factory).run("watch", "--format", "json", "--no-cache")

        assertEquals(0, result.statusCode, result.output)
        val lines = result.stdout.lines().filter { it.isNotBlank() }
        assertEquals(2, lines.size, result.stdout)
        val runs = lines.map { Json.parseToJsonElement(it).jsonObject }
        assertEquals(listOf(1, 2), runs.map { it["run"]!!.jsonPrimitive.int })
        val change = runs[1]["changes"]!!.jsonArray.single().jsonObject
        assertEquals("NOT_FOUND", change["before"]!!.jsonPrimitive.content)
        assertEquals("SATISFIED", change["after"]!!.jsonPrimitive.content)
        assertContains(runs[1]["changedFiles"]!!.jsonArray.single().jsonPrimitive.content, "chapter.md")
        assertFalse(result.stdout.contains("Watching"), "status lines stay on stderr")
    }

    @Test
    fun `an unavailable backend stops watch before it starts with exit 3`() {
        project(dir)
        val llm = model().apply { health = LlmHealth(reachable = false, modelAvailable = false, message = "Cannot reach Ollama") }
        val result = cli(dir, llm, watcher = ScriptedWatcher(emptyList()).factory).run("watch")
        assertEquals(3, result.statusCode)
        assertContains(result.stderr, "Cannot reach Ollama")
    }

    @Test
    fun `debounce must not be negative`() {
        project(dir)
        val result = cli(dir, watcher = ScriptedWatcher(emptyList()).factory).run("watch", "--debounce", "-5")
        assertNotEquals(0, result.statusCode)
        assertContains(result.stderr, "--debounce")
    }
}
