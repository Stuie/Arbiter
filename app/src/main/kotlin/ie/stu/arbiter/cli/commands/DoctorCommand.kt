package ie.stu.arbiter.cli.commands

import com.github.ajalt.clikt.parameters.groups.provideDelegate
import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.DoctorCheck
import ie.stu.arbiter.DoctorCheck.Kind
import ie.stu.arbiter.DoctorCheck.Status
import ie.stu.arbiter.DoctorReport
import ie.stu.arbiter.cli.ArbiterCommand
import ie.stu.arbiter.cli.BackendOptions
import ie.stu.arbiter.cli.CliEnvironment
import ie.stu.arbiter.cli.ExitCodes
import ie.stu.arbiter.cli.output.JsonOutput
import ie.stu.arbiter.cli.output.OutputFormat
import ie.stu.arbiter.cli.output.Words
import ie.stu.arbiter.llm.LlmHealth
import ie.stu.arbiter.project.LlmConfig
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `arbiter doctor`: checks the configuration, the manuscript, the contracts, the model backend and model, the
 * context window and the cache, without verifying anything (plan §5, finding F12, decision 0806).
 *
 * Exit status: 0 when nothing is broken (warnings allowed), 3 when the backend or model is unavailable, 2 for any
 * other error. Without a project it still checks the backend, so it doubles as "is Ollama ready?".
 */
class DoctorCommand(env: CliEnvironment) : ArbiterCommand("doctor", env) {

    override val seeAlso: List<String> = listOf("config", "sources")

    override val helpText: String =
        "Check the setup: project file, manuscript, contracts, model backend, model, context window and cache.\n\n" +
            "Run it after 'arbiter init', after changing arbiter.yaml, or whenever verify fails in a way you do not " +
            "understand. Exit status 0 when nothing is broken, 3 when the model backend or model is unavailable, 2 " +
            "for any other problem."

    private val format: OutputFormat by formatOption()
    private val backend by BackendOptions()

    override suspend fun execute(): Int {
        val project = try {
            backend.applyTo(loadProject())
        } catch (e: ConfigException) {
            console.debug(e)
            return print(withoutProject(e))
        }
        val arbiter = open(project)
        val report = try {
            arbiter.doctor()
        } finally {
            arbiter.close()
        }
        return print(report)
    }

    private fun print(report: DoctorReport): Int {
        val code = when {
            report.backendUnavailable -> ExitCodes.BACKEND
            !report.ok -> ExitCodes.INPUT
            else -> ExitCodes.OK
        }
        when (format) {
            OutputFormat.JSON -> console.raw(json(report, code))
            OutputFormat.TEXT -> console.out(text(report))
        }
        return code
    }

