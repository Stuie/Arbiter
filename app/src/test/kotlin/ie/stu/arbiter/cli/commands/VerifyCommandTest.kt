package ie.stu.arbiter.cli.commands

import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.cli.CliTestSupport
import ie.stu.arbiter.cli.CliTestSupport.Answer
import ie.stu.arbiter.cli.CliTestSupport.cli
import ie.stu.arbiter.cli.CliTestSupport.model
import ie.stu.arbiter.cli.CliTestSupport.project
import ie.stu.arbiter.cli.CliTestSupport.run
import ie.stu.arbiter.cli.CliTestSupport.write
import ie.stu.arbiter.llm.LlmHealth
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.project.LlmBackend
import ie.stu.arbiter.project.LlmConfig
import ie.stu.arbiter.testing.FakeLlmClient
import kotlinx.serialization.json.Json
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VerifyCommandTest {

    @TempDir
    lateinit var dir: Path

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `all satisfied exits 0 with the report on stdout and progress on stderr`() {
        project(dir)
        val result = cli(dir).run("verify")

        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "Summary: 3/3 satisfied")
        assertContains(result.stdout, "[OK] must_occur[0]: satisfied, high confidence")
        assertContains(result.stdout, "Evidence: \"Mara found the forged letter under the bar\"")
        assertContains(result.stdout, "Requirement: Mara finds the forged letter")
        assertContains(result.stderr, "[1/3]")
        assertContains(result.stderr, "Project:")
        assertFalse(result.stdout.contains("[1/3]"), "progress must not reach stdout")
    }

    @Test
    fun `json output is valid JSON on its own, with spans, stats and the exit code`() {
        project(dir)
        val result = cli(dir).run("verify", "--format", "json")

        assertEquals(0, result.statusCode, result.output)
        val root = json.parseToJsonElement(result.stdout).jsonObject
        assertEquals(2, root["schemaVersion"]!!.jsonPrimitive.int)
        assertEquals(0, root["exitCode"]!!.jsonPrimitive.int)
        assertEquals("problems", root["failOn"]!!.jsonPrimitive.content)
        assertEquals(3, root["summary"]!!.jsonObject["satisfied"]!!.jsonPrimitive.int)
        assertTrue("llmCalls" in root["stats"]!!.jsonObject)
        val report = root["reports"]!!.jsonArray.single().jsonObject
        assertTrue(report["complete"]!!.jsonPrimitive.boolean)
        val decoded = json.decodeFromJsonElement(ChapterVerificationReport.serializer(), report)
        val evidence = decoded.results.first { it.contract.path.value == "must_occur[0]" }.evidence.single()
        assertTrue(evidence.verified)
        assertEquals(evidence.quote, evidence.span!!.substringOf(CliTestSupport.CHAPTER_TEXT.trimEnd()))
        assertContains(result.stderr, "[3/3]")
    }

    @Test
    fun `a not found result exits 1 by default and fail-on changes the threshold`() {
        project(dir)
        val notFound = { path: String -> if (path == "must_occur[0]") Answer("not_addressed") else CliTestSupport.allMet(path) }

        assertEquals(1, cli(dir, model(notFound)).run("verify", "--no-cache").statusCode)
        assertEquals(0, cli(dir, model(notFound)).run("verify", "--no-cache", "--fail-on", "never").statusCode)
        assertEquals(0, cli(dir, model(notFound)).run("verify", "--no-cache", "--fail-on", "violated").statusCode)

        val contradicted = { path: String ->
            if (path == "must_occur[0]") Answer("contradicted", listOf("Mara found the forged letter under the bar")) else CliTestSupport.allMet(path)
        }
        val violated = cli(dir, model(contradicted)).run("verify", "--no-cache", "--fail-on", "violated")
        assertEquals(1, violated.statusCode)
        assertContains(violated.stdout, "[!!] must_occur[0]: violated")
    }

    @Test
    fun `verify fail_on in arbiter yaml is the default threshold`() {
        project(dir, extraYaml = "verify:\n  fail_on: never\n")
        val result = cli(dir, model { Answer("not_addressed") }).run("verify")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "0/3 satisfied")
    }

    @Test
    fun `an unreachable backend exits 3 before any model call`() {
        project(dir)
        val llm = model().apply { health = LlmHealth(reachable = false, modelAvailable = false, message = "Cannot reach Ollama at http://127.0.0.1:11434. Is it running?") }
        val result = cli(dir, llm).run("verify")

        assertEquals(3, result.statusCode)
        assertContains(result.stderr, "Error: Cannot reach Ollama")
        assertContains(result.stderr, "arbiter doctor")
        assertEquals("", result.stdout)
        assertEquals(0, llm.requestCount)
    }

    @Test
    fun `json output is still one JSON document when the run stops early`() {
        project(dir)
        val llm = model().apply { health = LlmHealth(reachable = false, modelAvailable = false, message = "Cannot reach Ollama at http://127.0.0.1:1") }
        val down = cli(dir, llm).run("verify", "--format", "json")

        assertEquals(3, down.statusCode)
        val root = json.parseToJsonElement(down.stdout).jsonObject
        assertEquals(3, root["exitCode"]!!.jsonPrimitive.int)
        assertEquals(0, root["reports"]!!.jsonArray.size)
        val failure = root["failures"]!!.jsonArray.single().jsonObject
        assertTrue(failure["backendUnavailable"]!!.jsonPrimitive.boolean)
        assertContains(failure["error"]!!.jsonPrimitive.content, "Cannot reach Ollama")
        assertEquals(0, llm.requestCount)

        val unknown = cli(dir).run("verify", "no-such-chapter", "--format", "json")
        assertEquals(2, unknown.statusCode)
        val doc = json.parseToJsonElement(unknown.stdout).jsonObject
        assertEquals(2, doc["exitCode"]!!.jsonPrimitive.int)
        assertFalse(doc["failures"]!!.jsonArray.single().jsonObject["backendUnavailable"]!!.jsonPrimitive.boolean)
        assertContains(unknown.stderr, "Error:")
    }

    @Test
    fun `a missing model exits 3 with the backend's own advice`() {
        project(dir)
        val llm = model().apply {
            health = LlmHealth(reachable = true, modelAvailable = false, message = "Model 'gpt-oss:20b' is not installed. Install it with `ollama pull gpt-oss:20b`.")
        }
        val result = cli(dir, llm).run("verify")
        assertEquals(3, result.statusCode)
        assertContains(result.stderr, "ollama pull gpt-oss:20b")
    }

    @Test
    fun `a backend failure mid-run exits 3 and still prints the finished results`() {
        project(dir)
        var calls = 0
        val llm = FakeLlmClient().respondWith { request ->
            if (calls++ == 0) CliTestSupport.reply(request, CliTestSupport::allMet) else throw LlmConnectionException("Ollama stopped answering")
        }
        val result = cli(dir, llm).run("verify")

        assertEquals(3, result.statusCode, result.output)
        assertContains(result.stdout, "INCOMPLETE: the model became unavailable: Ollama stopped answering")
        assertContains(result.stdout, "[OK]")
        assertContains(result.stderr, "was not verified: Ollama stopped answering")
    }

    @Test
    fun `no project exits 2 with a clean message and no stack trace`() {
        val result = cli(dir).run("verify")
        assertEquals(2, result.statusCode)
        assertContains(result.stderr, "Error: No arbiter.yaml found")
        assertContains(result.stderr, "arbiter init")
        assertFalse(result.stderr.contains("\tat ") || result.stderr.contains("    at "), result.stderr)
    }

    @Test
    fun `debug adds the stack trace`() {
        val result = cli(dir).run("--debug", "verify")
        assertEquals(2, result.statusCode)
        assertContains(result.stderr, "ie.stu.arbiter.ConfigException")
        assertContains(result.stderr, "at ie.stu.arbiter")
    }

    @Test
    fun `an invalid arbiter yaml exits 2 naming the problem`() {
        write(dir, "arbiter.yaml", "source:\n  type: file\n  path: chapter.md\nllm:\n  modle: x\n")
        val result = cli(dir).run("verify")
        assertEquals(2, result.statusCode)
        assertContains(result.stderr, "modle")
    }

    @Test
    fun `legacy draft and contracts files are verified`() {
        val draft = write(dir, "draft.md", CliTestSupport.CHAPTER_TEXT)
        val contracts = write(dir, "contracts.yaml", "must_occur:\n  - \"Mara finds the forged letter\"\n")
        val result = cli(dir.resolve("elsewhere").also { it.toFile().mkdirs() }).run(
            "verify", "--draft", draft.toString(), "--contracts", contracts.toString(),
        )
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "Summary: 1/1 satisfied")
        assertContains(result.stderr, "legacy mode")
    }

    @Test
    fun `legacy mode is found in the working folder`() {
        write(dir, "draft.md", CliTestSupport.CHAPTER_TEXT)
        write(dir, "contracts.yaml", "must_occur:\n  - \"Mara finds the forged letter\"\n")
        val result = cli(dir).run("verify")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "1/1 satisfied")
    }

    @Test
    fun `draft without contracts is a usage error with exit 2`() {
        val draft = write(dir, "draft.md", CliTestSupport.CHAPTER_TEXT)
        val result = cli(dir).run("verify", "--draft", draft.toString())
        assertEquals(2, result.statusCode)
        assertContains(result.stderr, "--draft and --contracts must be given together")
    }

    @Test
    fun `contract file errors exit 2 unless allowed`() {
        project(dir)
        write(dir, "contracts/broken.yaml", "chapter: 1\nmust_occur: [\"unclosed\n")
        val strict = cli(dir).run("verify")
        assertEquals(2, strict.statusCode, strict.output)
        assertContains(strict.stderr, "broken.yaml")

        val allowed = cli(dir).run("verify", "--allow-contract-errors")
        assertEquals(0, allowed.statusCode, allowed.output)
        assertContains(allowed.stdout, "satisfied")
    }

    @Test
    fun `an unknown chapter exits 2 and lists the chapters`() {
        project(dir)
        val result = cli(dir).run("verify", "Epilogue")
        assertEquals(2, result.statusCode)
        assertContains(result.stderr, "No chapter matches 'Epilogue'")
        assertContains(result.stderr, "1: chapter")
    }

    @Test
    fun `a chapter can be chosen by number`() {
        project(dir)
        val result = cli(dir).run("verify", "1")
        assertEquals(0, result.statusCode, result.output)
    }

    @Test
    fun `quiet hides progress and warnings but keeps the report`() {
        project(dir)
        val result = cli(dir).run("--quiet", "verify")
        assertEquals(0, result.statusCode)
        assertEquals("", result.stderr)
        assertContains(result.stdout, "Summary:")
    }

    @Test
    fun `backend options override the configuration`() {
        project(dir, extraYaml = "llm:\n  model: configured-model\n  base_url: http://example.invalid:1\n")
        val configs = mutableListOf<LlmConfig>()
        cli(dir, configs = configs).run("verify", "--model", "other-model", "--reasoning", "off")
        assertEquals("other-model", configs.single().model)
        assertEquals("http://example.invalid:1", configs.single().baseUrl)

        configs.clear()
        cli(dir, configs = configs).run("verify", "--backend", "anthropic")
        assertEquals(LlmBackend.ANTHROPIC, configs.single().backend)
        assertNull(configs.single().model, "switching backend drops the other backend's model")
        assertNull(configs.single().baseUrl)
    }

    @Test
    fun `results are cached between runs and no-cache asks the model again`() {
        project(dir)
        // Each run closes its client, as the real program does when it exits, so every run gets a fresh one.
        val first = model()
        assertEquals(0, cli(dir, first).run("verify").statusCode)
        assertTrue(first.requestCount > 0)

        val second = model()
        val cached = cli(dir, second).run("verify")
        assertEquals(0, cached.statusCode, cached.output)
        assertEquals(0, second.requestCount, "the second run is served from the cache")
        assertContains(cached.stdout, "(cached)")
        assertContains(cached.stderr, "... satisfied (cached)")

        val third = model()
        assertEquals(0, cli(dir, third).run("verify", "--no-cache").statusCode)
        assertTrue(third.requestCount > 0)
    }

    @Test
    fun `several chapters give one report each and a total`() {
        CliTestSupport.twoChapterProject(dir)
        val text = cli(dir).run("verify")
        assertEquals(0, text.statusCode, text.output)
        assertContains(text.stdout, "Total: 2 chapters")

        val jsonResult = cli(dir).run("verify", "--format", "json", "--no-cache")
        val root = json.parseToJsonElement(jsonResult.stdout).jsonObject
        assertEquals(2, root["reports"]!!.jsonArray.size)
        assertEquals(2, root["summary"]!!.jsonObject["chapters"]!!.jsonPrimitive.int)
    }

    @Test
    fun `problems-only hides satisfied results and timings add the statistics line`() {
        project(dir)
        val result = cli(dir, model { if (it == "must_occur[0]") Answer("partially_met", listOf("Mara found the forged letter")) else CliTestSupport.allMet(it) })
            .run("verify", "--problems-only", "--timings")
        assertEquals(1, result.statusCode)
        assertContains(result.stdout, "[??] must_occur[0]: partial")
        assertFalse(result.stdout.contains("[OK]"))
        assertContains(result.stdout, "Time: ")
        assertContains(result.stdout, "fake fake-model, prompt")
    }

    @Test
    fun `a Neo chapter with placeholders gets a reminder`() {
        val case = CliTestSupport.copyTree(CliTestSupport.corpus().resolve("alice-ch01-neo"), dir.resolve("neo"))
        val result = cli(case, model { if (it.startsWith("must_not")) Answer("absent") else Answer("fully_met") }).run("verify", "--fail-on", "never")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "Reminder: 2 placeholders still in this chapter")

        val jsonResult = cli(case, model { Answer("fully_met") }).run("verify", "--format", "json", "--fail-on", "never", "--no-cache")
        val report = json.parseToJsonElement(jsonResult.stdout).jsonObject["reports"]!!.jsonArray.single().jsonObject
        assertEquals(2, report["placeholders"]!!.jsonPrimitive.int)
    }
}
