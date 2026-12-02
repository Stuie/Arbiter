package ie.stu.arbiter.cli.commands

import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.clikt.parameters.groups.provideDelegate
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.long
import com.github.ajalt.clikt.parameters.types.restrictTo
import ie.stu.arbiter.WatchSettings
import ie.stu.arbiter.cli.ArbiterCommand
import ie.stu.arbiter.cli.BackendOptions
import ie.stu.arbiter.cli.CliEnvironment
import ie.stu.arbiter.cli.ExitCodes
import ie.stu.arbiter.cli.Placeholders
import ie.stu.arbiter.cli.ReportOptions
import ie.stu.arbiter.cli.VerifyRunOptions
import ie.stu.arbiter.cli.output.TextFormatter
import ie.stu.arbiter.cli.output.WatchPrinter
import ie.stu.arbiter.contracts.Severity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds

/**
 * `arbiter watch [CHAPTER...]`: checks the chapters once, then again whenever their text or contracts change
 * (plan §5, finding F29, decision 0855). Runs until Ctrl+C.
 */
class WatchCommand(env: CliEnvironment) : ArbiterCommand("watch", env) {

    override val helpText: String =
        "Check chapters, then re-check them whenever their text or contracts change.\n\n" +
            "The first run prints full reports. After that, each save prints only what changed: the contracts whose " +
            "status moved (for example 'not found -> satisfied') and the chapter's new summary. Press Ctrl+C to stop."

    private val chapters: List<String> by argument("CHAPTER", help = "Chapters to watch (id, number or title); all when omitted").multiple()

    private val debounce: Long by option(
        "--debounce",
        metavar = "MS",
        help = "Wait until the files have been quiet this long (milliseconds) before re-checking (default 1500)",
    ).long().restrictTo(min = 0).default(1500)

    private val poll: Boolean by option(
        "--poll",
        help = "Look for changes every second instead of relying on the operating system's notifications (for network drives)",
    ).flag()

    private val report by ReportOptions()
    private val run by VerifyRunOptions()
    private val backend by BackendOptions()

    override suspend fun execute(): Int {
        val project = backend.applyTo(run.applyTo(loadProject()))
        announce(project)
        val arbiter = open(project, run.verifyOptions(project.config))
        val finished = CountDownLatch(1)
        try {
            val selected = arbiter.selectChapters(chapters)
            val ids = if (chapters.isEmpty()) null else selected.map { it.id }
            arbiter.lint().filter { it.severity != Severity.INFO || console.verbose }.forEach {
                if (it.severity == Severity.ERROR) console.always(it.render()) else console.note(it.render())
            }
            preflight(arbiter)?.let { return it }

            val printer = WatchPrinter(
                console, report.format, TextFormatter(report.timings, report.problemsOnly), env.clock,
                placeholders = { refs -> Placeholders.count(arbiter, refs) },
            )
            val settings = WatchSettings(debounce = debounce.milliseconds, polling = poll, watcher = env.watcherFactory)
            untilInterrupted(finished) { arbiter.watch(ids, settings = settings).collect { printer.on(it) } }
            console.note("Stopped watching.")
            return ExitCodes.OK
        } finally {
            arbiter.close()
            finished.countDown()
        }
    }

    /**
     * Runs [block] until it ends or the program is interrupted (Ctrl+C). On Ctrl+C a shutdown hook cancels [block]
     * and waits (at most 5 seconds) for [finished], which the caller counts down once it has printed its last line
     * and closed the project, so the file watcher is closed and the run in progress stops cleanly. Results already
     * verified are in the cache. The process then ends with the JVM's interrupt status (130).
     */
    private suspend fun untilInterrupted(finished: CountDownLatch, block: suspend () -> Unit) = coroutineScope {
        val job = launch { block() }
        val hook = Thread {
            job.cancel(CancellationException("Interrupted"))
            finished.await(5, TimeUnit.SECONDS)
        }
        val registered = try {
            Runtime.getRuntime().addShutdownHook(hook)
            true
        } catch (e: IllegalStateException) {
            false
        }
        try {
            job.join()
        } finally {
            if (registered) {
                try {
                    Runtime.getRuntime().removeShutdownHook(hook)
                } catch (e: IllegalStateException) {
                    // Shutting down already: the hook is running and waits for [finished].
                }
            }
        }
    }
}
