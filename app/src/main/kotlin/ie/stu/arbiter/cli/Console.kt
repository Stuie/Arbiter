package ie.stu.arbiter.cli

import com.github.ajalt.clikt.core.BaseCliktCommand
import com.github.ajalt.clikt.core.terminal
import com.github.ajalt.mordant.rendering.AnsiLevel
import ie.stu.arbiter.cli.output.Style
import ie.stu.arbiter.cli.output.TextFolding

/**
 * Where a command's output goes (finding F08, decisions 0009 and 0914):
 * - **stdout** holds only the command's result (a report, a listing, JSON), so it can be redirected to a file;
 * - **stderr** holds progress, warnings and errors.
 *
 * `--quiet` silences progress, notes and warnings; errors are always shown. `--debug` adds stack traces.
 *
 * Colours come from [style], which is on when the terminal shows colours (see `--color`). On an interactive
 * terminal with colours, progress is one [status] line on stderr that is redrawn in place and cleared before
 * anything else is printed, so it never mixes with the report ([live]); elsewhere progress is plain lines.
 * Everything else goes through Clikt's `echo`, so Clikt's test utilities capture it.
 */
class Console(
    private val command: BaseCliktCommand<*>,
    private val options: GlobalOptions,
    stdoutFolding: TextFolding? = null,
    stderrFolding: TextFolding? = null,
) {
    private val foldOut: (String) -> String = stdoutFolding?.let { f -> f::fold } ?: { it }
    private val foldErr: (String) -> String = stderrFolding?.let { f -> f::fold } ?: { it }

    private val terminal get() = command.terminal

    /** Colours for text output; plain when the terminal does not show colours. */
    val style: Style by lazy { Style(enabled = terminal.terminalInfo.ansiLevel != AnsiLevel.NONE) }

    /** True when progress is drawn as one status line that is redrawn in place (an interactive colour terminal). */
    val live: Boolean by lazy {
        !options.quiet && style.enabled && terminal.terminalInfo.outputInteractive
    }

    private var statusShown = false

    /** True when progress and warnings are suppressed. */
    val quiet: Boolean get() = options.quiet

    /** True when more detail should be shown (`--verbose`): evidence for passing contracts, ids, files, INFO lint. */
    val verbose: Boolean get() = options.verbose && !options.quiet

    /** Prints result text for people on stdout (folded for consoles that cannot show every character). */
    fun out(text: String) {
        clearStatus()
        command.echo(foldOut(text.trimEnd('\n')))
    }

    /** Prints machine-readable output (JSON) on stdout exactly as given. */
    fun raw(text: String) {
        clearStatus()
        command.echo(text.trimEnd('\n'))
    }

    /** Prints a progress line on stderr, unless quiet. */
    fun progress(text: String) {
        if (options.quiet) return
        clearStatus()
        command.echo(foldErr(text), err = true)
    }

    /** Prints a note on stderr, unless quiet. */
    fun note(text: String) = progress(text)

    /** Prints a warning on stderr, unless quiet. */
    fun warn(text: String) = progress("${style.warn("Warning:")} ${indentContinuation(text)}")

    /** Prints an error, and an optional hint on what to do, on stderr (always). */
    fun error(message: String, hint: String? = null) {
        clearStatus()
        command.echo(foldErr("${style.fail("Error:")} ${indentContinuation(message)}"), err = true)
        if (hint != null) command.echo(foldErr("  ${style.dim(indentContinuation(hint))}"), err = true)
    }

    /** Prints a line on stderr that is shown even with `--quiet` (contract-file errors). */
    fun always(text: String) {
        clearStatus()
        command.echo(foldErr(text.trimEnd()), err = true)
    }

    /**
     * Shows [text] as the status line on stderr, replacing the previous one, when [live]; otherwise does nothing.
     * The line is cut to the terminal's width so it never wraps (a wrapped line could not be redrawn).
     */
    fun status(text: String) {
        if (!live) return
        val width = (terminal.size.width - 1).coerceAtLeast(20)
        val plain = foldErr(text.replace('\n', ' '))
        val line = if (plain.length > width) plain.take(width - 3) + "..." else plain
        terminal.rawPrint("\r$CLEAR_LINE${style.dim(line)}", stderr = true)
        statusShown = true
    }

    /** Removes the status line, if one is shown. */
    fun clearStatus() {
        if (!statusShown) return
        terminal.rawPrint("\r$CLEAR_LINE", stderr = true)
        statusShown = false
    }

    /** Prints [error]'s stack trace on stderr when `--debug` is on. */
    fun debug(error: Throwable) {
        if (!options.debug) return
        clearStatus()
        command.echo(error.stackTraceToString().trimEnd(), err = true)
    }

    /** Prints a detail line on stderr when `--debug` is on. */
    fun debug(text: String) {
        if (!options.debug) return
        clearStatus()
        command.echo(foldErr("debug: $text"), err = true)
    }

    private fun indentContinuation(text: String): String = text.trimEnd().replace("\n", "\n  ")

    private companion object {
        /** ANSI "erase the whole line". */
        const val CLEAR_LINE = "\u001b[2K"
    }
}

/** When text output is coloured (`--color`, decision 0914). */
enum class ColorMode {
    /** Colours on an interactive terminal that shows them, unless NO_COLOR is set (FORCE_COLOR forces them). */
    AUTO,

    /** Always colour, even into a file or pipe. */
    ALWAYS,

    /** Never colour. */
    NEVER,
}

/**
 * The options given before the command name (`arbiter [--config PATH] [--color WHEN] [--debug] [--quiet]
 * [--verbose] <command>`).
 *
 * @property config an `arbiter.yaml` file, or a folder holding one, used instead of looking up from the working
 *   folder.
 * @property debug show stack traces and extra detail.
 * @property quiet show only results and errors.
 * @property verbose also show evidence for passing contracts, contract paths and files, chapter ids, per-contract
 *   progress and informational notes (INFO-level contract lint).
 * @property color when to colour text output.
 */
data class GlobalOptions(
    val config: java.nio.file.Path? = null,
    val debug: Boolean = false,
    val quiet: Boolean = false,
    val verbose: Boolean = false,
    val color: ColorMode = ColorMode.AUTO,
)
