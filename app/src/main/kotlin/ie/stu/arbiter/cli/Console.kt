package ie.stu.arbiter.cli

import com.github.ajalt.clikt.core.BaseCliktCommand
import ie.stu.arbiter.cli.output.TextFolding

/**
 * Where a command's output goes (finding F08, decision 0009):
 * - **stdout** holds only the command's result (a report, a listing, JSON), so it can be redirected to a file;
 * - **stderr** holds progress, warnings and errors.
 *
 * `--quiet` silences progress, notes and warnings; errors are always shown. `--debug` adds stack traces.
 * Everything goes through Clikt's `echo`, so Clikt's test utilities capture it.
 */
class Console(
    private val command: BaseCliktCommand<*>,
    private val options: GlobalOptions,
    stdoutFolding: TextFolding? = null,
    stderrFolding: TextFolding? = null,
) {
    private val foldOut: (String) -> String = stdoutFolding?.let { f -> f::fold } ?: { it }
    private val foldErr: (String) -> String = stderrFolding?.let { f -> f::fold } ?: { it }

    /** True when progress and warnings are suppressed. */
    val quiet: Boolean get() = options.quiet

    /** True when informational notes (INFO lint) should be shown. */
    val verbose: Boolean get() = options.verbose && !options.quiet

    /** Prints result text for people on stdout (folded for consoles that cannot show every character). */
    fun out(text: String) = command.echo(foldOut(text.trimEnd('\n')))

    /** Prints machine-readable output (JSON) on stdout exactly as given. */
    fun raw(text: String) = command.echo(text.trimEnd('\n'))

    /** Prints a progress line on stderr, unless quiet. */
    fun progress(text: String) {
        if (!options.quiet) command.echo(foldErr(text), err = true)
    }

    /** Prints a note on stderr, unless quiet. */
    fun note(text: String) = progress(text)

    /** Prints a warning on stderr, unless quiet. */
    fun warn(text: String) = progress("Warning: ${indentContinuation(text)}")

    /** Prints an error, and an optional hint on what to do, on stderr (always). */
    fun error(message: String, hint: String? = null) {
        command.echo(foldErr("Error: ${indentContinuation(message)}"), err = true)
        if (hint != null) command.echo(foldErr("  ${indentContinuation(hint)}"), err = true)
    }

    /** Prints a line on stderr that is shown even with `--quiet` (contract-file errors). */
    fun always(text: String) = command.echo(foldErr(text.trimEnd()), err = true)

    /** Prints [error]'s stack trace on stderr when `--debug` is on. */
    fun debug(error: Throwable) {
        if (options.debug) command.echo(error.stackTraceToString().trimEnd(), err = true)
    }

    /** Prints a detail line on stderr when `--debug` is on. */
    fun debug(text: String) {
        if (options.debug) command.echo(foldErr("debug: $text"), err = true)
    }

    private fun indentContinuation(text: String): String = text.trimEnd().replace("\n", "\n  ")
}

/**
 * The options given before the command name (`arbiter [--config PATH] [--debug] [--quiet] [--verbose] <command>`).
 *
 * @property config an `arbiter.yaml` file, or a folder holding one, used instead of looking up from the working
 *   folder.
 * @property debug show stack traces and extra detail.
 * @property quiet show only results and errors.
 * @property verbose also show informational notes (INFO-level contract lint).
 */
data class GlobalOptions(
    val config: java.nio.file.Path? = null,
    val debug: Boolean = false,
    val quiet: Boolean = false,
    val verbose: Boolean = false,
)
