package ie.stu.arbiter.cli.commands

import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.clikt.parameters.groups.provideDelegate
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.choice
import com.github.ajalt.clikt.parameters.types.path
import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.cli.ArbiterCommand
import ie.stu.arbiter.cli.BackendOptions
import ie.stu.arbiter.cli.CliEnvironment
import ie.stu.arbiter.cli.ExitCodes
import ie.stu.arbiter.cli.Placeholders
import ie.stu.arbiter.cli.ReportOptions
import ie.stu.arbiter.cli.VerifyRunOptions
import ie.stu.arbiter.cli.failOnChoices
import ie.stu.arbiter.cli.output.JsonOutput
import ie.stu.arbiter.cli.output.OutcomeCollector
import ie.stu.arbiter.cli.output.OutputFormat
import ie.stu.arbiter.cli.output.ProgressPrinter
import ie.stu.arbiter.cli.output.TextFormatter
import ie.stu.arbiter.cli.output.VerifyRun
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.isBackendUnavailable
import ie.stu.arbiter.project.FailOn
import ie.stu.arbiter.project.Project
import java.nio.file.Path

/**
 * `arbiter verify [CHAPTER...]`: checks chapters against their contracts and prints a report (plan §5).
 *
 * The report goes to stdout (text or JSON); progress, warnings and errors go to stderr. Exit codes follow
 * decision 0009: 0 when no result reaches `--fail-on`, 1 when one does, 2 for configuration or input problems
 * (including contract files with errors), 3 when the model backend is unavailable. With `--format json`, stdout
 * always holds one JSON document, also when the run stops before checking anything (decision 0908).
 */
class VerifyCommand(env: CliEnvironment) : ArbiterCommand("verify", env) {

    override val seeAlso: List<String> = listOf("report", "contracts", "book", "config")

    override val helpText: String =
        "Check chapters against their contracts and print a report.\n\n" +
            "With no CHAPTER, every chapter is checked. A CHAPTER is a chapter id, its number in reading order, or " +
            "its title. Results the model already gave for unchanged text are reused from the cache.\n\n" +
            "Exit status: 0 when no result reaches --fail-on, 1 when one does, 2 for a problem with the project, " +
            "its files or the command line, 3 when the model backend cannot be used."

    private val chapters: List<String> by argument("CHAPTER", help = "Chapters to check (id, number or title); all when omitted").multiple()

    private val draft: Path? by option("--draft", "-d", help = "A single chapter file to check (legacy mode, with --contracts)")
        .path(mustExist = true, canBeDir = false)

    private val contracts: Path? by option("--contracts", "-c", help = "The contracts file for --draft (YAML or Markdown)")
        .path(mustExist = true, canBeDir = false)

    private val failOn: FailOn? by option(
        "--fail-on",
        help = "Which results make the exit status 1: never, violated (violated or error), or problems (anything " +
            "not satisfied). Default: verify.fail_on, else problems",
    ).choice(failOnChoices())

    private val final: Boolean by option(
        "--final",
        help = "Check the draft as finished: the book file's minimums (words, chapters) become requirements, " +
            "placeholders and unwritten chapters fail the run, and so do contracts skipped because their chapter " +
            "has no text",
    ).flag()

    private val allowContractErrors: Boolean by option(
        "--allow-contract-errors",
        help = "Check chapters even when their contract files have errors (the readable contracts are checked)",
    ).flag()

    private val report by ReportOptions()
    private val run by VerifyRunOptions()
    private val backend by BackendOptions()

    private var loaded: Project? = null
    private var lintSoFar: List<ContractWarning> = emptyList()

    override suspend fun execute(): Int = try {
        verify()
    } catch (e: ArbiterException) {
        stoppedJson(ExitCodes.forError(e), e.message ?: e::class.simpleName.orEmpty(), e::class.simpleName, e.isBackendUnavailable)
        throw e
    }

    /** With `--format json`, prints the document for a run that stopped before checking anything. */
    private fun stoppedJson(exitCode: Int, message: String, errorType: String?, backendUnavailable: Boolean) {
        if (report.format != OutputFormat.JSON) return
        val project = loaded
        console.raw(
            JsonOutput.stopped(
                project = project?.description,
                failOn = (failOn ?: project?.config?.verify?.failOn)?.name?.lowercase(),
                exitCode = exitCode,
                error = message,
                errorType = errorType,
                backendUnavailable = backendUnavailable,
                lint = lintSoFar,
            ),
        )
    }

    private suspend fun verify(): Int {
        val project = backend.applyTo(run.applyTo(loadProject(draft, contracts)))
        loaded = project
        announce(project)
        val threshold = failOn ?: project.config.verify.failOn
        val arbiter = open(project, run.verifyOptions(project.config))
        try {
            val selected = arbiter.selectChapters(chapters)
            if (selected.isEmpty()) {
                console.error(
                    "The manuscript has no chapters.",
                    "Check source.path${if (project.config.source.book != null) " and source.book" else ""} in arbiter.yaml; 'arbiter chapters' lists what Arbiter finds.",
                )
                stoppedJson(ExitCodes.INPUT, "The manuscript has no chapters.", null, backendUnavailable = false)
                return ExitCodes.INPUT
            }
            val lint = arbiter.lint()
            lintSoFar = lint
            printLint(lint)
            preflight(arbiter) { message -> stoppedJson(ExitCodes.BACKEND, message, "BackendUnavailable", backendUnavailable = true) }
                ?.let { return it }

            val progress = ProgressPrinter(console, chapters = selected.size)
            val collector = OutcomeCollector()
            val ids = if (chapters.isEmpty()) null else selected.map { it.id }
            arbiter.verify(ids, allowContractErrors = allowContractErrors).collect { event ->
                progress.on(event)
                collector.on(event)
            }

            val outcome = VerifyRun(
                outcomes = collector.outcomes(Placeholders.count(arbiter, collector.chapters)),
                lint = lint,
                failOn = threshold,
                countLintErrors = !allowContractErrors,
                project = project.description,
                book = arbiter.book(final, ids),
                final = final,
            )
            when (report.format) {
                OutputFormat.JSON -> console.raw(JsonOutput.verifyRun(outcome))
                OutputFormat.TEXT -> console.out(textFormatter().format(outcome))
            }
            if (outcome.exitCode == ExitCodes.INPUT && outcome.failures.isEmpty()) {
                console.error("Some contract files have errors (listed above), so their contracts were not checked.", "Fix them, or run with --allow-contract-errors.")
            }
            return outcome.exitCode
        } finally {
            arbiter.close()
        }
    }

    private fun textFormatter() = TextFormatter(console.style, console.verbose, report.timings, report.problemsOnly)
}
