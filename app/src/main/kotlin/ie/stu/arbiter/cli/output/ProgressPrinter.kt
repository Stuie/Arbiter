package ie.stu.arbiter.cli.output

import ie.stu.arbiter.cli.Console
import ie.stu.arbiter.verifier.VerificationEvent

/**
 * Turns verification events into progress lines on stderr (plan §5, finding F19):
 *
 * ```
 * Verifying Down the Rabbit-Hole [id: alice-ch01]: 12 contracts
 *   Asking the model about 6 contracts...
 *   [3/12] must_occur[0] ... satisfied (cached)
 *   Done in 41.2s: 10/12 satisfied, 1 partial, 1 not found, 0 violated, 0 errors
 * ```
 *
 * A chapter that fails is reported as an error (always shown, even with `--quiet`).
 */
class ProgressPrinter(private val console: Console, private val prefix: String = "") {

    /** Prints the line(s) for [event]. */
    fun on(event: VerificationEvent) {
        when (event) {
            is VerificationEvent.Started ->
                console.progress("${prefix}Verifying ${Words.chapter(event.chapter)}: ${Words.count(event.contractCount, "contract")}")
            is VerificationEvent.BatchStarted ->
                console.progress("$prefix  Asking the model about ${Words.count(event.contracts.size, "contract")}...")
            is VerificationEvent.ContractVerified -> {
                val r = event.result
                val cached = if (r.fromCache) " (cached)" else ""
                console.progress("$prefix  [${event.index}/${event.total}] ${r.contract.path} ... ${Words.status(r.status)}$cached")
            }
            is VerificationEvent.Warning -> console.warn(event.message)
            is VerificationEvent.Completed ->
                console.progress("$prefix  Done in ${Words.duration(event.report.stats.durationMs)}: ${Words.summary(event.report.summary)}")
            is VerificationEvent.Failed ->
                console.error("${event.chapter.displayName} was not verified: ${event.error.message.orEmpty().trim()}")
        }
    }
}
