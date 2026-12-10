package ie.stu.arbiter.cli

import ie.stu.arbiter.cli.CliTestSupport.cli
import ie.stu.arbiter.cli.CliTestSupport.run
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ArbiterCliTest {

    @TempDir
    lateinit var dir: Path

    @TempDir
    lateinit var empty: Path

    @Test
    fun `help lists every command`() {
        val result = cli(dir).run("--help")
        assertEquals(0, result.statusCode)
        listOf("verify", "watch", "chapters", "show", "contracts", "init", "doctor", "eval", "help").forEach {
            assertContains(result.stdout, "  $it ")
        }
    }

    @Test
    fun `eval does not offer --no-cache, which it would ignore`() {
        val help = cli(dir).run("eval", "--help").stdout
        assertContains(help, "--strategy")
        assertFalse(help.contains("--no-cache"), help)
        assertContains(cli(dir).run("verify", "--help").stdout, "--no-cache")
    }

    @Test
    fun `version prints the program version`() {
        val result = cli(dir).run("--version")
        assertEquals(0, result.statusCode)
        assertContains(result.stdout, "arbiter 9.9.9-test")
    }

    @Test
    fun `usage errors exit 2 in the real program`() {
        assertEquals(ExitCodes.INPUT, cli(dir).execute(arrayOf("verify", "--no-such-option")))
        assertEquals(ExitCodes.INPUT, cli(dir).execute(arrayOf("no-such-command")))
        assertEquals(ExitCodes.INPUT, cli(dir).execute(arrayOf("verify", "--fail-on", "sometimes")))
    }

    @Test
    fun `no command prints the help and is a usage error, while --help succeeds`() {
        assertEquals(ExitCodes.INPUT, cli(dir).execute(emptyArray()))
        assertEquals(ExitCodes.INPUT, cli(dir).execute(arrayOf("--quiet")))
        assertEquals(ExitCodes.OK, cli(dir).execute(arrayOf("--help")))
    }

    @Test
    fun `execute returns the command's own exit code`() {
        CliTestSupport.project(dir)
        assertEquals(ExitCodes.OK, cli(dir).execute(arrayOf("--quiet", "verify", "--format", "json")))
        assertEquals(ExitCodes.INPUT, cli(empty).execute(arrayOf("--quiet", "chapters")))
    }
}