    /**
     * The checks that can run without a project: the configuration error itself, then the backend and model with
     * the default settings plus any `--backend`/`--model`/`--base-url` given.
     */
    private suspend fun withoutProject(error: ConfigException): DoctorReport {
        val checks = mutableListOf(
            DoctorCheck(Kind.CONFIG, Status.ERROR, error.message.orEmpty().trim(), "Run 'arbiter init' in your project folder, or give --config."),
        )
        listOf(Kind.SOURCE, Kind.CHAPTERS, Kind.CONTRACTS).forEach { checks += DoctorCheck(it, Status.INFO, "Not checked: there is no project.") }
        var health: LlmHealth? = null
        val client = try {
            env.llmFactory(backend.applyTo(LlmConfig()))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            checks += DoctorCheck(Kind.BACKEND, Status.ERROR, "The model client cannot be created: ${e.message}", "Check --backend, --model and --base-url.")
            null
        }
        if (client != null) {
            try {
                val d = client.descriptor
                val where = "${d.backend} ${d.model}" + (d.baseUrl?.let { " at $it" } ?: "")
                health = client.health()
                val h = health
                if (h.reachable) {
                    checks += DoctorCheck(Kind.BACKEND, Status.OK, where)
                    checks += if (h.modelAvailable) {
                        DoctorCheck(Kind.MODEL, Status.OK, "Model '${d.model}' is available" + if (h.supportsReasoning == true) " and supports reasoning effort." else ".")
                    } else {
                        DoctorCheck(Kind.MODEL, Status.ERROR, h.message ?: "Model '${d.model}' is not available.")
                    }
                    checks += h.modelContextLength?.let { DoctorCheck(Kind.CONTEXT, Status.INFO, "The model's context window holds ${Words.number(it)} tokens.") }
                        ?: DoctorCheck(Kind.CONTEXT, Status.INFO, "The model's context window is unknown.")
                } else {
                    checks += DoctorCheck(Kind.BACKEND, Status.ERROR, "$where is not reachable" + (h.message?.let { ": $it" } ?: ""))
                    checks += DoctorCheck(Kind.MODEL, Status.INFO, "Not checked: the backend is not available.")
                    checks += DoctorCheck(Kind.CONTEXT, Status.INFO, "Not checked: the backend is not available.")
                }
            } finally {
                client.close()
            }
        }
        checks += DoctorCheck(Kind.CACHE, Status.INFO, "Not checked: there is no project.")
        return DoctorReport(checks, health)
    }

    private fun text(report: DoctorReport): String = buildString {
        appendLine("Arbiter doctor")
        appendLine()
        val width = Kind.entries.maxOf { it.title.length }
        for (check in report.checks) {
            val label = "${statusLabel(check.status).padEnd(8)} ${check.kind.title.padEnd(width)}  "
            val indent = " ".repeat(label.length)
            val coloured = colour(check.status, statusLabel(check.status).padEnd(8)) + label.drop(8)
            appendLine(coloured + check.message.trim().replace("\n", "\n$indent"))
            check.hint?.let { appendLine(indent + console.style.dim("Hint: $it")) }
        }
        appendLine()
        val errors = report.checks.count { it.status == Status.ERROR }
        val warnings = report.checks.count { it.status == Status.WARNING }
        val style = console.style
        appendLine(
            when {
                errors > 0 -> style.fail("${Words.count(errors, "problem")} to fix before verifying") +
                    if (warnings > 0) ", and ${Words.count(warnings, "warning")}." else "."
                warnings > 0 -> style.warn("Ready, with ${Words.count(warnings, "warning")} worth a look.")
                else -> style.pass("Ready: no problems found.")
            },
        )
    }

    private fun colour(status: Status, text: String): String = when (status) {
        Status.OK -> console.style.pass(text)
        Status.INFO -> console.style.dim(text)
        Status.WARNING -> console.style.warn(text)
        Status.ERROR -> console.style.fail(text)
    }

    private fun statusLabel(status: Status): String = when (status) {
        Status.OK -> "OK"
        Status.INFO -> "INFO"
        Status.WARNING -> "WARNING"
        Status.ERROR -> "ERROR"
    }

    private fun json(report: DoctorReport, code: Int): String = JsonOutput.pretty.encodeToString(
        JsonElement.serializer(),
        buildJsonObject {
            put("ok", report.ok)
            put("exitCode", code)
            putJsonArray("checks") {
                report.checks.forEach { c ->
                    add(
                        buildJsonObject {
                            put("kind", c.kind.name.lowercase())
                            put("title", c.kind.title)
                            put("status", c.status.name.lowercase())
                            put("message", c.message)
                            put("hint", c.hint)
                        },
                    )
                }
            }
            val h = report.health
            if (h == null) {
                put("health", kotlinx.serialization.json.JsonNull)
            } else {
                put(
                    "health",
                    buildJsonObject {
                        put("reachable", h.reachable)
                        put("modelAvailable", h.modelAvailable)
                        put("modelContextLength", h.modelContextLength)
                        put("supportsReasoning", h.supportsReasoning)
                        put("message", h.message)
                    },
                )
            }
        },
    )
}
