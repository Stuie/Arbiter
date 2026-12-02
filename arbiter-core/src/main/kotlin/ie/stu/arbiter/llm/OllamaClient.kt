package ie.stu.arbiter.llm

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.LlmAuthException
import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.LlmOutputTruncatedException
import ie.stu.arbiter.LlmResponseException
import ie.stu.arbiter.ModelNotFoundException
import ie.stu.arbiter.project.LlmConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * [LlmClient] for a local Ollama server, using `POST /api/chat` (plan §4 LLM, findings F01, F02, F12, F17, F18).
 *
 * Every chat request sends:
 * - the system and user messages, `stream: false`, and `keep_alive` ([keepAlive]);
 * - `options.num_ctx`, always: [LlmOptions.contextTokens] when set, otherwise sized from the [tokenEstimator]
 *   estimate plus the output budget (see [ContextSizing]; decision 0403);
 * - `options.num_predict`: [LlmOptions.maxOutputTokens], or [DEFAULT_MAX_OUTPUT_TOKENS]. It covers reasoning
 *   and answer together;
 * - `options.temperature` and `options.seed` when set (null = not sent);
 * - `format` = [LlmRequest.responseSchema] when given (Ollama enforces it as a grammar);
 * - `think` only when [LlmOptions.reasoning] is set and the model's `/api/show` capabilities include
 *   `thinking`: the level string for models that accept levels (gpt-oss), else `true`. Otherwise the effort is
 *   dropped with a note in [LlmResponse.warnings] (decision 0405).
 *
 * The model's `/api/show` details (context length, capabilities, think levels) are fetched once and cached for
 * the client's lifetime. Replies that stopped at the output limit (`done_reason: "length"`) throw
 * [LlmOutputTruncatedException]. A reply whose prompt count shows the prompt may have been cut adds a warning
 * (truncation guard, decision 0403).
 *
 * Errors: 404 → [ModelNotFoundException]; 401/403 → [LlmAuthException]; unreachable, timed out, or 5xx/429 after
 * [retryPolicy]'s attempts → [LlmConnectionException]; other statuses or undecodable bodies →
 * [LlmResponseException]. Safe for concurrent use.
 *
 * @param baseUrl Ollama base URL (trailing slashes are ignored).
 * @param model model name, e.g. `gpt-oss:20b`.
 * @param timeoutMillis whole-request timeout (`llm.timeout_seconds`).
 * @param engine HTTP engine; null uses CIO. Tests pass a Ktor `MockEngine`.
 * @param keepAlive how long Ollama keeps the model loaded after a request (`keep_alive`); null sends nothing,
 *   so the server's own setting applies.
 * @param tokenEstimator estimates prompt size for auto `num_ctx`.
 * @param retryPolicy retries for connection errors, 5xx and 429.
 * @param apiKey optional bearer token for an Ollama server behind an authenticating proxy or ollama.com; never
 *   logged.
 */
