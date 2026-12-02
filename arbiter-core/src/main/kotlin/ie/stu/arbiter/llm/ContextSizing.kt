package ie.stu.arbiter.llm

import ie.stu.arbiter.ContextWindowExceededException

/**
 * Chooses the Ollama context window (`num_ctx`) for one request (plan F01, decision 0403). Pure logic.
 *
 * - **Explicit** (`LlmOptions.contextTokens` set): that size, capped at the model's context length. If the
 *   estimated prompt plus the output budget does not fit, [ContextWindowExceededException].
 * - **Auto**: the estimated prompt plus the output budget, rounded up to a multiple of [GRANULARITY], at least
 *   [FLOOR], and at most the model's context length. If the requirement exceeds the model's context length,
 *   [ContextWindowExceededException]. The window never shrinks below the client's high-water mark (the largest
 *   auto window it has used), because Ollama reloads the model whenever `num_ctx` changes (about 5 s for
 *   gpt-oss:20b, decision 0401).
 */
internal object ContextSizing {
    /** Auto windows are multiples of this many tokens. */
    const val GRANULARITY: Int = 1024

    /** The smallest auto window. */
    const val FLOOR: Int = 8192

    /**
     * @param estimatedPromptTokens conservative prompt estimate (see [TokenEstimator]).
     * @param outputBudget the `num_predict` that will be sent (reasoning plus answer).
     * @param explicit the requested window, or null for auto.
     * @param modelContextLength the model's maximum context from `/api/show`, or null when unknown (no cap).
     * @param highWater the largest auto window this client has used so far (0 if none).
     * @param model the model name, for messages.
     * @return the `num_ctx` to send.
     * @throws ContextWindowExceededException when the request cannot fit.
     */
    fun plan(
        estimatedPromptTokens: Int,
        outputBudget: Int,
        explicit: Int?,
        modelContextLength: Int?,
        highWater: Int,
        model: String,
    ): Int {
        val required = (estimatedPromptTokens.toLong() + outputBudget.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (explicit != null) {
            val window = if (modelContextLength != null) minOf(explicit, modelContextLength) else explicit
            if (required > window) {
                val limit = if (modelContextLength != null && modelContextLength < explicit) {
                    "the model '$model' holds at most $window tokens"
                } else {
                    "llm.context_tokens is set to $window"
                }
                throw ContextWindowExceededException(
                    requiredTokens = required,
                    availableTokens = window,
                    message = "The request needs about $required tokens (an estimated $estimatedPromptTokens-token prompt " +
                        "plus a $outputBudget-token output budget) but $limit. Raise llm.context_tokens or set it to " +
                        "auto, or verify a smaller part of the chapter.",
                )
            }
            return window
        }
        if (modelContextLength != null && required > modelContextLength) {
            throw ContextWindowExceededException(
                requiredTokens = required,
                availableTokens = modelContextLength,
                message = "The request needs about $required tokens (an estimated $estimatedPromptTokens-token prompt " +
                    "plus a $outputBudget-token output budget) but the model '$model' holds at most " +
                    "$modelContextLength tokens. Verify a smaller part of the chapter, use fewer contracts per batch, " +
                    "or use a model with a larger context window.",
            )
        }
        val rounded = roundUp(required.toLong(), GRANULARITY.toLong())
        var window = maxOf(FLOOR.toLong(), rounded, highWater.toLong())
        if (modelContextLength != null) window = minOf(window, modelContextLength.toLong())
        return window.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun roundUp(value: Long, step: Long): Long = ((value + step - 1) / step) * step
}
