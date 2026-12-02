package ie.stu.arbiter.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.choice
import com.github.ajalt.clikt.parameters.types.path
import ie.stu.arbiter.Arbiter
import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.cli.output.OutputFormat
import ie.stu.arbiter.cli.output.createFormatter
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import kotlin.io.path.exists

/**
 * CLI command to verify a chapter draft against its contracts.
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
        .default("http://127.0.0.1:11434")

    private val model: String by option("--model", "-m", help = "LLM model to use")
        .default("gpt-oss:20b")

    private val noCache: Boolean by option("--no-cache", help = "Disable caching, re-verify all contracts")
        .flag(default = false)

    private val showTimings: Boolean by option("--timings", "-t", help = "Show timing information for each contract")
        .flag(default = false)

    private val problemsOnly: Boolean by option("--problems-only", "-p", help = "Only show problems (hide satisfied contracts)")
        .flag(default = false)

    override fun run() = runBlocking {
        val draftPath = draft ?: findDefaultFile("draft.md")
        val contractsPath = contracts ?: findDefaultFile("contracts.yaml")

        val arbiter = Arbiter.withOllama(ollamaUrl, model)

        try {
            // Check Ollama availability
            if (!arbiter.isLlmAvailable()) {
                echo("Error: Cannot connect to Ollama at $ollamaUrl", err = true)
                echo("Make sure Ollama is running: ollama run $model", err = true)
                throw RuntimeException("Ollama not available")
            }

            echo("Verifying ${draftPath.fileName} against ${contractsPath.fileName}...")

            if (noCache) {
                echo("(caching disabled)")
                echo()
                val startTime = System.currentTimeMillis()
                val report = arbiter.verifyFromPaths(
                    draftPath.toString(),
                    contractsPath.toString()
                )
                val totalTime = System.currentTimeMillis() - startTime

                val formatter = createFormatter(format, showTimings, emptyMap(), problemsOnly)
                echo(formatter.format(report))

                if (showTimings) {
                    echo()
                    echo("Total time: ${formatDuration(totalTime)}")
                }
            } else {
                val report = arbiter.verifyFromPathsCached(
                    draftPath.toString(),
                    contractsPath.toString()
                )
                echo("(${report.cacheHits} cached, ${report.cacheMisses} verified)")
                echo()

                val formatter = createFormatter(format, showTimings, report.timings, problemsOnly)
                echo(formatter.format(report.toStandardReport()))
            }

        } catch (e: ArbiterException) {
            echo("Error: ${e.message}", err = true)
            throw e
        } finally {
            arbiter.close()
        }
    }

    private fun formatDuration(ms: Long): String = when {
        ms < 1000 -> "${ms}ms"
        ms < 60_000 -> "%.1fs".format(ms / 1000.0)
        else -> "%dm %ds".format(ms / 60_000, (ms % 60_000) / 1000)
    }

    private fun findDefaultFile(name: String): Path {
        val current = Path.of(System.getProperty("user.dir"))
        val file = current.resolve(name)
        if (!file.exists()) {
            throw IllegalArgumentException(
                "$name not found in current directory. Use --${name.substringBefore('.')} to specify path."
            )
        }
        return file
    }
}
