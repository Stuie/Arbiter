package ie.stu.arbiter.cli

import com.github.ajalt.mordant.terminal.Terminal
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.PrintStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import kotlin.system.exitProcess

/** Entry point of the `arbiter` program. */
fun main(args: Array<String>) {
    val streams = ConsoleStreams.configure()
    val ansi = WindowsConsole.enableAnsi()
    val env = CliEnvironment.system(stdoutCharset = streams.stdout, stderrCharset = streams.stderr, consoleAnsi = ansi)
    val code = ArbiterCli.create(env).execute(args)
    System.out.flush()
    System.err.flush()
    exitProcess(code)
}

/**
 * Sets up the standard streams' character sets (decision 0852):
 * - When standard output is redirected (a file, a pipe), it is written as UTF-8, so `--format json > report.json`
 *   is valid UTF-8 JSON whatever the system's legacy code page is.
 * - When it is a terminal, the terminal's own character set is kept; text output is then folded to characters
 *   that terminal can show (see `TextFolding`).
 */
internal object ConsoleStreams {
    /** The character sets text output must fit, or null for one that holds every character. */
    data class Charsets(val stdout: Charset?, val stderr: Charset?)

    fun configure(): Charsets {
        val stdoutIsTerminal = try {
            Terminal().terminalInfo.outputInteractive
        } catch (e: Throwable) {
            System.console() != null
        }
        if (!stdoutIsTerminal) {
            System.setOut(PrintStream(FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8))
        }
        return Charsets(stdout = System.out.charset(), stderr = System.err.charset())
    }
}
