package ie.stu.arbiter.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.choice
import com.github.ajalt.clikt.parameters.types.path
import ie.stu.arbiter.Arbiter
import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.cli.output.OutputFormat
import ie.stu.arbiter.cli.output.createFormatter
import ie.stu.arbiter.isBackendUnavailable
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.project.LlmConfig
import ie.stu.arbiter.verifier.VerificationEvent
import ie.stu.arbiter.verifier.VerifyOptions
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import kotlin.io.path.exists

/**
 * CLI command to verify a chapter draft against its contracts (legacy mode: one draft file, one contracts file).
 *
 * Phase 1: runs through the v2 core interfaces (`Arbiter.legacy`). Reports go to stdout; status, progress and
 * errors go to stderr. The CLI workstream rebuilds this command in Phase 3 (project mode, exit codes, --fail-on).
 */
class VerifyCommand : CliktCommand(name = "verify") {
    override fun help(context: com.github.ajalt.clikt.core.Context) =
        "Verify a chapter draft against its contracts"

    private val draft: Path? by option("--draft", "-d", help = "Path to draft.md")
        .path(mustExist = true, canBeDir = false)

    private val contracts: Path? by option("--contracts", "-c", help = "Path to contracts.yaml")
        .path(mustExist = true, canBeDir = false)

    private val format: OutputFormat by option("--format", "-f", help = "Output format (text or json)")
        .choice("text" to OutputFormat.TEXT, "json" to OutputFormat.JSON)
        .default(OutputFormat.TEXT)

    private val ollamaUrl: String by option("--ollama-url", help = "Ollama base URL")
        .default(LlmConfig.DEFAULT_OLLAMA_BASE_URL)

    private val model: String by option("--model", "-m", help = "LLM model to use")
        .default(LlmConfig.DEFAULT_OLLAMA_MODEL)

    private val noCache: Boolean by option(
        "--no-cache",
        help = "Disable caching, re-verify all contracts (this build has no cache yet, so every run re-verifies)",
    ).flag(default = false)

    private val showTimings: Boolean by option("--timings", "-t", help = "Show timing information for each contract")
        .flag(default = false)

    private val problemsOnly: Boolean by option("--problems-only", "-p", help = "Only show problems (hide satisfied contracts)")
        .flag(default = false)

    override fun run(): Unit = runBlocking {
        val draftPath = draft ?: findDefaultFile("draft.md", "--draft")
        val contractsPath = contracts ?: findDefaultFile("contracts.yaml", "--contracts")

        val arbiter = try {
            Arbiter.legacy(
                draftPath,
                contractsPath,
                LlmConfig(model = model, baseUrl = ollamaUrl),
                VerifyOptions(useCache = !noCache),
            )
        } catch (e: ArbiterException) {
            fail(e)
        }

        try {
            val health = arbiter.health()
            if (!health.isReady) {
                echo("Error: ${health.message ?: "The LLM backend is not ready"}", err = true)
                if (!health.reachable) echo("Make sure Ollama is running: ollama serve", err = true)
                else echo("Make sure the model is installed: ollama pull $model", err = true)
                throw ProgramResult(EXIT_BACKEND)
            }

            val chapter = arbiter.load(arbiter.chapters().single().id)
            val contractSet = arbiter.contracts(chapter)
            contractSet.warnings.forEach { echo(it.render(), err = true) }
            if (contractSet.hasErrors) throw ProgramResult(EXIT_INPUT)

            echo("Verifying ${draftPath.fileName} against ${contractsPath.fileName}...", err = true)

            var report: ChapterVerificationReport? = null
            var failure: ArbiterException? = null
            arbiter.verify(chapter, contractSet).collect { event ->
                when (event) {
                    is VerificationEvent.ContractVerified -> {
                        val r = event.result
                        val cached = if (r.fromCache) " (cached)" else ""
                        echo("[${event.index}/${event.total}] ${r.contract.path} ... ${r.status.name.lowercase()}$cached", err = true)
                    }
                    is VerificationEvent.Completed -> report = event.report
                    is VerificationEvent.Failed -> {
                        failure = event.error
                        report = event.partialReport
                    }
                    else -> Unit
                }
            }

            report?.let { echo(createFormatter(format, showTimings, problemsOnly).format(it)) }
            failure?.let { fail(it) }
        } catch (e: ArbiterException) {
            fail(e)
        } finally {
            arbiter.close()
        }
    }

    private fun fail(e: ArbiterException): Nothing {
        echo("Error: ${e.message}", err = true)
        throw ProgramResult(if (e.isBackendUnavailable) EXIT_BACKEND else EXIT_INPUT)
    }

    private fun findDefaultFile(name: String, flag: String): Path {
        val file = Path.of(System.getProperty("user.dir")).resolve(name)
        if (!file.exists()) {
            echo("Error: $name not found in the current directory. Use $flag to specify its path.", err = true)
            throw ProgramResult(EXIT_INPUT)
        }
        return file
    }

    private companion object {
        /** Usage, config or input error (plan §5). */
        const val EXIT_INPUT = 2

        /** Backend unreachable, auth failure, or model missing (plan §5). */
        const val EXIT_BACKEND = 3
    }
}
