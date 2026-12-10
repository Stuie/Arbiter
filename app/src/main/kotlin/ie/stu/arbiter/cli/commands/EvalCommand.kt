package ie.stu.arbiter.cli.commands

import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.clikt.parameters.groups.provideDelegate
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.int
import com.github.ajalt.clikt.parameters.types.path
import com.github.ajalt.clikt.parameters.types.restrictTo
import ie.stu.arbiter.cli.ArbiterCommand
import ie.stu.arbiter.cli.BackendOptions
import ie.stu.arbiter.cli.CliEnvironment
import ie.stu.arbiter.cli.ExitCodes
import ie.stu.arbiter.cli.StrategyOptions
import ie.stu.arbiter.cli.output.EvalProgress
import ie.stu.arbiter.cli.output.OutputFormat
import ie.stu.arbiter.eval.EvalCorpus
import ie.stu.arbiter.eval.EvalEvent
import ie.stu.arbiter.eval.EvalOptions
import ie.stu.arbiter.eval.EvalReport
import ie.stu.arbiter.eval.EvalReportFormat
import ie.stu.arbiter.eval.EvalRunner
import ie.stu.arbiter.project.NeoLibraryGuard
import ie.stu.arbiter.project.ProjectConfig
import ie.stu.arbiter.project.SourceConfig
import ie.stu.arbiter.project.SourceType
import ie.stu.arbiter.text.TolerantQuoteLocator
import ie.stu.arbiter.text.TypographicNormalizer
import ie.stu.arbiter.verifier.DefaultChapterVerifier
import java.nio.file.Files
import java.nio.file.Path

/**
 * `arbiter eval [CASE...]`: runs the evaluation corpus through the model and scores the verdicts against the
 * expected ones (plan §5, §7; decisions 0700–0706, 0857). The cache is never used.
 *
 * The model settings are the defaults, then the `llm` and `verify` sections of `--config` if given, then the
 * command-line overrides. Exit status: 0 when the eval ran (whatever the pass rate), 2 when a case could not be
 * loaded, 3 when the backend was unavailable.
 */
class EvalCommand(env: CliEnvironment) : ArbiterCommand("eval", env) {

    override val seeAlso: List<String> = listOf("config", "report")

    override val helpText: String =
        "Measure how well a model and prompt reach the expected verdicts on the evaluation corpus.\n\n" +
            "Each case in the corpus is a public-domain chapter with contracts and the verdicts a careful reader " +
            "would give. The report shows pass rates by case, category and tag, a confusion matrix, evidence and " +
            "timing. The cache is never used.\n\n" +
            "Exit status: 0 when the eval ran, whatever the pass rate; 2 when a case could not be loaded; 3 when " +
            "the model backend cannot be used."

    private val cases: List<String> by argument("CASE", help = "Cases to run (folder names); all when omitted").multiple()

    private val corpus: Path by option("--corpus", metavar = "DIR", help = "The corpus folder (default: eval/corpus)")
        .path().default(Path.of(EvalCorpus.DEFAULT_CORPUS_DIR))

    private val repeat: Int by option("--repeat", metavar = "N", help = "Run each case N times to measure how much the verdicts vary (default 1)")
        .int().restrictTo(min = 1).default(1)

    private val output: Path? by option("--output", metavar = "DIR", help = "Also write report.json and report.txt to this folder").path()

    private val showPassing: Boolean by option("--show-passing", help = "List the trials that passed as well as the failures").flag()

    private val format: OutputFormat by formatOption()
    private val run by StrategyOptions()
    private val backend by BackendOptions()

    override suspend fun execute(): Int {
        output?.let { resolve(it) }?.let { dir ->
            NeoLibraryGuard.libraryContaining(dir)?.let { library ->
                console.error(
                    "$dir is inside the Neo library $library. Arbiter never writes into a Neo library.",
                    "Choose an --output folder outside the library.",
                )
                return ExitCodes.INPUT
            }
        }
        val corpusDir = resolve(corpus)
        val loaded = EvalCorpus.loadAll(corpusDir, cases)
        val base = global.config?.let { env.projectLoader.loadConfig(resolve(it)).config }
            ?: ProjectConfig(source = SourceConfig(SourceType.FILE, "unused"))
        val config = run.applyTo(base).let { it.copy(llm = backend.applyTo(it.llm)) }
        val client = env.llmFactory(config.llm)
        try {
            val health = client.health()
            if (!health.isReady) {
                console.error(health.message ?: "The model backend is not ready.", "Run 'arbiter doctor' to check the setup.")
                return ExitCodes.BACKEND
            }
            val normalizer = TypographicNormalizer()
            val verifier = DefaultChapterVerifier(client, cache = null, normalizer = normalizer, quoteLocator = TolerantQuoteLocator(normalizer))
            val options = EvalOptions(repeat = repeat, verifyOptions = config.toVerifyOptions().copy(useCache = false))
            val progress = EvalProgress(console)
            var report: EvalReport? = null
            var caseFailures = 0
            EvalRunner(verifier, llm = client).run(loaded, options, corpus = corpusDir.toString()).collect { event ->
                progress.on(event)
                if (event is EvalEvent.CaseFailed) caseFailures++
                if (event is EvalEvent.Completed) report = event.report
            }
            val result = checkNotNull(report) { "the eval ended without a report" }
            when (format) {
                OutputFormat.JSON -> console.raw(EvalReportFormat.json(result))
                OutputFormat.TEXT -> console.out(EvalReportFormat.text(result, showPassing))
            }
            output?.let { write(resolve(it), result) }
            return when {
                result.aborted != null -> ExitCodes.BACKEND
                caseFailures > 0 || result.cases.any { it.error != null } -> ExitCodes.INPUT
                else -> ExitCodes.OK
            }
        } finally {
            client.close()
        }
    }

    private fun write(dir: Path, report: EvalReport) {
        Files.createDirectories(dir)
        Files.writeString(dir.resolve("report.json"), EvalReportFormat.json(report))
        Files.writeString(dir.resolve("report.txt"), EvalReportFormat.text(report, showPassing = true))
        console.note("Wrote ${dir.resolve("report.json")} and report.txt")
    }
}