class OllamaClient(
    baseUrl: String = LlmConfig.DEFAULT_OLLAMA_BASE_URL,
    private val model: String = LlmConfig.DEFAULT_OLLAMA_MODEL,
    timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    engine: HttpClientEngine? = null,
    private val keepAlive: String? = DEFAULT_KEEP_ALIVE,
    private val tokenEstimator: TokenEstimator = ConservativeTokenEstimator,
    private val retryPolicy: RetryPolicy = RetryPolicy.DEFAULT,
    private val apiKey: String? = null,
) : LlmClient {

    private val baseUrl: String = baseUrl.trim().trimEnd('/')

    override val descriptor: LlmDescriptor = LlmDescriptor(backend = BACKEND, model = model, baseUrl = this.baseUrl)

    private val http = LlmHttp("Ollama", this.baseUrl, timeoutMillis, engine, retryPolicy)

    /** `/api/show` results per model; only successful lookups are cached. */
    private val modelInfoCache = ConcurrentHashMap<String, OllamaModelInfo>()

    /** Largest auto `num_ctx` sent so far; auto windows never shrink below it (avoids model reloads). */
    private val highWater = AtomicInteger(0)

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val maxOutput = request.options.maxOutputTokens
        require(maxOutput == null || maxOutput > 0) { "maxOutputTokens must be positive" }
        require(request.options.contextTokens == null || request.options.contextTokens > 0) { "contextTokens must be positive" }

        val warnings = mutableListOf<String>()
        val info = modelInfoForRequest(warnings)
        val estimatedPrompt = tokenEstimator.estimatePrompt(request)
        val outputBudget = maxOutput ?: DEFAULT_MAX_OUTPUT_TOKENS
        val numCtx = ContextSizing.plan(
            estimatedPromptTokens = estimatedPrompt,
            outputBudget = outputBudget,
            explicit = request.options.contextTokens,
            modelContextLength = info?.contextLength,
            highWater = highWater.get(),
            model = model,
        )
        if (request.options.contextTokens == null) highWater.accumulateAndGet(numCtx) { a, b -> maxOf(a, b) }
        val think = thinkParameter(request.options.reasoning, info, warnings)

        val body = buildJsonObject {
            put("model", model)
            put("messages", buildJsonArray {
                request.system?.let { add(message("system", it)) }
                add(message("user", request.user))
            })
            put("stream", false)
            request.responseSchema?.let { put("format", it) }
            think?.let { put("think", it) }
            keepAlive?.let { put("keep_alive", it) }
            put("options", buildJsonObject {
                put("num_ctx", numCtx)
                put("num_predict", outputBudget)
                request.options.temperature?.let { put("temperature", it) }
                request.options.seed?.let { put("seed", it) }
            })
        }

        val reply = http.execute {
            post("$baseUrl/api/chat") {
                authorize()
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }
        if (!reply.isSuccess) throw statusError(reply, "/api/chat")

        val parsed = try {
            LlmJson.decodeFromString(ChatResponse.serializer(), reply.body)
        } catch (e: Exception) {
            throw LlmResponseException("Could not decode Ollama's reply: ${e.message?.take(200)}", e)
        }
        parsed.error?.let { throw LlmResponseException("Ollama reported an error: ${it.take(300)}") }
        val content = parsed.message?.content.orEmpty()
        val thinking = parsed.message?.thinking?.takeIf { it.isNotEmpty() }

        if (parsed.doneReason == DONE_LENGTH) {
            throw LlmOutputTruncatedException(
                message = "The model used its whole output budget of $outputBudget tokens (reasoning included) " +
                    "before finishing its answer",
                partialText = content,
                outputTokens = parsed.evalCount,
                promptTokens = parsed.promptEvalCount,
            )
        }
        truncationWarning(parsed.promptEvalCount, numCtx, estimatedPrompt)?.let { warnings += it }

        return LlmResponse(
            text = content,
            promptTokens = parsed.promptEvalCount,
            outputTokens = parsed.evalCount,
            reasoning = thinking,
            finishReason = parsed.doneReason ?: LlmResponse.FINISH_STOP,
            warnings = warnings.toList(),
        )
    }

    override suspend fun health(): LlmHealth {
        try {
            val tags = http.execute(RetryPolicy.NONE) { get("$baseUrl/api/tags") { authorize() } }
            if (tags.status == HttpStatusCode.Unauthorized || tags.status == HttpStatusCode.Forbidden) {
                return LlmHealth(
                    reachable = true,
                    modelAvailable = false,
                    message = "Ollama at $baseUrl refused access (HTTP ${tags.status.value}). Check the API key variable named in llm.api_key_env.",
                )
            }
            if (!tags.isSuccess) {
                return LlmHealth(
                    reachable = false,
                    modelAvailable = false,
                    message = "Ollama at $baseUrl answered /api/tags with HTTP ${tags.status.value}: ${ErrorDetail.parse(tags.body).display(200)}",
                )
            }
            val installed = try {
                LlmJson.decodeFromString(TagsResponse.serializer(), tags.body).models.flatMap { listOfNotNull(it.name, it.model) }.distinct()
            } catch (e: Exception) {
                return LlmHealth(reachable = true, modelAvailable = false, message = "Ollama at $baseUrl sent an unexpected /api/tags reply")
            }
            if (installed.none { sameModel(it, model) }) {
                val known = if (installed.isEmpty()) "No models are installed." else "Installed: ${installed.take(8).joinToString(", ")}."
                return LlmHealth(
                    reachable = true,
                    modelAvailable = false,
                    message = "Model '$model' is not installed on Ollama at $baseUrl. Install it with `ollama pull $model`. $known",
                )
            }
            val info = try {
                modelInfo(RetryPolicy.NONE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ArbiterException) {
                return LlmHealth(
                    reachable = true,
                    modelAvailable = true,
                    message = "Model '$model' is installed, but its details could not be read: ${e.message}",
                )
            }
            if (info == null) {
                return LlmHealth(reachable = true, modelAvailable = true, message = "Model '$model' is installed, but Ollama did not describe it")
            }
            if (!info.canComplete) {
                return LlmHealth(
                    reachable = true,
                    modelAvailable = false,
                    modelContextLength = info.contextLength,
                    supportsReasoning = info.supportsThinking,
                    message = "Model '$model' cannot generate text (capabilities: ${info.capabilities?.sorted()?.joinToString(", ")})",
                )
            }
            return LlmHealth(
                reachable = true,
                modelAvailable = true,
                modelContextLength = info.contextLength,
                supportsReasoning = info.supportsThinking,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmConnectionException) {
            // The transport message already says "Cannot reach Ollama at <url>: <cause>"; add only the hint.
            val reason = e.message?.takeIf { it.isNotBlank() } ?: "Cannot reach Ollama at $baseUrl"
            return LlmHealth(
                reachable = false,
                modelAvailable = false,
                message = if (reason.startsWith("Cannot reach")) "${reason.trimEnd('.')}. Is it running (`ollama serve`)?" else reason,
            )
        } catch (e: ArbiterException) {
            return LlmHealth(reachable = true, modelAvailable = false, message = e.message)
        }
    }

    override suspend fun close() {
        http.close()
    }

    /**
     * The model's details for a chat request. A missing model throws [ModelNotFoundException]; an unreachable
     * server throws [LlmConnectionException]; any other `/api/show` problem lets the request go ahead without a
     * cap or reasoning, with a warning.
     */
    private suspend fun modelInfoForRequest(warnings: MutableList<String>): OllamaModelInfo? = try {
        modelInfo(retryPolicy)
    } catch (e: LlmResponseException) {
        warnings += "Could not read details of model '$model' from Ollama (${e.message}); the context window " +
            "was not capped at the model's limit and no reasoning setting was sent."
        null
    }

    /** `/api/show` for [model], cached after the first success. Null if the reply could not be decoded. */
    private suspend fun modelInfo(policy: RetryPolicy): OllamaModelInfo? {
        modelInfoCache[model]?.let { return it }
        val reply = http.execute(policy) {
            post("$baseUrl/api/show") {
                authorize()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("model", model) }.toString())
            }
        }
        if (!reply.isSuccess) throw statusError(reply, "/api/show")
        val json = try {
            LlmJson.parseToJsonElement(reply.body) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: throw LlmResponseException("Ollama sent an unreadable /api/show reply for model '$model'")
        val info = OllamaModelInfo.parse(json)
        modelInfoCache[model] = info
        return info
    }

    /** The `think` value to send, or null; explains in [warnings] when the requested effort cannot be applied. */
    private fun thinkParameter(effort: ReasoningEffort?, info: OllamaModelInfo?, warnings: MutableList<String>): JsonPrimitive? {
        if (effort == null) return null
        val level = effort.name.lowercase()
        if (info == null) return null // modelInfoForRequest already explained why
        when (info.supportsThinking) {
            null -> {
                warnings += "Ollama did not report whether model '$model' supports reasoning; reasoning effort '$level' was not sent."
                return null
            }
            false -> {
                warnings += "Model '$model' does not support reasoning; reasoning effort '$level' was ignored."
                return null
            }
            true -> Unit
        }
        val levels = info.thinkLevels
        return when {
            levels == null -> {
                warnings += "Ollama did not list the reasoning levels of model '$model'; reasoning was switched on without effort '$level'."
                JsonPrimitive(true)
            }
            levels.isEmpty() -> {
                warnings += "Model '$model' can only switch reasoning on or off; reasoning effort '$level' was sent as on."
                JsonPrimitive(true)
            }
            level in levels -> JsonPrimitive(level)
            else -> {
                val nearest = nearestLevel(effort, levels)
                warnings += "Model '$model' does not offer reasoning effort '$level'; '$nearest' was used."
                JsonPrimitive(nearest)
            }
        }
    }

    private fun nearestLevel(effort: ReasoningEffort, levels: List<String>): String {
        val known = levels.mapNotNull { name -> ReasoningEffort.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }
        if (known.isEmpty()) return levels.first()
        return known.minWith(compareBy<ReasoningEffort> { kotlin.math.abs(it.ordinal - effort.ordinal) }.thenByDescending { it.ordinal })
            .name.lowercase()
    }

    /** Maps a non-2xx reply to the exception for it. */
    private fun statusError(reply: HttpReply, endpoint: String): ArbiterException {
        val detail = ErrorDetail.parse(reply.body)
        val status = reply.status.value
        return when {
            status == 404 -> ModelNotFoundException(
                model = model,
                backend = BACKEND,
                message = "Model '$model' is not installed on Ollama at $baseUrl. Install it with `ollama pull $model`.",
            )
            status == 401 || status == 403 -> LlmAuthException(
                "Ollama at $baseUrl refused access (HTTP $status). Check the API key variable named in llm.api_key_env.",
            )
            status == 429 || status >= 500 -> LlmConnectionException(
                "Ollama at $baseUrl failed with HTTP $status on $endpoint: ${detail.display()}",
            )
            else -> LlmResponseException("Ollama rejected the request to $endpoint (HTTP $status): ${detail.display()}")
        }
    }

    private fun HttpRequestBuilder.authorize() {
        apiKey?.let { header(HttpHeaders.Authorization, "Bearer $it") }
    }

    private fun message(role: String, content: String) = buildJsonObject {
        put("role", role)
        put("content", content)
    }

    @Serializable
    internal data class ChatResponse(
        val message: ChatMessage? = null,
        @SerialName("done_reason") val doneReason: String? = null,
        @SerialName("prompt_eval_count") val promptEvalCount: Int? = null,
        @SerialName("prompt_eval_cached_count") val promptEvalCachedCount: Int? = null,
        @SerialName("eval_count") val evalCount: Int? = null,
        val error: String? = null,
    )

    @Serializable
    internal data class ChatMessage(val role: String? = null, val content: String? = null, val thinking: String? = null)

    @Serializable
    private data class TagsResponse(val models: List<TagModel> = emptyList())

    @Serializable
    private data class TagModel(val name: String? = null, val model: String? = null)

    companion object {
        /** Backend key in [LlmDescriptor.backend]. */
        const val BACKEND: String = "ollama"

        /** `num_predict` when [LlmOptions.maxOutputTokens] is null (decision 0403). */
        const val DEFAULT_MAX_OUTPUT_TOKENS: Int = 8192

        /** Default `keep_alive` (decision 0407). */
        const val DEFAULT_KEEP_ALIVE: String = "10m"

        /** Default whole-request timeout, matching `LlmConfig.timeoutSeconds`. */
        const val DEFAULT_TIMEOUT_MILLIS: Long = 300_000

        /** Tokens of headroom below `num_ctx` that the truncation guard treats as "the window was full". */
        const val TRUNCATION_MARGIN: Int = 64

        private const val DONE_LENGTH = "length"

        /**
         * The truncation guard (decision 0403). Ollama 0.35.1 does not reject a prompt longer than `num_ctx`: it
         * keeps `num_ctx / 2 + 2` tokens of it and answers normally. `prompt_eval_count` counts the whole prompt
         * as evaluated, including the part reused from the prompt cache, so a count at the top of the window, or
         * exactly at the half-window mark when more was expected, means the prompt was probably cut.
         *
         * @return a warning, or null when nothing looks wrong.
         */
        internal fun truncationWarning(promptEvalCount: Int?, numCtx: Int, estimatedPrompt: Int): String? {
            if (promptEvalCount == null) return null
            if (promptEvalCount >= numCtx - TRUNCATION_MARGIN) {
                return "The prompt used $promptEvalCount of the $numCtx-token context window, so Ollama may have cut " +
                    "part of it; results for this request may be unreliable."
            }
            val halfWindowMark = numCtx / 2 + 2
            if (kotlin.math.abs(promptEvalCount - halfWindowMark) <= 2 && estimatedPrompt > halfWindowMark + TRUNCATION_MARGIN) {
                return "Ollama evaluated $promptEvalCount prompt tokens, which matches how it cuts a prompt that is too " +
                    "long for a $numCtx-token window; results for this request may be unreliable."
            }
            return null
        }

        /** True when two Ollama model names refer to the same model (an untagged name means `:latest`). */
        internal fun sameModel(a: String, b: String): Boolean = withTag(a) == withTag(b)

        private fun withTag(name: String): String {
            val lower = name.trim().lowercase()
            val lastSegment = lower.substringAfterLast('/')
            return if (':' in lastSegment) lower else "$lower:latest"
        }
    }
}
