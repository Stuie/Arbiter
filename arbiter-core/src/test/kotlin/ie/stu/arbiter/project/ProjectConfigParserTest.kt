package ie.stu.arbiter.project

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.llm.LlmOptions
import ie.stu.arbiter.llm.ReasoningEffort
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.verifier.VerificationStrategy
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectConfigParserTest {

    /** The full example from plan §3. */
    private val fullExample = """
        # arbiter.yaml
        source:
          type: neo
          path: "C:/Users/me/Documents/NEO Library"
          book: "The Long Dark"

        ingest:
          preset: auto
          rules:
            - type: drop-elements
              selector: "p.ghost, span.ph-mark"
            - type: drop-blocks-matching
              pattern: "^TK\\b"
            - type: drop-between
              start: "%%"
              end: "%%"
            - type: replace
              pattern: "\\[\\[([^\\]|]+)(\\|[^\\]]+)?\\]\\]"
              with: "${'$'}1"

        contracts:
          dir: contracts
          outline_cards: true

        llm:
          backend: ollama
          model: gpt-oss:20b
          base_url: http://127.0.0.1:11434
          api_key_env: null
          temperature: 0
          seed: 42
          context_tokens: auto
          timeout_seconds: 300
          reasoning: auto

        verify:
          strategy: batched
          max_batch: 12
          fail_on: problems

        cache:
          enabled: true
          dir: .arbiter/cache
    """.trimIndent()

    @Test
    fun `parses the full plan example`() {
        val config = ProjectConfigParser.parse(fullExample)

        assertEquals(SourceConfig(SourceType.NEO, "C:/Users/me/Documents/NEO Library", book = "The Long Dark"), config.source)
        assertEquals(IngestPreset.AUTO, config.ingest.preset)
        assertEquals(
            listOf(
                IngestRule.DropElements("p.ghost, span.ph-mark"),
                IngestRule.DropBlocksMatching("^TK\\b"),
                IngestRule.DropBetween("%%", "%%"),
                IngestRule.Replace("\\[\\[([^\\]|]+)(\\|[^\\]]+)?\\]\\]", "$1"),
            ),
            config.ingest.rules,
        )
        assertEquals(ContractsConfig("contracts", outlineCards = true), config.contracts)
        assertEquals(
            LlmConfig(
                backend = LlmBackend.OLLAMA, model = "gpt-oss:20b", baseUrl = "http://127.0.0.1:11434",
                apiKeyEnv = null, temperature = 0.0, seed = 42, contextTokens = null, timeoutSeconds = 300,
                reasoning = ReasoningSetting.AUTO,
            ),
            config.llm,
        )
        assertEquals(VerifyConfig(VerificationStrategy.BATCHED, 12, FailOn.PROBLEMS), config.verify)
        assertEquals(CacheConfig(true, ".arbiter/cache"), config.cache)
    }

    @Test
    fun `only source is required and everything else has defaults`() {
        val config = ProjectConfigParser.parse("source:\n  type: folder\n  path: chapters\n")

        assertEquals(SourceConfig(SourceType.FOLDER, "chapters"), config.source)
        assertEquals(IngestConfig(), config.ingest)
        assertEquals(ContractsConfig(), config.contracts)
        assertEquals(LlmConfig(), config.llm)
        assertEquals(VerifyConfig(), config.verify)
        assertEquals(CacheConfig(), config.cache)
        assertEquals(1.0, config.llm.temperature, "decision 0909")
        assertEquals(42, config.llm.seed)
        assertEquals(300, config.llm.timeoutSeconds)
    }

    @Test
    fun `every source type, split mode and backend value parses`() {
        val types = mapOf("neo" to SourceType.NEO, "folder" to SourceType.FOLDER, "file" to SourceType.FILE,
            "markdown" to SourceType.MARKDOWN, "docx" to SourceType.DOCX)
        types.forEach { (key, type) ->
            assertEquals(type, ProjectConfigParser.parse("source: {type: $key, path: x}").source.type)
        }
        listOf("auto" to SplitMode.AUTO, "heading1" to SplitMode.HEADING1, "heading2" to SplitMode.HEADING2, "none" to SplitMode.NONE)
            .forEach { (key, mode) ->
                assertEquals(mode, ProjectConfigParser.parse("source: {type: markdown, path: x.md, split: $key}").source.split)
            }
        mapOf("ollama" to LlmBackend.OLLAMA, "openai-compatible" to LlmBackend.OPENAI_COMPATIBLE, "anthropic" to LlmBackend.ANTHROPIC)
            .forEach { (key, backend) ->
                assertEquals(backend, ProjectConfigParser.parse("source: {type: file, path: x}\nllm: {backend: $key}").llm.backend)
            }
    }

    @Test
    fun `split pattern is accepted with split pattern`() {
        val config = ProjectConfigParser.parse(
            "source:\n  type: docx\n  path: book.docx\n  split: pattern\n  split_pattern: \"^Chapter \\\\d+\"\n"
        )
        assertEquals(SplitMode.PATTERN, config.source.split)
        assertEquals("^Chapter \\d+", config.source.splitPattern)
    }

    @Test
    fun `effective split defaults by source type`() {
        assertEquals(SplitMode.AUTO, SourceConfig(SourceType.MARKDOWN, "m.md").effectiveSplit)
        assertEquals(SplitMode.AUTO, SourceConfig(SourceType.DOCX, "m.docx").effectiveSplit)
        assertEquals(SplitMode.NONE, SourceConfig(SourceType.FILE, "m.md").effectiveSplit)
        assertEquals(SplitMode.HEADING2, SourceConfig(SourceType.MARKDOWN, "m.md", split = SplitMode.HEADING2).effectiveSplit)
    }

    @Test
    fun `context tokens accepts auto or a number`() {
        fun parse(v: String) = ProjectConfigParser.parse("source: {type: file, path: x}\nllm:\n  context_tokens: $v\n").llm.contextTokens
        assertNull(parse("auto"))
        assertNull(parse("AUTO"))
        assertNull(parse("null"))
        assertEquals(16384, parse("16384"))
        assertEquals(16384, parse("\"16384\""))
        assertFailsWith<ConfigException> { parse("lots") }
        assertFailsWith<ConfigException> { parse("512") }
    }

    @Test
    fun `reasoning setting parses including off`() {
        fun parse(v: String) = ProjectConfigParser.parse("source: {type: file, path: x}\nllm: {reasoning: $v}").llm.reasoning
        assertEquals(ReasoningSetting.OFF, parse("off"))
        assertEquals(ReasoningSetting.HIGH, parse("high"))
        assertEquals(ReasoningEffort.MEDIUM, parse("medium").effort)
        assertNull(parse("auto").effort)
    }

    @Test
    fun `nullable llm values can be set to null to send nothing`() {
        val llm = ProjectConfigParser.parse("source: {type: file, path: x}\nllm: {temperature: null, seed: null}").llm
        assertNull(llm.temperature)
        assertNull(llm.seed)
    }

    @Test
    fun `empty document is an error naming source`() {
        val e = assertFailsWith<ConfigException> { ProjectConfigParser.parse("# just a comment\n") }
        assertTrue(e.message!!.contains("source"), e.message)
        assertEquals("arbiter.yaml", e.file)
    }

    @Test
    fun `missing source is an error`() {
        val e = assertFailsWith<ConfigException> { ProjectConfigParser.parse("llm:\n  model: x\n") }
        assertTrue(e.message!!.contains("source"), e.message)
    }

    @Test
    fun `unknown keys are errors with line numbers and the valid keys`() {
        val e = assertFailsWith<ConfigException> {
            ProjectConfigParser.parse("source:\n  type: file\n  path: x\n  splitt: none\n", file = "my/arbiter.yaml")
        }
        assertEquals(4, e.line)
        assertEquals("my/arbiter.yaml", e.file)
        assertTrue(e.message!!.contains("splitt"), e.message)
        assertTrue(e.message!!.contains("split_pattern"), e.message)
        assertTrue(e.message!!.startsWith("my/arbiter.yaml, line 4"), e.message)
    }

    @Test
    fun `api keys in the file get a dedicated message`() {
        val e = assertFailsWith<ConfigException> {
            ProjectConfigParser.parse("source: {type: file, path: x}\nllm:\n  backend: anthropic\n  api_key: sk-secret\n")
        }
        assertTrue(e.message!!.contains("API keys are never read from"), e.message)
        assertTrue(e.message!!.contains("environment variable"), e.message)
        assertEquals(4, e.line)
        assertFalse(e.message!!.contains("sk-secret"), "the key value must never be echoed")
    }

    @Test
    fun `unknown keys inside a section name the key, the section and the valid keys`() {
        val e = assertFailsWith<ConfigException> {
            ProjectConfigParser.parse("source: {type: file, path: x}\nllm:\n  backend: ollama\n  temprature: 0.5\n")
        }
        assertEquals(4, e.line)
        assertTrue(e.message!!.contains("unknown key 'temprature' in 'llm'. Valid keys here:"), e.message)
        assertTrue(e.message!!.contains("temperature"), e.message)
    }

    @Test
    fun `a leading byte-order mark is ignored`() {
        val config = ProjectConfigParser.parse("\uFEFFsource:\n  type: file\n  path: draft.md\n")
        assertEquals("draft.md", config.source.path)
    }

    @Test
    fun `replace rules with a replacement that cannot work are config errors`() {
        for (with in listOf("costs $5", "trailing \\", "lone $", "\${missing}")) {
            val e = assertFailsWith<ConfigException>(with) {
                ProjectConfigParser.parse(
                    "source: {type: file, path: x}\ningest:\n  rules:\n    - type: replace\n      pattern: \"T(K)\"\n" +
                        "      with: '$with'\n",
                )
            }
            assertTrue(e.message!!.contains("ingest.rules[0] (replace): invalid 'with' replacement"), e.message)
            assertEquals(4, e.line)
        }
        val ok = ProjectConfigParser.parse(
            "source: {type: file, path: x}\ningest:\n  rules:\n    - type: replace\n      pattern: \"T(?<x>K)\"\n" +
                "      with: '$1 \${x} \\\$5'\n",
        )
        assertEquals(1, ok.ingest.rules.size)
    }

    @Test
    fun `invalid enum values are errors`() {
        val e = assertFailsWith<ConfigException> { ProjectConfigParser.parse("source: {type: scrivener, path: x}") }
        assertEquals(1, e.line)
        assertTrue(e.message!!.contains("scrivener"), e.message)
    }

    @Test
    fun `unknown rule types are errors`() {
        val e = assertFailsWith<ConfigException> {
            ProjectConfigParser.parse("source: {type: file, path: x}\ningest:\n  rules:\n    - type: drop-everything\n")
        }
        assertTrue(e.message!!.contains("drop-everything"), e.message)
    }

    @Test
    fun `malformed yaml is an error with a line`() {
        val e = assertFailsWith<ConfigException> { ProjectConfigParser.parse("source:\n  type: file\n  path: [unclosed\n") }
        assertTrue(e.line != null)
    }

    @Test
    fun `semantic problems are all reported together with lines`() {
        val yaml = """
            source:
              type: file
              path: draft.md
              split: heading1
              book: Mine
            ingest:
              rules:
                - type: drop-elements
                  selector: "p.ghost["
                - type: replace
                  pattern: "(unclosed"
                - type: drop-between
                  start: ""
                  end: "%%"
            llm:
              base_url: ftp://example.com
              api_key_env: "sk-abc def"
              temperature: 3
              timeout_seconds: 0
            verify:
              max_batch: 0
            cache:
              dir: ""
        """.trimIndent()

        val e = assertFailsWith<ConfigException> { ProjectConfigParser.parse(yaml) }
        val message = e.message!!

        listOf(
            "source.split", "source.book", "invalid CSS selector", "invalid regex", "start marker",
            "llm.base_url", "llm.api_key_env", "llm.temperature", "llm.timeout_seconds", "verify.max_batch", "cache.dir",
        ).forEach { assertTrue(message.contains(it), "expected '$it' in:\n$message") }
        assertTrue(message.contains("line 4"), message)
        assertEquals(4, e.line)
        assertFalse(message.contains("sk-abc"), "api_key_env values are not echoed: $message")
    }

    @Test
    fun `split pattern rules`() {
        val missing = assertFailsWith<ConfigException> {
            ProjectConfigParser.parse("source: {type: markdown, path: m.md, split: pattern}")
        }
        assertTrue(missing.message!!.contains("split_pattern is required"), missing.message)

        val unused = assertFailsWith<ConfigException> {
            ProjectConfigParser.parse("source: {type: markdown, path: m.md, split_pattern: x}")
        }
        assertTrue(unused.message!!.contains("only used with 'split: pattern'"), unused.message)

        val bad = assertFailsWith<ConfigException> {
            ProjectConfigParser.parse("source: {type: markdown, path: m.md, split: pattern, split_pattern: \"(\"}")
        }
        assertTrue(bad.message!!.contains("not a valid regex"), bad.message)
    }

    @Test
    fun `toVerifyOptions carries config values through`() {
        val config = ProjectConfigParser.parse(
            """
            source: {type: file, path: x}
            llm: {temperature: 0.3, seed: 7, context_tokens: 32768, reasoning: high}
            verify: {strategy: single, max_batch: 4, recheck: false}
            cache: {enabled: false}
            """.trimIndent()
        )

        val options = config.toVerifyOptions()

        assertEquals(VerificationStrategy.SINGLE, options.strategy)
        assertEquals(4, options.maxBatchSize)
        assertFalse(options.recheck)
        assertTrue(ProjectConfigParser.parse("source: {type: file, path: x}").toVerifyOptions().recheck, "second readings are on by default")
        assertFalse(options.useCache)
        assertEquals(ReasoningEffort.HIGH, options.reasoning)
        assertFalse(options.reasoningOff)
        assertEquals(LlmOptions(temperature = 0.3, seed = 7, contextTokens = 32768), options.llmOptions)

        val off = ProjectConfigParser.parse("source: {type: file, path: x}\nllm: {reasoning: off}").toVerifyOptions()
        assertTrue(off.reasoningOff)
        assertNull(off.reasoning)
    }

    @Test
    fun `fail_on thresholds`() {
        assertTrue(VerificationStatus.entries.none { FailOn.NEVER.isTriggeredBy(it) })
        assertEquals(
            setOf(VerificationStatus.VIOLATED, VerificationStatus.ERROR),
            VerificationStatus.entries.filter { FailOn.VIOLATED.isTriggeredBy(it) }.toSet(),
        )
        assertEquals(
            VerificationStatus.entries.toSet() - VerificationStatus.SATISFIED - VerificationStatus.SKIPPED,
            VerificationStatus.entries.filter { FailOn.PROBLEMS.isTriggeredBy(it) }.toSet(),
        )
    }

    @Test
    fun `ingest preset auto resolves by source type`() {
        fun resolve(type: SourceType, path: String) = IngestPreset.AUTO.resolveFor(SourceConfig(type, path))
        assertEquals(IngestPreset.NEO, resolve(SourceType.NEO, "lib"))
        assertEquals(IngestPreset.DOCX, resolve(SourceType.DOCX, "b.docx"))
        assertEquals(IngestPreset.MARKDOWN, resolve(SourceType.FILE, "draft.md"))
        assertEquals(IngestPreset.PLAIN, resolve(SourceType.FILE, "draft.TXT"))
        assertEquals(IngestPreset.MARKDOWN, resolve(SourceType.FOLDER, "chapters"))
        assertEquals(IngestPreset.PLAIN, resolve(SourceType.MARKDOWN, "book.txt"))
        assertEquals(IngestPreset.NONE, IngestPreset.NONE.resolveFor(SourceConfig(SourceType.NEO, "lib")))
    }

    @Test
    fun `rule stage flags`() {
        assertTrue(IngestRule.DropElements("p").isElementRule)
        assertFalse(IngestRule.DropBlocksMatching("x").isElementRule)
        assertFalse(IngestRule.DropBetween("a", "b").isElementRule)
        assertFalse(IngestRule.Replace("x").isElementRule)
        assertEquals("", IngestRule.Replace("x").replacement)
    }

    @Test
    fun `paths resolve against the project directory`() {
        val project = Path.of("project").toAbsolutePath()
        assertEquals(project.resolve("chapters"), SourceConfig(SourceType.FOLDER, "chapters").resolvePath(project))
        assertEquals(project.resolve("contracts"), ContractsConfig().resolveDir(project))
        assertEquals(project.resolve(".arbiter").resolve("cache"), CacheConfig().resolveDir(project))
        val absolute = Path.of("elsewhere").toAbsolutePath()
        assertEquals(absolute, SourceConfig(SourceType.FILE, absolute.toString()).resolvePath(project))
    }
}
