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
        assertContains(result.stdout, "Chapter:   Chapter 1 [id: chapter]")
        assertContains(result.stdout, "Summary: 2/3 satisfied")
        assertContains(result.stdout, "Run 2")
        assertContains(result.stdout, "must_occur[0]: not found -> satisfied")
        assertContains(result.stdout, "Summary: 3/3 satisfied")
        assertContains(result.stderr, "Watching 2 folders for changes")
        assertContains(result.stderr, "chapter.md changed; re-checking Chapter 1")
        assertContains(result.stderr, "Stopped watching.")
    }

    @Test
    fun `a run without changes says so`() {
        project(dir)
        val watcher = ScriptedWatcher(listOf(setOf(dir.resolve("chapter.md"))))
        val result = cli(dir, model(), watcher = watcher.factory).run("watch", "--no-cache")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "No status changes.")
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
