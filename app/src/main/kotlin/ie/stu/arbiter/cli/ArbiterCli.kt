package ie.stu.arbiter.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.PrintHelpMessage
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.context
import com.github.ajalt.clikt.core.parse
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.core.terminal
import com.github.ajalt.clikt.core.theme
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.versionOption
import com.github.ajalt.clikt.parameters.types.choice
import com.github.ajalt.clikt.parameters.types.path
import com.github.ajalt.mordant.rendering.AnsiLevel
import ie.stu.arbiter.cli.commands.ChaptersCommand
import ie.stu.arbiter.cli.commands.ContractsCommand
import ie.stu.arbiter.cli.commands.DoctorCommand
import ie.stu.arbiter.cli.commands.EvalCommand
import ie.stu.arbiter.cli.commands.HelpCommand
import ie.stu.arbiter.cli.commands.InitCommand
import ie.stu.arbiter.cli.commands.ShowCommand
import ie.stu.arbiter.cli.commands.VerifyCommand
import ie.stu.arbiter.cli.commands.WatchCommand
import java.nio.file.Path

/**
 * The `arbiter` command (plan §5):
 *
 * ```
 * arbiter [--config PATH] [--color WHEN] [--debug] [--quiet] [--verbose] <command>
 * ```
 *
 * Build it with [create]; run it with [execute] (the real program) or Clikt's `test` (tests).
 */
class ArbiterCli private constructor(private val env: CliEnvironment) : CliktCommand(name = "arbiter") {

    private val config: Path? by option(
        "--config",
        metavar = "PATH",
        help = "Use this arbiter.yaml (or the one in this folder) instead of looking for one above the current folder",
    ).path()

    private val debug: Boolean by option("--debug", help = "Show stack traces and extra detail when something goes wrong").flag()

    private val quiet: Boolean by option("--quiet", "-q", help = "Print only results and errors (no progress or warnings)").flag()

    private val verbose: Boolean by option(
        "--verbose", "-v",
        help = "Show more detail: evidence for passing contracts, contract paths and files, per-contract progress, and notes about contract files",
    ).flag()

    private val color: ColorMode by option(
        "--color",
        metavar = "WHEN",
        help = "Colour the output: auto (default: on a terminal that shows colours, unless NO_COLOR is set), always, or never",
    ).choice("auto" to ColorMode.AUTO, "always" to ColorMode.ALWAYS, "never" to ColorMode.NEVER).default(ColorMode.AUTO)

    init {
        versionOption(env.version, names = setOf("--version"), message = { "arbiter $it" })
        context {
            helpOptionNames = setOf("-h", "--help")
            helpFormatter = { ArbiterHelpFormatter(it) }
        }
    }

    override fun help(context: Context): String =
        "Checks that the chapters of a manuscript do what you planned. For each chapter you write contracts: " +
            "what the reader must learn, what must happen, what the prose must achieve or avoid, and where " +
            "things stand at the end. A book file adds requirements on the whole book. Arbiter asks a language " +
            "model about each contract and reports a verdict with quotes from your text. The model runs on your " +
            "own computer unless you choose a cloud one.\n\n" +
            "Start with 'arbiter init' to set up a project, then 'arbiter contracts' to see what Arbiter read " +
            "from your contract files, 'arbiter doctor' to check the setup, and 'arbiter verify' to check your " +
            "chapters."

    /** The help topics, shown after the command list (decision 0860). Printed as written by [ArbiterHelpFormatter]. */
    override fun helpEpilog(context: Context): String = buildString {
        appendLine(context.theme.style("warning")("Help topics") + " (arbiter help TOPIC):")
        append(HelpCommand.topicList(indent = "  "))
        appendLine()
        appendLine("AI assistants helping an author: read 'arbiter help agents' before writing")
        appendLine("contract files. Each command's options: arbiter COMMAND --help.")
    }.trimEnd()

    override fun run() {
        applyColor(color)
        currentContext.findOrSetObject { GlobalOptions(config = config, debug = debug, quiet = quiet, verbose = verbose, color = color) }
    }

    /**
     * Sets the colour level every command prints with (decision 0914). `auto` keeps what the terminal detection
     * found (none for files, pipes, NO_COLOR or TERM=dumb; FORCE_COLOR forces colour), unless the console cannot
     * process colour codes; `always` colours even into a file; `never` turns colour off.
     */
    private fun applyColor(mode: ColorMode) {
        val info = terminal.terminalInfo
        info.ansiLevel = when (mode) {
            ColorMode.NEVER -> AnsiLevel.NONE
            ColorMode.ALWAYS -> if (info.ansiLevel == AnsiLevel.NONE) AnsiLevel.ANSI16 else info.ansiLevel
            ColorMode.AUTO -> if (env.consoleAnsi) info.ansiLevel else AnsiLevel.NONE
        }
    }

    /**
     * Parses [argv] and runs the command, printing errors, and returns the exit code: usage errors exit 2 (Clikt's
     * own default is 1, which Arbiter reserves for contract problems; decision 0853). A missing command prints the
     * help and is a usage error too (decision 0907); `--help` itself exits 0.
     */
    fun execute(argv: Array<String>): Int = try {
        parse(argv)
        ExitCodes.OK
    } catch (e: ProgramResult) {
        e.statusCode
    } catch (e: PrintHelpMessage) {
        echoFormattedHelp(e)
        if (e.error) ExitCodes.INPUT else e.statusCode
    } catch (e: UsageError) {
        echoFormattedHelp(e)
        ExitCodes.INPUT
    } catch (e: CliktError) {
        echoFormattedHelp(e)
        e.statusCode
    }

    companion object {
        /** The `arbiter` command with every subcommand, working in [env]. */
        fun create(env: CliEnvironment): ArbiterCli = ArbiterCli(env).subcommands(
            VerifyCommand(env),
            WatchCommand(env),
            ChaptersCommand(env),
            ShowCommand(env),
            ContractsCommand(env),
            InitCommand(env),
            DoctorCommand(env),
            EvalCommand(env),
            HelpCommand(env),
        )
    }
}
