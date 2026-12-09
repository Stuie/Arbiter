package ie.stu.arbiter.verifier

import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.llm.LlmOptions
import ie.stu.arbiter.llm.ReasoningEffort
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** How contracts are grouped into LLM calls (decision 0005). YAML values: `batched`, `single`. */
@Serializable
enum class VerificationStrategy {
    /** Several contracts per call, grouped by reasoning tier, at most `VerifyOptions.maxBatchSize` per call. */
    @SerialName("batched")
    BATCHED,

    /** One contract per call. */
    @SerialName("single")
    SINGLE,
}

/**
 * Options for one verification run.
 *
 * @property strategy batched (default) or one contract per call.
 * @property maxBatchSize most contracts per call in [VerificationStrategy.BATCHED] mode (>= 1).
 * @property useCache whether cached results may be reused and new results saved.
 * @property reasoning a fixed reasoning effort for every call; null = by category tier (LOW for must_establish,
 *   must_occur, state_after, outline; MEDIUM for must_achieve, must_not; decision 0004).
 * @property reasoningOff when true, requests carry no reasoning parameter at all (`LlmOptions.reasoning =
 *   null`), overriding [reasoning]. Set from `llm.reasoning: off`.
 * @property llmOptions the base options for every request (temperature, seed, context size from the config).
 *   The verifier copies them per call, setting `reasoning` from [reasoning]/[reasoningOff] and choosing
 *   `maxOutputTokens` itself when this leaves it null; the `reasoning` field here is ignored.
 * @property recheck whether PARTIAL and VIOLATED verdicts are read again at the next seed, with a
 *   third reading when the first two disagree (decision 0504). Set from `verify.recheck`.
 */
data class VerifyOptions(
    val strategy: VerificationStrategy = VerificationStrategy.BATCHED,
    val maxBatchSize: Int = 12,
    val useCache: Boolean = true,
    val reasoning: ReasoningEffort? = null /* null = by category tier */,
    val reasoningOff: Boolean = false,
    val llmOptions: LlmOptions = LlmOptions(),
    val recheck: Boolean = true,
) {
    init {
        require(maxBatchSize >= 1) { "maxBatchSize must be >= 1 but was $maxBatchSize" }
    }
}

/**
 * Verifies one chapter against its contracts.
 *
 * Create implementations with the LLM client, quote locator and cache they need (constructor injection);
 * the interface carries only per-run inputs.
 */
interface ChapterVerifier {
    /**
     * Verifies [chapter] against [contracts], reporting progress as [VerificationEvent]s.
     *
     * The returned flow is **cold**: each collection performs a new run. Event order:
     * 1. exactly one [VerificationEvent.Started];
     * 2. then, in any interleaving that respects causality: [VerificationEvent.ContractVerified] for cache hits
     *    (emitted before any LLM call), [VerificationEvent.BatchStarted] before each LLM call, the
     *    [VerificationEvent.ContractVerified]s produced by that call, and [VerificationEvent.Warning]s;
     * 3. exactly one terminal event, [VerificationEvent.Completed] or [VerificationEvent.Failed], after which
     *    the flow completes normally.
     *
     * Every contract gets exactly one [VerificationEvent.ContractVerified] in a completed run; `index` counts
     * 1..`total` in emission order. Contracts whose scope names a section the chapter does not have, and
     * contracts whose LLM call failed with a non-backend [ie.stu.arbiter.ArbiterException] (unusable reply,
     * truncated output after retry, context window exceeded), get an `ERROR` result and the run continues.
     * A backend-unavailable failure (`ArbiterException.isBackendUnavailable`) ends the run with
     * [VerificationEvent.Failed] carrying the results so far.
     *
     * An empty contract set completes immediately with an empty report (no LLM calls). The report's warnings are
     * the chapter's warnings, then the contract set's warnings (`ContractWarning.render()`), then any
     * [VerificationEvent.Warning] messages. The report's `source` is `chapter.sourceDescription` and its
     * `contractSources` are `contracts.sources`. Cancellation of the collector cancels in-flight LLM calls and
     * emits no terminal event; results already completed stay cached. Non-Arbiter exceptions (bugs) propagate.
     */
    fun verify(
        chapter: ManuscriptChapter,
        contracts: ContractSet,
        options: VerifyOptions = VerifyOptions(),
    ): Flow<VerificationEvent>

    /**
     * The cached results of [contracts] in [chapter] that a run would reuse as they are, by path, without asking
     * the model (decision 1006: the book section of a subset run). Contracts with no usable cached result are
     * left out. Empty when caching is off or unavailable; never throws for cache problems.
     */
    suspend fun cached(chapter: ManuscriptChapter, contracts: List<Contract>, options: VerifyOptions = VerifyOptions()): Map<String, VerificationResult> =
        emptyMap()
}
