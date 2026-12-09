package ie.stu.arbiter.verifier

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.steps.Step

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

    /**
     * An LLM call is about to be made for [contracts] (one path for SINGLE strategy or a retry).
     *
     * @property reading 1 for the first reading; 2 when problem verdicts are read again, 3 when the first two
     *   readings disagreed (decision 0504).
     */
    data class BatchStarted(override val chapter: ChapterRef, val contracts: List<ContractPath>, val reading: Int = 1) : VerificationEvent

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

    /**
     * A comparison step that needs the model is starting (decision 1009): the notes on [noting], or a decision or a
     * confirmation. Steps answered from the cache are not reported.
     *
     * @property chapter the chapter whose run this belongs to: the owner of a `see` contract; for the comparisons
     *   across chapters at the end of a run ([across]), the chapter being noted, else the run's last chapter.
     * @property index which unit of [step] this is, from 1.
     * @property total how many units of [step] need the model; 0 when not known in advance (confirmations).
     * @property noting for [Step.NOTES], the chapter being noted.
     */
    data class Comparing(
        override val chapter: ChapterRef,
        val step: Step,
        val index: Int,
        val total: Int,
        val noting: ChapterRef? = null,
        val across: Boolean = false,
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
