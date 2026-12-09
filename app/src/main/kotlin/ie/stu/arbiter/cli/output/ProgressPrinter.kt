package ie.stu.arbiter.cli.output

import ie.stu.arbiter.cli.Console
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.steps.Step
import ie.stu.arbiter.verifier.VerificationEvent

/**
 * Turns verification events into progress on stderr (plan §5, finding F19, decision 0914). Progress never repeats
 * the results; the report does that.
 *
 * - On an interactive colour terminal ([Console.live]): one status line, redrawn in place and gone when the report
 *   prints: `Checking 2/7: The Ferry, 3/4 contracts (asking the model)`.
 * - Elsewhere (a pipe, a file, CI): one line per chapter that has contracts: `Checking 2/7: The Ferry (4 contracts)`.
 * - With `--verbose`: a line per contract and per model call, the verifier's warnings, and a summary per chapter.
 *
 * A chapter that fails is reported by the report itself (as NOT CHECKED); with `--verbose` it is also printed here.
 *
 * @param chapters how many chapters the run checks, for the `2/7` position; null when unknown.
 * @param label the word before the chapter (`Checking`, or `Re-checking` in watch mode).
 */
class ProgressPrinter(
    private val console: Console,
    private val chapters: Int? = null,
    private val label: String = "Checking",
) {
    private var position = 0
    private var chapter: ChapterRef? = null
    private var total = 0
    private var done = 0
    private var asking = false
    private val printedStages = HashSet<String>()

    /** Prints the line(s) for [event]. */
    fun on(event: VerificationEvent) {
        val verbose = console.verbose
        when (event) {
            is VerificationEvent.Started -> {
                position++
                chapter = event.chapter
                total = event.contractCount
                done = 0
                asking = false
                val counted = contracts(total, event.bookContracts)
                when {
                    verbose -> console.progress("$label ${where()}${Words.chapter(event.chapter)}: $counted")
                    console.live -> console.status(statusLine())
                    total > 0 -> console.progress("$label ${where()}${event.chapter.displayName} ($counted)")
                }
            }
            is VerificationEvent.BatchStarted -> {
                asking = true
                if (verbose) {
                    val n = event.contracts.size
                    console.progress(
                        when (event.reading) {
                            1 -> "  Asking the model about ${Words.count(n, "contract")}..."
                            2 -> "  Asking again about ${Words.count(n, "possible problem")}..."
                            else -> "  Asking a third time about ${Words.count(n, "contract")} the first two readings disagree on..."
                        },
                    )
                } else {
                    console.status(statusLine())
                }
            }
            is VerificationEvent.ContractVerified -> {
                done = event.index
                asking = false
                if (verbose) {
                    val r = event.result
                    val cached = if (r.fromCache) " (cached)" else ""
                    console.progress("  [${event.index}/${event.total}] ${r.contract.path} ... ${Words.status(r.status)}$cached")
                } else {
                    console.status(statusLine())
                }
            }
            is VerificationEvent.Comparing -> comparing(event)
            is VerificationEvent.Warning -> if (verbose) console.warn(event.message)
            is VerificationEvent.Completed ->
                if (verbose) console.progress("  Done in ${Words.duration(event.report.stats.durationMs)}: ${Words.summary(event.report.summary)}")
            is VerificationEvent.Failed ->
                if (verbose) console.error("${event.chapter.displayName} was not checked: ${event.error.message.orEmpty().trim()}")
        }
    }

    /**
     * Comparison steps (decision 1009): on a live terminal, `Comparing: notes 3/14 (The Ferry)` in the status line;
     * elsewhere one line when a step starts (`Comparing: taking notes in 14 chapters`); with `--verbose`, a line per
     * call.
     */
    private fun comparing(event: VerificationEvent.Comparing) {
        val what = when (event.step) {
            Step.NOTES -> "notes" + (if (event.total > 0) " ${event.index}/${event.total}" else "") + (event.noting?.let { " (${it.displayName})" } ?: "")
            Step.DECIDE -> "deciding" + if (event.total > 0) " ${event.index}/${event.total}" else ""
            Step.CONFIRM -> "confirming a possible problem"
        }
        val where = if (event.across) "Comparing chapters" else "Comparing"
        val stage = "${event.across}/${event.chapter.id}/${event.step}"
        when {
            console.verbose -> console.progress("  $where: $what")
            console.live -> console.status("$where: $what")
            printedStages.add(stage) -> console.progress(
                when (event.step) {
                    Step.NOTES -> "$where: taking notes in ${Words.count(event.total, "chapter")}"
                    Step.DECIDE -> "$where: deciding"
                    Step.CONFIRM -> "$where: confirming possible problems"
                },
            )
        }
    }

    /** `11 contracts`, `11 contracts + 3 for the book`, or `3 for the book` (decision 1006). */
    private fun contracts(total: Int, book: Int): String = when {
        book == 0 -> Words.count(total, "contract")
        total == book -> "$book for the book"
        else -> "${Words.count(total - book, "contract")} + $book for the book"
    }

    private fun where(): String = chapters?.takeIf { it > 1 }?.let { "$position/$it: " } ?: ""

    private fun statusLine(): String {
        val name = chapter?.displayName.orEmpty()
        val count = if (total > 0) ", $done/$total contracts" else ""
        val model = if (asking) " (asking the model)" else ""
        return "$label ${where()}$name$count$model"
    }
}
