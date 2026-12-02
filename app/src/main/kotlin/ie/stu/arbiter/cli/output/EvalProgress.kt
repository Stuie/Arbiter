package ie.stu.arbiter.cli.output

import ie.stu.arbiter.cli.Console
import ie.stu.arbiter.eval.EvalEvent

/** Progress lines on stderr for `arbiter eval`. */
class EvalProgress(private val console: Console) {
    private val verification = ProgressPrinter(console, prefix = "  ")

    /** Prints the line(s) for [event]. */
    fun on(event: EvalEvent) {
        when (event) {
            is EvalEvent.Started ->
                console.progress("Eval: ${Words.count(event.cases.size, "case")}" + if (event.repeat > 1) ", ${event.repeat} runs each" else "")
            is EvalEvent.CaseFailed -> console.error("Case ${event.case} cannot be loaded: ${event.message.trim()}")
            is EvalEvent.RunStarted ->
                console.progress(
                    "${event.case}" + (if (event.repeat > 1) " (run ${event.run}/${event.repeat})" else "") +
                        ": ${event.chapter.displayName}, ${Words.count(event.contracts, "contract")}",
                )
            is EvalEvent.Verification -> verification.on(event.event)
            is EvalEvent.RunFinished -> {
                val m = event.metrics
                val rate = m.passRate?.let { String.format(java.util.Locale.ROOT, "%.0f%%", it * 100) } ?: "-"
                console.progress("  ${event.case}: ${m.passed}/${m.trials} expected verdicts reached ($rate)" + (event.error?.let { "; $it" } ?: ""))
            }
            is EvalEvent.Completed -> event.report.aborted?.let { console.error("The eval stopped early: $it") }
        }
    }
}
