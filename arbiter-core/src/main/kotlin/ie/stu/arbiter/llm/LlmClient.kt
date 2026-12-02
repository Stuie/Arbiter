package ie.stu.arbiter.llm

import kotlinx.serialization.json.JsonObject

/**
 * A chat-style LLM backend (Ollama, OpenAI-compatible servers, Anthropic).
 *
 * Implementations:
 * - are safe to call concurrently from multiple coroutines;
 * - suspend without blocking the caller's thread, and honour coroutine cancellation (a cancelled
 *   [complete] aborts the HTTP request);
 * - apply their own request timeout (`LlmConfig.timeoutSeconds`) and retries for transient failures;
 * - never print, and never log or put API keys in exception messages.
 *
 * Create clients with [LlmClients.create]. Errors are reported with the `ie.stu.arbiter` exception hierarchy:
 * - [ie.stu.arbiter.LlmConnectionException]: unreachable / timeout / persistent 5xx or 429 after retries;
 * - [ie.stu.arbiter.LlmAuthException]: missing key env var, 401/403;
 * - [ie.stu.arbiter.ModelNotFoundException]: the model does not exist on the backend;
 * - [ie.stu.arbiter.ContextWindowExceededException]: the request cannot fit in the model's context;
 * - [ie.stu.arbiter.LlmOutputTruncatedException]: the model hit the output-token limit;
 * - [ie.stu.arbiter.LlmResponseException]: any other unusable reply.
 */
interface LlmClient {
    /** Which backend and model this client talks to (copied into `RunStats` and cache fingerprints). */
    val descriptor: LlmDescriptor

    /**
     * Sends one request and returns the model's complete reply (no streaming).
     *
     * @throws ie.stu.arbiter.ArbiterException as described on [LlmClient].
     */
    suspend fun complete(request: LlmRequest): LlmResponse

    /**
     * Checks the backend without generating text. Never throws for backend problems: they are reported in
     * the returned [LlmHealth] (`reachable = false`, `message = …`).
     */
    suspend fun health(): LlmHealth

    /** Releases HTTP resources. The client must not be used afterwards. Idempotent. */
    suspend fun close()
}

/**
 * Identifies a backend and model.
 *
 * @property backend backend key: `ollama`, `openai-compatible`, `anthropic` (tests use `fake`).
 * @property model the resolved model name actually used (never null; defaults already applied).
 * @property baseUrl the base URL requests go to, or null when not applicable.
 */
data class LlmDescriptor(val backend: String, val model: String, val baseUrl: String?)

/**
 * One chat request: an optional system message and one user message.
 *
 * @property system instructions (role, rules); null to send no system message.
 * @property user the task, including the chapter text.
 * @property options sampling and budget options.
 * @property responseSchema a JSON Schema the reply must conform to (structured output, plan F18). Clients
 *   pass it to the backend's native mechanism (Ollama `format`, OpenAI `response_format` json_schema,
 *   Anthropic per the claude-api skill) and fall back to plain JSON mode where unsupported. The reply text is
 *   still returned unparsed in [LlmResponse.text]; the caller parses and validates it.
 */
data class LlmRequest(
    val system: String?,
    val user: String,
    val options: LlmOptions = LlmOptions(),
    val responseSchema: JsonObject? = null,
)

/**
 * Sampling and budget options. A null value means "do not send this parameter" (backend default applies).
 *
 * @property temperature sampling temperature; default 1.0, the value gpt-oss is meant to sample at (temperature 0
 *   makes its reasoning loop; decision 0909). With [seed], a run is still reproducible on one machine (plan F02).
 * @property seed sampling seed; default 42.
 * @property maxOutputTokens cap on generated tokens (including reasoning tokens where the backend counts them);
 *   null lets the client pick a safe default for the backend.
 * @property contextTokens context window to request; null = backend sizes the window itself (Ollama client:
 *   estimates prompt + output budget and always sends an explicit `num_ctx`, plan F01).
 * @property reasoning reasoning effort; null = send no reasoning parameter. Clients send it only to models that
 *   support it (plan F17) and otherwise ignore it, adding a note to [LlmResponse.warnings].
 */
data class LlmOptions(
    val temperature: Double? = 1.0,
    val seed: Int? = 42,
    val maxOutputTokens: Int? = null,
    val contextTokens: Int? = null,
    val reasoning: ReasoningEffort? = null,
)

/** Reasoning effort levels, mapped by each client to its backend's parameter (Ollama `think`, OpenAI `reasoning_effort`, Anthropic thinking budget). */
enum class ReasoningEffort { LOW, MEDIUM, HIGH }

/**
 * The model's reply.
 *
 * @property text the final answer text (reasoning/thinking excluded).
 * @property promptTokens prompt tokens the backend reported, if any.
 * @property outputTokens generated tokens the backend reported, if any.
 * @property reasoning the model's reasoning/thinking text, if the backend returned it (diagnostics only).
 * @property finishReason why generation stopped, normalized where possible: [FINISH_STOP] for a natural end;
 *   other backend values are passed through. (Output-limit stops throw
 *   [ie.stu.arbiter.LlmOutputTruncatedException] instead of returning.)
 * @property warnings non-fatal notes for the run report, e.g. "prompt may have been truncated" or
 *   "reasoning not supported by model X; ignored".
 */
data class LlmResponse(
    val text: String,
    val promptTokens: Int? = null,
    val outputTokens: Int? = null,
    val reasoning: String? = null,
    val finishReason: String? = null,
    val warnings: List<String> = emptyList(),
) {
    companion object {
        /** [finishReason] for a reply that ended naturally. */
        const val FINISH_STOP: String = "stop"
    }
}

/**
 * Result of [LlmClient.health].
 *
 * @property reachable the backend answered.
 * @property modelAvailable the configured model exists on the backend (false when not [reachable]).
 * @property modelContextLength the model's maximum context length in tokens, if known.
 * @property supportsReasoning whether the model accepts a reasoning/thinking parameter; null when unknown.
 * @property message a short explanation for the author when something is wrong (or extra detail), else null.
 */
data class LlmHealth(
    val reachable: Boolean,
    val modelAvailable: Boolean,
    val modelContextLength: Int? = null,
    val supportsReasoning: Boolean? = null,
    val message: String? = null,
) {
    /** True when the backend is reachable and the model is available. */
    val isReady: Boolean get() = reachable && modelAvailable
}
