package ie.stu.arbiter.cli.commands

import ie.stu.arbiter.cli.CliTestSupport
import ie.stu.arbiter.cli.CliTestSupport.Answer
import ie.stu.arbiter.cli.CliTestSupport.cli
import ie.stu.arbiter.cli.CliTestSupport.model
import ie.stu.arbiter.cli.CliTestSupport.project
import ie.stu.arbiter.cli.CliTestSupport.run
import ie.stu.arbiter.cli.CliTestSupport.write
import ie.stu.arbiter.llm.LlmHealth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DoctorInitEvalTest {

    @TempDir
    lateinit var dir: Path

    @Nested
    inner class Doctor {
        @Test
        fun `a healthy project exits 0`() {
            project(dir)
            val result = cli(dir).run("doctor")
            assertEquals(0, result.statusCode, result.output)
            assertContains(result.stdout, "OK       Config")
            assertContains(result.stdout, "Backend")
            assertTrue(result.stdout.contains("Ready"), result.stdout)
        }

        @Test
        fun `an unreachable backend exits 3`() {
            project(dir)
            val llm = model().apply { health = LlmHealth(reachable = false, modelAvailable = false, message = "Cannot reach Ollama") }
            val result = cli(dir, llm).run("doctor")
            assertEquals(3, result.statusCode, result.output)
            assertContains(result.stdout, "ERROR    Backend")
        }

        @Test
        fun `without a project it reports the configuration and still checks the backend`() {
            val result = cli(dir).run("doctor")
            assertEquals(2, result.statusCode, result.output)
            assertContains(result.stdout, "ERROR    Config")
            assertContains(result.stdout, "OK       Backend")
            assertContains(result.stdout, "OK       Model")
        }

        @Test
        fun `json is valid and carries the exit code`() {
            project(dir)
            val result = cli(dir).run("doctor", "--format", "json")
            val root = Json.parseToJsonElement(result.stdout).jsonObject
            assertTrue(root["ok"]!!.jsonPrimitive.boolean)
            assertEquals(0, root["exitCode"]!!.jsonPrimitive.int)
            assertEquals("config", root["checks"]!!.jsonArray.first().jsonObject["kind"]!!.jsonPrimitive.content)
        }
    }

    @Nested
    inner class Init {
        private fun manuscript() = write(
            dir, "novel.md",
            "# The Tavern\n\nRenick Val wiped the sweat from his forehead.\n\n# The Letter\n\nMara found the forged letter.\n",
        )

        @Test
        fun `init writes arbiter yaml and one Markdown stub per chapter that parse cleanly`() {
            manuscript()
            val result = cli(dir).run("init", "--file", "novel.md")
            assertEquals(0, result.statusCode, result.output)
            val yaml = dir.resolve("arbiter.yaml").readText()
            assertContains(yaml, "type: markdown")
            assertContains(yaml, "path: \"novel.md\"")
            assertContains(yaml, "model: \"gpt-oss:20b\"")
            val stubs = dir.resolve("contracts").listDirectoryEntries().map { it.name }.sorted()
            assertEquals(listOf("01-the-tavern.md", "02-the-letter.md", "book.md"), stubs)
            assertContains(dir.resolve("contracts/01-the-tavern.md").readText(), "chapter: \"the-tavern\"")

            val contracts = cli(dir).run("contracts")
            assertEquals(0, contracts.statusCode, contracts.output)
            assertContains(contracts.stdout, "0 contracts")
            assertFalse(contracts.stdout.contains("warning"), contracts.stdout)
        }

        @Test
        fun `init aligns the comments and writes the chosen backend's own default URL`() {
            manuscript()
            val result = cli(dir).run("init", "--file", "novel.md", "--backend", "anthropic")
            assertEquals(0, result.statusCode, result.output)
            assertContains(result.stdout, "arbiter contracts")
            val yaml = dir.resolve("arbiter.yaml").readText()
            assertContains(yaml, "# base_url: \"https://api.anthropic.com\"")
            assertFalse(yaml.contains("11434"), yaml)
            // Every comment after a setting short enough to leave room starts in the same column.
            val columns = yaml.lines().filter { it.startsWith("  ") }
                .map { it to it.lastIndexOf(" # ") }
                .filter { (line, i) -> i > 2 && line.substring(0, i).trimEnd().length < 26 }
                .map { (line, _) -> line.lastIndexOf("# ") }
                .toSet()
            assertEquals(setOf(27), columns, yaml)
        }

        @Test
        fun `init for openai-compatible leaves a placeholder for the required model`() {
            manuscript()
            assertEquals(0, cli(dir).run("init", "--file", "novel.md", "--backend", "openai-compatible").statusCode)
            val yaml = dir.resolve("arbiter.yaml").readText()
            assertContains(yaml, "# model: \"\"")
            assertContains(yaml, "required")
            assertContains(yaml, "# base_url: \"https://api.openai.com/v1\"")
        }

        @Test
        fun `yaml stubs parse cleanly too`() {
            manuscript()
            assertEquals(0, cli(dir).run("init", "--file", "novel.md", "--contracts-format", "yaml").statusCode)
            assertTrue(dir.resolve("contracts/02-the-letter.yaml").exists())
            val contracts = cli(dir).run("contracts")
            assertEquals(0, contracts.statusCode, contracts.output)
            assertFalse(contracts.stdout.contains("warning"), contracts.stdout)
        }

        @Test
        fun `init never overwrites arbiter yaml`() {
            manuscript()
            write(dir, "arbiter.yaml", "# mine\n")
            val result = cli(dir).run("init", "--file", "novel.md")
            assertEquals(2, result.statusCode)
            assertEquals("# mine\n", dir.resolve("arbiter.yaml").readText())
        }

        @Test
        fun `init needs exactly one source`() {
            assertEquals(2, cli(dir).run("init").statusCode)
            manuscript()
            assertEquals(2, cli(dir).run("init", "--file", "novel.md", "--folder", ".").statusCode)
            assertEquals(2, cli(dir).run("init", "--file", "novel.md", "--book", "X").statusCode)
        }

        @Test
        fun `init refuses to write inside a Neo library`() {
            val case = CliTestSupport.copyTree(CliTestSupport.corpus().resolve("alice-ch01-neo"), dir.resolve("case"))
            val library = case.resolve("neo-library")
            val before = Files.walk(library).use { it.count() }
            val result = cli(library).run("init", "--neo", ".")
            assertEquals(2, result.statusCode, result.output)
            assertContains(result.stderr, "inside the Neo library")
            assertEquals(before, Files.walk(library).use { it.count() })
        }

        @Test
        fun `init for a Neo book records the book folder and makes one stub per chapter`() {
            val case = CliTestSupport.copyTree(CliTestSupport.corpus().resolve("alice-ch01-neo"), dir.resolve("case"))
            val project = dir.resolve("project").also { Files.createDirectories(it) }
            val result = cli(project).run("init", "--neo", case.resolve("neo-library").toString())
            assertEquals(0, result.statusCode, result.output)
            val yaml = project.resolve("arbiter.yaml").readText()
            assertContains(yaml, "type: neo")
            assertContains(yaml, "book: \"book-mi3k9q2a-7xk2p\"")
            assertContains(yaml, "outline_cards: true")
            assertEquals(listOf("01-down-the-rabbit-hole.md", "book.md"), project.resolve("contracts").listDirectoryEntries().map { it.name }.sorted())
            assertEquals(0, cli(project).run("chapters").statusCode)
        }
    }

    @Nested
    inner class Eval {
        /** A one-case corpus whose expected verdicts the default fake model reaches. */
        private fun corpus(): Path {
            val case = dir.resolve("corpus/tavern")
            write(case, "case.yaml", "name: tavern\ntitle: Tavern\ntags: [test]\n")
            write(case, "arbiter.yaml", "source:\n  type: file\n  path: chapter.md\ncontracts:\n  dir: contracts\n")
            write(case, "chapter.md", CliTestSupport.CHAPTER_TEXT)
            write(case, "contracts/chapter-01.md", CliTestSupport.CONTRACTS_MD)
            write(case, "expected.yaml", "\"must_establish[0]\": satisfied\n\"must_occur[0]\": satisfied\n\"must_not[0]\": satisfied\n")
            return dir.resolve("corpus")
        }

        @Test
        fun `eval scores a corpus and writes the report files`() {
            corpus()
            val result = cli(dir).run("eval", "--corpus", "corpus", "--output", "results")
            assertEquals(0, result.statusCode, result.output)
            assertContains(result.stdout, "Arbiter eval: 1 case")
            assertContains(result.stdout, "3/3")
            assertContains(result.stderr, "tavern: 3/3 expected verdicts reached")
            assertTrue(dir.resolve("results/report.json").exists())
            assertTrue(dir.resolve("results/report.txt").exists())
        }

        @Test
        fun `eval runs a book case through the model client`() {
            val case = dir.resolve("corpus/two-chapters")
            write(case, "case.yaml", "name: two-chapters\ntitle: Two chapters\nbook: true\nfinal: true\n")
            write(case, "arbiter.yaml", "source:\n  type: markdown\n  path: manuscript.md\n  split: heading1\ncontracts:\n  dir: contracts\n")
            write(case, "manuscript.md", "# One\n\nRenick reached the tavern at dusk.\n\n# Two\n\nRenick left the tavern at dawn.\n")
            write(case, "contracts/book.md", "---\nbook: true\n---\n# Book\n\n## Targets\n- chapters: 2\n\n## Must occur\n### In 1 and 2\n- Renick is at the tavern\n")
            write(
                case, "expected.yaml",
                "\"book/targets.chapters\": satisfied\n\"book/final.written\": satisfied\n\"book/final.placeholders\": satisfied\n" +
                    "\"book/must_occur[0]\": satisfied\n\"1/book.must_occur[0]\": satisfied\n\"2/book.must_occur[0]\": satisfied\n",
            )
            val result = cli(dir).run("eval", "--corpus", "corpus")
            assertEquals(0, result.statusCode, result.output)
            assertContains(result.stderr, "two-chapters: 2 chapters, 2 contracts")
            assertContains(result.stderr, "two-chapters: 6/6 expected verdicts reached")
            assertContains(result.stdout, "book of 2 chapters")
        }

        @Test
        fun `eval json is valid`() {
            corpus()
            val result = cli(dir, model { Answer("not_addressed") }).run("eval", "--corpus", "corpus", "--format", "json", "--repeat", "2")
            assertEquals(0, result.statusCode, result.output)
            val root = Json.parseToJsonElement(result.stdout).jsonObject
            assertEquals(2, root["repeat"]!!.jsonPrimitive.int)
        }

        @Test
        fun `eval refuses to write its reports inside a Neo library`() {
            corpus()
            val library = dir.resolve("NEO Library")
            write(library, "library.json", "{}")
            val llm = model()
            val result = cli(dir, llm).run("eval", "--corpus", "corpus", "--output", "NEO Library/results")
            assertEquals(2, result.statusCode, result.output)
            assertContains(result.stderr, "never writes into a Neo library")
            assertFalse(library.resolve("results").exists())
            assertEquals(0, llm.requestCount)
        }

        @Test
        fun `an unknown case exits 2 and an unhealthy backend exits 3`() {
            corpus()
            assertEquals(2, cli(dir).run("eval", "--corpus", "corpus", "nope").statusCode)
            val llm = model().apply { health = LlmHealth(reachable = false, modelAvailable = false, message = "down") }
            assertEquals(3, cli(dir, llm).run("eval", "--corpus", "corpus").statusCode)
        }
    }
}
