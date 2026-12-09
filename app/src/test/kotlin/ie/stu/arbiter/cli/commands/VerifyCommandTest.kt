package ie.stu.arbiter.cli.commands

import com.github.ajalt.clikt.testing.test
import com.github.ajalt.mordant.rendering.AnsiLevel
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
        assertContains(result.stdout, "1. Chapter 1   3 passed\n")
        assertContains(result.stdout, "  PASS       Mara finds the forged letter\n")
        assertFalse(result.stdout.contains("Mara found the forged letter under the bar"), "no evidence for passes unless verbose")
        assertFalse(result.stdout.contains("\u001b"), "no colours when the output is not a terminal")
        assertContains(result.stderr, "Checking Chapter 1 (3 contracts)")
        assertContains(result.stderr, "Project:")
        assertFalse(result.stdout.contains("Checking"), "progress must not reach stdout")
        assertFalse(result.stderr.contains("[1/3]"), "per-contract progress only with --verbose")

        val verbose = cli(dir).run("--verbose", "verify")
        assertContains(verbose.stdout, "\"Mara found the forged letter under the bar\"")
        assertContains(verbose.stdout, "must_occur[0] in contracts")
        assertContains(verbose.stderr, "[1/3]")
    }

    @Test
    fun `a possible problem is read again unless recheck is turned off`() {
        val partly = Answer("partially_met", listOf("Mara found the forged letter under the bar"))
        val missing = { path: String -> if (path == "must_occur[0]") partly else CliTestSupport.allMet(path) }

        // One LOW and one MEDIUM call, then the partial verdict is read again at the next seed (decision 0504).
        project(dir)
        val llm = model(missing)
        val verbose = cli(dir, llm).run("--verbose", "verify", "--no-cache")
        assertEquals(1, verbose.statusCode, verbose.output)
        assertContains(verbose.stderr, "  Asking again about 1 possible problem...")
        assertEquals(listOf(42, 42, 43), llm.requests.map { it.options.seed })

        val report = json.parseToJsonElement(cli(dir, model(missing)).run("verify", "--no-cache", "--format", "json").stdout).jsonObject
        val result = report.getValue("reports").jsonArray.single().jsonObject.getValue("results").jsonArray.map { it.jsonObject }
            .single { it.getValue("contract").jsonObject.getValue("path").jsonPrimitive.content == "must_occur[0]" }
        assertEquals(listOf("PARTIAL", "PARTIAL"), result.getValue("readings").jsonArray.map { it.jsonPrimitive.content })

        val once = model(missing)
        assertEquals(1, cli(dir, once).run("verify", "--no-cache", "--no-recheck").statusCode)
        assertEquals(2, once.requestCount)

        project(dir, extraYaml = "verify:\n  recheck: false\n")
        val configured = model(missing)
        assertEquals(1, cli(dir, configured).run("verify", "--no-cache").statusCode)
        assertEquals(2, configured.requestCount)
    }

    @Test
    fun `a pass that one of three readings disputed shows why, without verbose`() {
        project(dir)
        // Partial at seed 42 only: the second and third readings find it met.
        val llm = FakeLlmClient().respondWith { request ->
            CliTestSupport.reply(request) { path ->
                if (path == "must_occur[0]" && request.options.seed == 42) {
                    Answer("partially_met", listOf("Mara found the forged letter under the bar"))
                } else {
                    CliTestSupport.allMet(path)
                }
            }
        }
        val result = cli(dir, llm).run("verify", "--no-cache")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "  PASS       Mara finds the forged letter  (medium confidence)\n")
        assertContains(result.stdout, "Arbiter: read three times (partial, satisfied, satisfied), and two of the three agree.")
        assertEquals(listOf(42, 42, 43, 44), llm.requests.map { it.options.seed })
    }

    @Test
    fun `color always colours the report, and never keeps it plain on a colour terminal`() {
        project(dir)
        val always = cli(dir).run("--color", "always", "verify")
        assertEquals(0, always.statusCode, always.output)
        assertContains(always.stdout, "\u001b[32mPASS")
        assertContains(always.stdout, "\u001b[32m3 passed")

        val auto = cli(dir).test(listOf("verify"), ansiLevel = AnsiLevel.TRUECOLOR)
        assertContains(auto.stdout, "\u001b[32mPASS")
        val never = cli(dir).test(listOf("--color", "never", "verify"), ansiLevel = AnsiLevel.TRUECOLOR)
        assertFalse(never.stdout.contains("\u001b"), never.stdout)
        assertFalse(never.stderr.contains("\u001b"), never.stderr)
    }

    @Test
    fun `an unwritten chapter is skipped without asking the model and does not fail the run`() {
        CliTestSupport.twoChapterProject(dir)
        CliTestSupport.write(dir, "chapters/02/draft.md", "")
        val llm = model()
        val result = cli(dir, llm).run("verify")

        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "1 skipped, not written yet\n  SKIPPED    Renick leaves the tavern\n")
        assertContains(result.stdout, "Total: 1 passed, 1 skipped (2 contracts in 2 chapters)")
        assertFalse(llm.requests.any { "Renick leaves the tavern" in it.user }, "the model is not asked about an unwritten chapter")

        val root = json.parseToJsonElement(cli(dir).run("verify", "--format", "json").stdout).jsonObject
        assertEquals(1, root["summary"]!!.jsonObject["skipped"]!!.jsonPrimitive.int)
        assertEquals(0, root["exitCode"]!!.jsonPrimitive.int)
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
        assertContains(result.stderr, "Checking Chapter 1")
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
        assertContains(violated.stdout, "  VIOLATED   Mara finds the forged letter\n")
    }

    @Test
    fun `verify fail_on in arbiter yaml is the default threshold`() {
        project(dir, extraYaml = "verify:\n  fail_on: never\n")
        val result = cli(dir, model { Answer("not_addressed") }).run("verify")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "1. Chapter 1   ")
        assertFalse(result.stdout.contains("passed"), result.stdout)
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
        assertContains(result.stdout, "  STOPPED  the model became unavailable: Ollama stopped answering")
        assertContains(result.stdout, "  PASS ")
        assertContains(result.stdout, "1 chapter not completely checked")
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
        assertContains(result.stdout, "1 passed")
        assertContains(result.stderr, "legacy mode")
    }

    @Test
    fun `legacy mode is found in the working folder`() {
        write(dir, "draft.md", CliTestSupport.CHAPTER_TEXT)
        write(dir, "contracts.yaml", "must_occur:\n  - \"Mara finds the forged letter\"\n")
        val result = cli(dir).run("verify")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "1 passed")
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
        assertContains(allowed.stdout, "3 passed")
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
        assertContains(result.stdout, "3 passed")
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
        val cached = cli(dir, second).run("--verbose", "verify")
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
        assertContains(text.stdout, "Total: 2 passed (2 contracts in 2 chapters)")
        assertContains(text.stderr, "Checking 1/2: ")
        assertContains(text.stderr, "Checking 2/2: ")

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
        assertContains(result.stdout, "  PARTIAL    Mara finds the forged letter")
        assertFalse(result.stdout.contains("PASS"))
        assertContains(result.stdout, "Time: ")
        assertContains(result.stdout, "fake fake-model, prompt")
    }

    @Test
    fun `a Neo chapter with placeholders gets a reminder`() {
        val case = CliTestSupport.copyTree(CliTestSupport.corpus().resolve("alice-ch01-neo"), dir.resolve("neo"))
        val result = cli(case, model { if (it.startsWith("must_not")) Answer("absent") else Answer("fully_met") }).run("verify", "--fail-on", "never")
        assertEquals(0, result.statusCode, result.output)
        assertContains(result.stdout, "  ! 2 placeholders left in this chapter")

        val jsonResult = cli(case, model { Answer("fully_met") }).run("verify", "--format", "json", "--fail-on", "never", "--no-cache")
        val report = json.parseToJsonElement(jsonResult.stdout).jsonObject["reports"]!!.jsonArray.single().jsonObject
        assertEquals(2, report["placeholders"]!!.jsonPrimitive.int)
    }
}
