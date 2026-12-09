package ie.stu.arbiter.cli

import com.github.ajalt.clikt.parameters.groups.OptionGroup
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.choice
import ie.stu.arbiter.cli.output.OutputFormat
import ie.stu.arbiter.project.FailOn
import ie.stu.arbiter.project.LlmBackend
import ie.stu.arbiter.project.LlmConfig
import ie.stu.arbiter.project.Project
import ie.stu.arbiter.project.ProjectConfig
import ie.stu.arbiter.project.ReasoningSetting
import ie.stu.arbiter.verifier.VerificationStrategy
import ie.stu.arbiter.verifier.VerifyOptions

/**
 * `--backend`, `--model`, `--base-url`, `--reasoning`: override the `llm` section of `arbiter.yaml` for one run.
 *
 * Changing the backend without naming a model or URL drops the configured model, URL and key variable, which
 * belong to the other backend, so the new backend's defaults apply (decision 0854).
 */
class BackendOptions : OptionGroup("Model options") {
    val backend: LlmBackend? by option("--backend", help = "Model backend for this run (default: llm.backend, else ollama)")
        .choice(LlmBackend.entries.associateBy { it.key })

    val model: String? by option("--model", "-m", help = "Model name for this run, e.g. gpt-oss:20b (default: llm.model)")

    val baseUrl: String? by option("--base-url", help = "Backend URL for this run, e.g. http://127.0.0.1:11434 (default: llm.base_url)")

    val reasoning: ReasoningSetting? by option(
        "--reasoning",
        help = "Reasoning effort: auto (by contract kind), low, medium, high, or off (default: llm.reasoning)",
    ).choice(
        "auto" to ReasoningSetting.AUTO, "low" to ReasoningSetting.LOW, "medium" to ReasoningSetting.MEDIUM,
        "high" to ReasoningSetting.HIGH, "off" to ReasoningSetting.OFF,
    )

    /** [base] with these overrides applied. */
    fun applyTo(base: LlmConfig): LlmConfig {
        val switched = backend != null && backend != base.backend
        var llm = if (switched) base.copy(backend = backend!!, model = null, baseUrl = null, apiKeyEnv = null) else base
        model?.let { llm = llm.copy(model = it) }
        baseUrl?.let { llm = llm.copy(baseUrl = it) }
        reasoning?.let { llm = llm.copy(reasoning = it) }
        return llm
    }

    /** [project] with these overrides applied to its `llm` section. */
    fun applyTo(project: Project): Project = project.copy(config = project.config.copy(llm = applyTo(project.config.llm)))
}

/**
 * `--strategy` and `--no-recheck`: override `verify.strategy` and `verify.recheck` for one run. `eval` uses this
 * group alone (it never uses the cache).
 */
open class StrategyOptions : OptionGroup("Verification options") {
    val strategy: VerificationStrategy? by option(
        "--strategy",
        help = "batched: several contracts per model call (default); single: one contract per call",
    ).choice("batched" to VerificationStrategy.BATCHED, "single" to VerificationStrategy.SINGLE)

    val noRecheck: Boolean by option(
        "--no-recheck",
        help = "Ask the model once about each contract: do not read possible problems a second time (verify.recheck)",
    ).flag()

    /** [project] with the overrides applied to its `verify` section. */
    fun applyTo(project: Project): Project = project.copy(config = applyTo(project.config))

    /** [config] with the overrides applied to its `verify` section. */
    fun applyTo(config: ProjectConfig): ProjectConfig {
        var verify = config.verify
        strategy?.let { verify = verify.copy(strategy = it) }
        if (noRecheck) verify = verify.copy(recheck = false)
        return config.copy(verify = verify)
    }
}

/** `--strategy` and `--no-cache`, for the commands that use the result cache (`verify`, `watch`). */
class VerifyRunOptions : StrategyOptions() {
    val noCache: Boolean by option(
        "--no-cache",
        help = "Ignore cached results and ask the model about every contract again (new results are not saved)",
    ).flag()

    /** The verification options for [config] with `--no-cache` applied. */
    fun verifyOptions(config: ProjectConfig): VerifyOptions =
        config.toVerifyOptions().let { if (noCache) it.copy(useCache = false) else it }
}

/** `--format`, `--problems-only`, `--timings`: how reports are printed. */
class ReportOptions : OptionGroup("Output options") {
    val format: OutputFormat by option("--format", "-f", help = "text (for people, default) or json (for tools)")
        .choice("text" to OutputFormat.TEXT, "json" to OutputFormat.JSON)
        .default(OutputFormat.TEXT)

    val problemsOnly: Boolean by option("--problems-only", "-p", help = "Hide satisfied contracts").flag()

    val timings: Boolean by option("--timings", "-t", help = "Show how long each result took and the run's model usage").flag()
}

/** `--fail-on`: which results make `verify` exit with code 1. */
fun failOnChoices(): Map<String, FailOn> =
    mapOf("never" to FailOn.NEVER, "violated" to FailOn.VIOLATED, "problems" to FailOn.PROBLEMS)
