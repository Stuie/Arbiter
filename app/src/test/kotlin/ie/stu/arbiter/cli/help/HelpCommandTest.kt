package ie.stu.arbiter.cli.help

import ie.stu.arbiter.cli.CliTestSupport.cli
import ie.stu.arbiter.cli.CliTestSupport.run
import ie.stu.arbiter.cli.ExitCodes
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `arbiter help` and the help topics in `--help` (decision 0860). Runs in an empty folder: no project needed. */
class HelpCommandTest {

    @TempDir
    lateinit var dir: Path

    @Test
    fun `help with no topic lists every topic and every command`() {
        val result = cli(dir).run("help")
        assertEquals(ExitCodes.OK, result.statusCode, result.stderr)
        (HelpTopics.ALL.map { it.name } + "all").forEach { assertContains(result.stdout, Regex("(?m)^  $it +\\S")) }
        listOf("verify", "watch", "chapters", "show", "contracts", "init", "doctor", "eval", "help").forEach {
            assertContains(result.stdout, it)
        }
        assertContains(result.stdout, "arbiter help agents")
    }

    @Test
    fun `a topic prints its text with the examples included`() {
        val result = cli(dir).run("help", "contracts")
        assertEquals(ExitCodes.OK, result.statusCode, result.stderr)
        assertContains(result.stdout, "CHAPTER CONTRACTS")
        assertContains(result.stdout, "    chapter: salt-works")
        assertFalse("@include" in result.stdout)
        assertEquals("", result.stderr)
    }

    @Test
    fun `topics are found by other names and in any case`() {
        assertContains(cli(dir).run("help", "AI").stdout, "FOR AI ASSISTANTS")
        assertContains(cli(dir).run("help", "arbiter.yaml").stdout, "ARBITER.YAML")
    }

    @Test
    fun `several topics print one after another, and all prints every topic`() {
        val two = cli(dir).run("help", "book", "ingest").stdout
        assertTrue(two.indexOf("BOOK FILES") in 0 until two.indexOf("CLEANING THE TEXT"), two.take(200))
        val all = cli(dir).run("help", "all")
        assertEquals(ExitCodes.OK, all.statusCode)
        HelpTopics.ALL.forEach { assertContains(all.stdout, HelpTopics.text(it).lines().first()) }
    }

    @Test
    fun `a command name shows that command's options`() {
        val result = cli(dir).run("help", "verify")
        assertEquals(ExitCodes.OK, result.statusCode, result.stderr)
        assertContains(result.stdout, "Usage: arbiter verify")
        assertContains(result.stdout, "--fail-on")
    }

    @Test
    fun `an unknown topic is an input error with a suggestion`() {
        val result = cli(dir).run("help", "contrcts")
        assertEquals(ExitCodes.INPUT, result.statusCode)
        assertContains(result.stderr, "did you mean 'contracts'?")
        assertContains(result.stderr, "arbiter help")
        assertEquals("", result.stdout)
    }

    @Test
    fun `the root help lists the topics and points AI assistants at the agents topic`() {
        val result = cli(dir).run("--help")
        assertEquals(ExitCodes.OK, result.statusCode)
        assertContains(result.stdout, "Help topics")
        HelpTopics.ALL.forEach {
            assertContains(result.stdout, Regex("(?m)^  ${Regex.escape(it.name)} +${Regex.escape(it.summary)}$"))
        }
        assertContains(result.stdout, "arbiter help agents")
    }

    @Test
    fun `each command's help ends with the topics to read`() {
        for (command in listOf("verify", "watch", "chapters", "show", "contracts", "init", "doctor", "eval")) {
            val help = cli(dir).run(command, "--help").stdout
            assertContains(help, "See also: arbiter help", message = command)
            Regex("arbiter help (\\w+)").findAll(help.substringAfter("See also:")).forEach {
                assertTrue(HelpTopics.find(it.groupValues[1]) != null, "$command points to the topic '${it.groupValues[1]}'")
            }
        }
    }
}
