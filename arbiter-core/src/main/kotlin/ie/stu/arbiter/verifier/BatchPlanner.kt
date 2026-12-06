package ie.stu.arbiter.verifier

import ie.stu.arbiter.llm.ReasoningEffort
import ie.stu.arbiter.model.ContractCategory

/** Reasoning effort by contract category (plan F16/F17, decision 0004). */
object ReasoningTiers {

    /**
     * LOW for must_establish, must_occur, state_after and outline; MEDIUM for must_achieve, must_not, canon and across
     * (which is compared in steps and only reaches a chapter prompt through the API).
     */
    fun tierOf(category: ContractCategory): ReasoningEffort = when (category) {
        ContractCategory.MUST_ESTABLISH,
        ContractCategory.MUST_OCCUR,
        ContractCategory.STATE_AFTER,
        ContractCategory.OUTLINE -> ReasoningEffort.LOW

        ContractCategory.MUST_ACHIEVE,
        ContractCategory.MUST_NOT,
        ContractCategory.CANON,
        ContractCategory.ACROSS -> ReasoningEffort.MEDIUM
    }

    /**
     * The effort to request for [category]: null when [VerifyOptions.reasoningOff], else the fixed
     * [VerifyOptions.reasoning] if set, else [tierOf].
     */
    fun effortFor(category: ContractCategory, options: VerifyOptions): ReasoningEffort? = when {
        options.reasoningOff -> null
        else -> options.reasoning ?: tierOf(category)
    }
}

/**
 * One planned LLM call.
 *
 * @property effort the reasoning effort for the call (null = send none).
 * @property items the contracts (or their positions) to verify in the call, in contract-set order.
 */
data class Batch<T>(val effort: ReasoningEffort?, val items: List<T>)

/** Groups contracts into LLM calls (decision 0005, decision 0500). */
object BatchPlanner {

    /**
     * Plans the calls for [items] (in contract-set order) under [options].
     *
     * - [VerificationStrategy.SINGLE]: one call per item, in order.
     * - [VerificationStrategy.BATCHED]: items are grouped by their reasoning effort ([ReasoningTiers.effortFor]);
     *   groups run cheapest first (no effort, LOW, MEDIUM, HIGH) and keep contract-set order inside. Each group is
     *   split into the fewest calls of at most [VerifyOptions.maxBatchSize] items, with sizes as even as possible
     *   (13 items with a maximum of 12 become 7 + 6, not 12 + 1).
     *
     * @param category the category of an item.
     */
    fun <T> plan(items: List<T>, options: VerifyOptions, category: (T) -> ContractCategory): List<Batch<T>> {
        if (items.isEmpty()) return emptyList()
        if (options.strategy == VerificationStrategy.SINGLE) {
            return items.map { Batch(ReasoningTiers.effortFor(category(it), options), listOf(it)) }
        }
        val groups = items.groupBy { ReasoningTiers.effortFor(category(it), options) }
        return groups.keys
            .sortedBy { it?.ordinal ?: -1 }
            .flatMap { effort -> evenChunks(groups.getValue(effort), options.maxBatchSize).map { Batch(effort, it) } }
    }

    /** Splits [items] into the fewest chunks of at most [max], with sizes differing by at most one. */
    internal fun <T> evenChunks(items: List<T>, max: Int): List<List<T>> {
        val chunkCount = (items.size + max - 1) / max
        val base = items.size / chunkCount
        val larger = items.size % chunkCount
        val chunks = ArrayList<List<T>>(chunkCount)
        var start = 0
        for (i in 0 until chunkCount) {
            val size = base + if (i < larger) 1 else 0
            chunks += items.subList(start, start + size)
            start += size
        }
        return chunks
    }
}

/**
 * Output-token budgets for verification calls, used when `VerifyOptions.llmOptions.maxOutputTokens` is null
 * (decision 0500).
 *
 * The budget covers the JSON answer (about [ANSWER_PER_CONTRACT] tokens per contract for up to three 300-character
 * quotes, a verdict and a note) plus room for reasoning, which reasoning models such as gpt-oss spend from the same
 * budget. It is a cap, not a target, but backends size the context window from it, so it is kept moderate; a
 * truncated reply is retried once with [forRetry].
 */
object OutputBudget {
    /** Fixed allowance for the JSON wrapper. */
    const val ANSWER_BASE: Int = 512

    /** Allowance per contract for quotes, verdict and note. */
    const val ANSWER_PER_CONTRACT: Int = 320

    /** The budget for a call verifying [contracts] contracts at [effort]. */
    fun forCall(contracts: Int, effort: ReasoningEffort?): Int =
        ANSWER_BASE + ANSWER_PER_CONTRACT * contracts + reasoningAllowance(contracts, effort)

    /** The budget for the one retry after a reply was cut off at [previous] tokens. */
    fun forRetry(previous: Int): Int = previous * 2

    /**
     * Room for reasoning. With no effort requested the backend's default applies (gpt-oss reasons at medium by
     * default), so it gets the MEDIUM allowance.
     */
    fun reasoningAllowance(contracts: Int, effort: ReasoningEffort?): Int = when (effort) {
        ReasoningEffort.LOW -> 1024 + 256 * contracts
        ReasoningEffort.MEDIUM, null -> 2048 + 512 * contracts
        ReasoningEffort.HIGH -> 4096 + 1024 * contracts
    }
}
