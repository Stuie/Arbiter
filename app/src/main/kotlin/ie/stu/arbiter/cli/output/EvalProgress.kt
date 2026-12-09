package ie.stu.arbiter.cli.output

import ie.stu.arbiter.cli.Console
import ie.stu.arbiter.eval.EvalEvent

/**
 * Progress on stderr for `arbiter eval`: a line per case run with its score (green when every expected verdict was
 * reached, red otherwise); the verifier's own progress shows on the status line, or in full with `--verbose`.
 */
class EvalProgress(private val console: Console) {
    private val verification = ProgressPrinter(console)

    /** Prints the line(s) for [event]. */
    fun on(event: EvalEvent) {
        when (event) {
            is EvalEvent.Started ->
                console.progress("Eval: ${Words.count(event.cases.size, "case")}" + if (event.repeat > 1) ", ${event.repeat} runs each" else "")
            is EvalEvent.CaseFailed -> console.error("Case ${event.case} cannot be loaded: ${event.message.trim()}")
            is EvalEvent.RunStarted ->
                console.progress(
                    "${event.case}" + (if (event.repeat > 1) " (run ${event.run}/${event.repeat})" else "") +
                        ": " + (event.chapter?.displayName ?: Words.count(event.chapters.size, "chapter")) +
                        ", ${Words.count(event.contracts, "contract")}",
                )
            is EvalEvent.Verification -> if (console.live || console.verbose) verification.on(event.event)
            is EvalEvent.RunFinished -> {
                val m = event.metrics
                val rate = m.passRate?.let { String.format(java.util.Locale.ROOT, "%.0f%%", it * 100) } ?: "-"
                val score = "${m.passed}/${m.trials} expected verdicts reached ($rate)"
                val coloured = if (m.passed == m.trials && event.error == null) console.style.pass(score) else console.style.fail(score)
                console.progress("  ${event.case}: $coloured" + (event.error?.let { "; " + console.style.error(it) } ?: ""))
            }
            is EvalEvent.Completed -> event.report.aborted?.let { console.error("The eval stopped early: $it") }
        }
    }
}
