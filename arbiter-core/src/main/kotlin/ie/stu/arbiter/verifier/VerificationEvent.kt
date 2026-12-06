package ie.stu.arbiter.verifier

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationResult

/**
 * Progress of one chapter's verification run (plan F19), consumed by the CLI now and a GUI later.
 * See [ChapterVerifier.verify] for ordering guarantees.
 */
sealed interface VerificationEvent {
    /** The chapter this event belongs to. */
    val chapter: ChapterRef

    /**
     * The run started; [contractCount] contracts will each get one [ContractVerified]. Of them, [bookContracts]
     * are derived from book contracts (decision 1006): their results become parts of the book section and are left
     * out of the chapter's report.
     */
    data class Started(override val chapter: ChapterRef, val contractCount: Int, val bookContracts: Int = 0) : VerificationEvent

    /** An LLM call is about to be made for [contracts] (one path for SINGLE strategy or a retry). */
    data class BatchStarted(override val chapter: ChapterRef, val contracts: List<ContractPath>) : VerificationEvent

    /**
     * A contract has its result (from the cache, the model, or an error).
     *
     * @property index 1-based position in emission order.
     * @property total the number of contracts in the run (same as [Started.contractCount]).
     */
    data class ContractVerified(
        override val chapter: ChapterRef,
        val result: VerificationResult,
        val index: Int,
        val total: Int,
    ) : VerificationEvent

    /** Something the author should know that is not tied to one result (also copied into the report's warnings). */
    data class Warning(override val chapter: ChapterRef, val message: String) : VerificationEvent

    /** Terminal: the run finished; [report] holds every result in contract-set order. */
    data class Completed(override val chapter: ChapterRef, val report: ChapterVerificationReport) : VerificationEvent

    /**
     * Terminal: the run stopped because the backend became unusable.
     *
     * @property error the failure (`error.isBackendUnavailable` is true).
     * @property partialReport results completed before the failure (in contract-set order, without the
     *   unfinished contracts), or null if nothing completed.
     */
    data class Failed(
        override val chapter: ChapterRef,
        val error: ArbiterException,
        val partialReport: ChapterVerificationReport?,
    ) : VerificationEvent
}
