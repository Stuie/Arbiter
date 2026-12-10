package ie.stu.arbiter.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.requireObject
import ie.stu.arbiter.Arbiter
import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.ContextWindowExceededException
import ie.stu.arbiter.FileReadException
import ie.stu.arbiter.LlmAuthException
import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.ModelNotFoundException
import ie.stu.arbiter.cli.output.TextFolding
import ie.stu.arbiter.project.Project
import kotlinx.coroutines.runBlocking
import java.nio.file.Path

/**
 * Base class of every `arbiter` subcommand: global options, the [Console], project loading, the model
 * pre-flight check, and the error handling that turns failures into a clean message and an exit code (findings
 * F12, F14, F15; decision 0853).
 *
 * Subcommands implement [execute] and return an exit code; anything they throw is reported here. Stack traces
 * appear only with `--debug`.
 */
abstract class ArbiterCommand(name: String, protected val env: CliEnvironment) : CliktCommand(name) {

    /**
     * The command's help: a first sentence shown in `arbiter --help`'s command list, then (after a blank line) more
     * detail shown by `arbiter <command> --help`.
     */
    protected abstract val helpText: String

    override fun help(context: Context): String = helpText

    /** The help topics related to this command (decision 0860), listed after its options as `arbiter help TOPIC`. */
    protected open val seeAlso: List<String> = emptyList()

    override fun helpEpilog(context: Context): String {
        if (seeAlso.isEmpty()) return ""
        val lines = ArrayList<String>()
        var line = "See also:"
        for ((i, topic) in seeAlso.withIndex()) {
            val item = " arbiter help $topic" + if (i < seeAlso.lastIndex) "," else ""
            if (line.length + item.length > 78) {
                lines += line
                line = "  " + item.trimStart()
            } else {
                line += item
            }
        }
        lines += line
        return lines.joinToString("\n")
    }

    private val globalOptions: GlobalOptions by requireObject()

    /** The options given before the command name. */
    protected val global: GlobalOptions get() = globalOptions

    /** Output for this command. */
    protected val console: Console by lazy {
        Console(this, global, TextFolding.forCharset(env.stdoutCharset), TextFolding.forCharset(env.stderrCharset))
    }

    /** Runs the command and returns its exit code ([ExitCodes]). */
    protected abstract suspend fun execute(): Int

    final override fun run() {
        val code = try {
            runBlocking { execute() }
        } catch (e: CliktError) {
            throw e
        } catch (e: ArbiterException) {
            reportError(e)
            ExitCodes.forError(e)
        } catch (e: Exception) {
            console.error(
                "Arbiter stopped unexpectedly: ${e::class.simpleName}" + (e.message?.let { ": $it" } ?: ""),
                if (global.debug) null else "This is probably a bug in Arbiter. Run the command again with --debug to see the details.",
            )
            console.debug(e)
            ExitCodes.INPUT
        }
        if (code != ExitCodes.OK) throw ProgramResult(code)
    }

    /** Prints [error] as a clean message with a hint on what to do (and its stack trace under `--debug`). */
    protected fun reportError(error: ArbiterException) {
        console.error(error.message ?: error::class.simpleName.orEmpty(), hintFor(error))
        console.debug(error)
    }

    /** A usage error (exit code 2) with [message]. */
    protected fun usage(message: String): Nothing = throw UsageError(message, statusCode = ExitCodes.INPUT)

    /** [path] resolved against the working folder. */
    protected fun resolve(path: Path): Path = env.workingDir.resolve(path).toAbsolutePath().normalize()

    /**
     * The project to work on: the legacy pair [draft] + [contracts] when given, else the `--config` file, else the
     * nearest `arbiter.yaml` above the working folder or a legacy layout in it (decision 0802).
     */
    protected fun loadProject(draft: Path? = null, contracts: Path? = null): Project {
        if (draft != null || contracts != null) {
            if (draft == null || contracts == null) usage("--draft and --contracts must be given together.")
            if (global.config != null) usage("--config cannot be combined with --draft and --contracts.")
            return env.projectLoader.legacy(resolve(draft), resolve(contracts))
        }
        global.config?.let { return env.projectLoader.loadConfig(resolve(it)) }
        return env.projectLoader.load(env.workingDir)
    }

    /** Prints where the project came from and how it was resolved (stderr). */
    protected fun announce(project: Project) {
        console.note(console.style.dim("Project: ${project.description}"))
        project.warnings.forEach { console.warn(it) }
    }

    /**
     * Prints contract-file problems on stderr: errors always (in red), warnings unless quiet (in yellow), and
     * informational notes only with `--verbose`.
     */
    protected fun printLint(lint: List<ie.stu.arbiter.contracts.ContractWarning>) {
        val style = console.style
        lint.filter { it.severity == ie.stu.arbiter.contracts.Severity.ERROR }.forEach { console.always(style.fail(it.render())) }
        lint.filter { it.severity == ie.stu.arbiter.contracts.Severity.WARNING }.forEach { console.note(style.warn(it.render())) }
        if (console.verbose) lint.filter { it.severity == ie.stu.arbiter.contracts.Severity.INFO }.forEach { console.note(style.dim(it.render())) }
    }

    /** Opens [project] with the environment's model factory. */
    protected fun open(project: Project, options: ie.stu.arbiter.verifier.VerifyOptions = project.config.toVerifyOptions()): Arbiter =
        Arbiter.open(project, defaultOptions = options, llmFactory = env.llmFactory)

    /**
     * Checks that the model backend is reachable and has the model before any work starts (finding F12). Returns
     * null when it is ready, else prints why, passes the message to [onFailure] and returns [ExitCodes.BACKEND].
     */
    protected suspend fun preflight(arbiter: Arbiter, onFailure: (String) -> Unit = {}): Int? {
        val health = arbiter.health()
        val descriptor = arbiter.llmDescriptor
        if (health.isReady) {
            console.debug("${descriptor.backend} ${descriptor.model} is ready" + (health.modelContextLength?.let { ", context window $it tokens" } ?: ""))
            return null
        }
        val message = health.message ?: if (!health.reachable) {
            "Cannot reach the ${descriptor.backend} backend" + (descriptor.baseUrl?.let { " at $it" } ?: "")
        } else {
            "Model '${descriptor.model}' is not available on the ${descriptor.backend} backend"
        }
        console.error(message, "Run 'arbiter doctor' to check the whole setup.")
        onFailure(message)
        return ExitCodes.BACKEND
    }

    private fun hintFor(error: ArbiterException): String? = when (error) {
        is LlmConnectionException -> "Check that the model server is running and reachable; 'arbiter doctor' checks the setup."
        is LlmAuthException -> "Put the API key in the environment variable named by llm.api_key_env (see 'arbiter help config')."
        is ModelNotFoundException ->
            if (error.backend == "ollama") "Install it with: ollama pull ${error.model}" else "Check llm.model in arbiter.yaml, or --model."
        is ContextWindowExceededException -> "Raise llm.context_tokens (or set it to auto), lower verify.max_batch, or use a model with a larger context window."
        is FileReadException -> error.cause?.let { cause -> "${cause::class.simpleName}: ${cause.message}" }
        else -> null
    }
}
