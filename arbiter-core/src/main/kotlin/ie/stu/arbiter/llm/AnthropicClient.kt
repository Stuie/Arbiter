package ie.stu.arbiter.llm

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.ContextWindowExceededException
import ie.stu.arbiter.LlmAuthException
import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.LlmOutputTruncatedException
import ie.stu.arbiter.LlmResponseException
import ie.stu.arbiter.ModelNotFoundException
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * [LlmClient] for the Anthropic Messages API (`POST {baseUrl}/v1/messages`, API version [API_VERSION]),
 * written to the claude-api skill (plan F30, decision 0410). Raw HTTP over Ktor rather than the Java SDK so
 * that every backend shares one HTTP stack, timeout, retry policy and test harness (decision 0410).
 *
 * Requests carry:
 * - `model`, `max_tokens` ([LlmOptions.maxOutputTokens] or [DEFAULT_MAX_OUTPUT_TOKENS]; thinking counts toward
 *   it), the system prompt and one user message;
 * - the response schema as `output_config.format = {type: "json_schema", schema}`, adapted by
 *   [JsonSchemas.forAnthropic] (every object closed with `additionalProperties: false`, unsupported constraint
 *   keywords removed);
 * - when [LlmOptions.reasoning] is set: `thinking: {type: "adaptive"}` and `output_config.effort` (`low`,
 *   `medium`, `high`). When it is null neither is sent, so the model's default applies;
 * - for the models in [FALLBACK_MODELS]: `fallbacks: "default"` with the `anthropic-beta:
 *   server-side-fallback-2026-07-01` header, so a safety-classifier refusal is retried on a fallback model
 *   inside the same call. A reply served by another model adds a warning.
 *
 * Not sent: `temperature` and `seed`. API version 2026-10-21 rejects sampling parameters on every model and
 * the API has no seed, so [LlmOptions.temperature] and [LlmOptions.seed] are ignored.
 *
 * Errors: 401/402/403 → [LlmAuthException]; 404 → [ModelNotFoundException]; "prompt is too long" →
 * [ContextWindowExceededException]; unreachable or 429/5xx/529 after retries (honouring `retry-after` and
 * `x-should-retry`) → [LlmConnectionException]; `stop_reason: "max_tokens"` →
 * [LlmOutputTruncatedException]; `refusal` and other unusable replies → [LlmResponseException]. The key is sent
 * in `x-api-key` and never logged or put in a message.
 *
 * @param baseUrl API root, default [DEFAULT_BASE_URL]; a trailing `/v1` is accepted.
 * @param model model id, default [DEFAULT_MODEL].
 * @param apiKey the API key (from the environment variable named in `llm.api_key_env`).
 * @param apiKeyEnv the name of that variable, used only in error messages.
 * @param timeoutMillis whole-request timeout.
 * @param engine HTTP engine; null uses CIO.
 * @param retryPolicy retries for connection errors, 429 and 5xx.
 */
class AnthropicClient(
    baseUrl: String = DEFAULT_BASE_URL,
    private val model: String = DEFAULT_MODEL,
    private val apiKey: String,
    private val apiKeyEnv: String? = DEFAULT_API_KEY_ENV,
    timeoutMillis: Long = OllamaClient.DEFAULT_TIMEOUT_MILLIS,
    engine: HttpClientEngine? = null,
    retryPolicy: RetryPolicy = RetryPolicy.DEFAULT,
) : LlmClient {

    private val baseUrl: String = baseUrl.trim().trimEnd('/').removeSuffix("/v1")

    override val descriptor: LlmDescriptor = LlmDescriptor(backend = BACKEND, model = model, baseUrl = this.baseUrl)

    private val http = LlmHttp("The Anthropic API", this.baseUrl, timeoutMillis, engine, retryPolicy)

    private val useFallbacks: Boolean = model in FALLBACK_MODELS

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val maxOutput = request.options.maxOutputTokens
        require(maxOutput == null || maxOutput > 0) { "maxOutputTokens must be positive" }
        val maxTokens = maxOutput ?: DEFAULT_MAX_OUTPUT_TOKENS
        val reply = http.execute {
            post("$baseUrl/v1/messages") {
                authorize()
                if (useFallbacks) header("anthropic-beta", FALLBACK_BETA)
                contentType(ContentType.Application.Json)
                setBody(requestBody(request, maxTokens).toString())
            }
        }
        if (!reply.isSuccess) throw statusError(reply)
        return parseMessage(reply.body, maxTokens)
    }

    override suspend fun health(): LlmHealth {
        try {
            val reply = http.execute(RetryPolicy.NONE) { get("$baseUrl/v1/models/${model.encodeURLPathPart()}") { authorize() } }
            val status = reply.status.value
            return when {
                reply.isSuccess -> {
                    val json = try {
                        LlmJson.parseToJsonElement(reply.body) as? JsonObject
                    } catch (e: Exception) {
                        null
                    }
                    val thinking = (json?.get("capabilities") as? JsonObject)?.get("thinking") as? JsonObject
                    LlmHealth(
                        reachable = true,
                        modelAvailable = true,
                        modelContextLength = (json?.get("max_input_tokens") as? JsonPrimitive)?.intOrNull,
                        supportsReasoning = (thinking?.get("supported") as? JsonPrimitive)?.booleanOrNull,
                    )
                }
                status == 401 || status == 402 || status == 403 ->
                    LlmHealth(reachable = true, modelAvailable = false, message = authMessage(status, ErrorDetail.parse(reply.body)))
                status == 404 -> LlmHealth(
                    reachable = true,
                    modelAvailable = false,
                    message = "Model '$model' is not available to this API key. Check llm.model (for example $DEFAULT_MODEL).",
                )
                else -> LlmHealth(
                    reachable = status < 500,
                    modelAvailable = false,
                    message = "The Anthropic API answered HTTP $status: ${ErrorDetail.parse(reply.body).display(200)}",
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmConnectionException) {
            return LlmHealth(reachable = false, modelAvailable = false, message = e.message)
        } catch (e: ArbiterException) {
            return LlmHealth(reachable = true, modelAvailable = false, message = e.message)
        }
    }

    override suspend fun close() {
        http.close()
    }

    internal fun requestBody(request: LlmRequest, maxTokens: Int): JsonObject = buildJsonObject {
        put("model", model)
        put("max_tokens", maxTokens)
        request.system?.let { put("system", it) }
        put("messages", buildJsonArray {
            add(buildJsonObject {
                put("role", "user")
                put("content", request.user)
            })
        })
        val effort = request.options.reasoning?.name?.lowercase()
        val schema = request.responseSchema
        if (schema != null || effort != null) {
            put("output_config", buildJsonObject {
                schema?.let {
                    put("format", buildJsonObject {
                        put("type", "json_schema")
                        put("schema", JsonSchemas.forAnthropic(it))
                    })
                }
                effort?.let { put("effort", it) }
            })
        }
        if (effort != null) put("thinking", buildJsonObject { put("type", "adaptive") })
        if (useFallbacks) put("fallbacks", "default")
    }

    private fun parseMessage(body: String, maxTokens: Int): LlmResponse {
        val root = try {
            LlmJson.parseToJsonElement(body) as JsonObject
        } catch (e: Exception) {
            throw LlmResponseException("Could not decode the Anthropic API reply: ${e.message?.take(200)}", e)
        }
        val blocks = (root["content"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val text = blocks.filter { it.string("type") == "text" }.joinToString("") { it.string("text").orEmpty() }
        val thinking = blocks.filter { it.string("type") == "thinking" }
            .mapNotNull { it.string("thinking")?.takeIf { t -> t.isNotEmpty() } }
            .joinToString("\n\n").takeIf { it.isNotEmpty() }
        val usage = root["usage"] as? JsonObject
        val promptTokens = listOf("input_tokens", "cache_creation_input_tokens", "cache_read_input_tokens")
            .mapNotNull { (usage?.get(it) as? JsonPrimitive)?.intOrNull }
            .takeIf { it.isNotEmpty() }?.sum()
        val outputTokens = (usage?.get("output_tokens") as? JsonPrimitive)?.intOrNull

        val warnings = mutableListOf<String>()
        val servedBy = root.string("model")
        val fallbacks = blocks.filter { it.string("type") == "fallback" }
        if (fallbacks.isNotEmpty() || (servedBy != null && servedBy != model && !servedBy.startsWith("$model-"))) {
            warnings += "Model '$model' declined this request; it was answered by '${servedBy ?: "a fallback model"}' instead."
        }

        when (val stop = root.string("stop_reason")) {
            "max_tokens" -> throw LlmOutputTruncatedException(
                message = "The model used its whole output budget of $maxTokens tokens (thinking included) before finishing its answer",
                partialText = text,
                outputTokens = outputTokens,
                promptTokens = promptTokens,
            )
            "model_context_window_exceeded" -> throw LlmOutputTruncatedException(
                message = "The model filled its context window before finishing its answer",
                partialText = text,
                outputTokens = outputTokens,
                promptTokens = promptTokens,
            )
            "refusal" -> {
                val details = root["stop_details"] as? JsonObject
                val category = details?.string("category")
                val explanation = details?.string("explanation")
                throw LlmResponseException(
                    "Claude declined to answer" + (category?.let { " (category: $it)" } ?: "") +
                        (explanation?.let { ": ${it.take(300)}" } ?: ""),
                )
            }
            else -> return LlmResponse(
                text = text,
                promptTokens = promptTokens,
                outputTokens = outputTokens,
                reasoning = thinking,
                finishReason = if (stop == null || stop == "end_turn") LlmResponse.FINISH_STOP else stop,
                warnings = warnings.toList(),
            )
        }
    }

    private fun statusError(reply: HttpReply): ArbiterException {
        val status = reply.status.value
        val detail = ErrorDetail.parse(reply.body)
        val text = detail.message.orEmpty()
        return when {
            status == 401 || status == 402 || status == 403 -> LlmAuthException(authMessage(status, detail))
            status == 404 && (detail.type == "not_found_error" || text.startsWith("model")) -> ModelNotFoundException(
                model = model,
                backend = BACKEND,
                message = "Model '$model' is not available to this API key: ${detail.display(200)}",
            )
            status == 404 -> LlmConnectionException("The Anthropic API at $baseUrl has no /v1/messages endpoint (HTTP 404). Check llm.base_url.")
            status == 400 && text.contains("prompt is too long", ignoreCase = true) -> {
                val match = PROMPT_TOO_LONG.find(text)
                ContextWindowExceededException(
                    requiredTokens = match?.groupValues?.get(1)?.toIntOrNull() ?: 0,
                    availableTokens = match?.groupValues?.get(2)?.toIntOrNull() ?: 0,
                    message = "The request does not fit in the context window of '$model': ${detail.display(200)}",
                )
            }
            status == 429 || status >= 500 -> LlmConnectionException("The Anthropic API failed with HTTP $status: ${detail.display(200)}")
            else -> LlmResponseException("The Anthropic API rejected the request (HTTP $status): ${detail.display()}")
        }
    }

    private fun authMessage(status: Int, detail: ErrorDetail): String = when (status) {
        402 -> "The Anthropic API reports a billing problem for this API key (HTTP 402): ${detail.display(200)}"
        403 -> "The Anthropic API refused this request for this API key (HTTP 403): ${detail.display(200)}"
        else -> "The Anthropic API rejected the API key (HTTP 401)" + (apiKeyEnv?.let { "; check the key in the environment variable $it" } ?: "") + "."
    }

    private fun HttpRequestBuilder.authorize() {
        header("x-api-key", apiKey)
        header("anthropic-version", API_VERSION)
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    companion object {
        /** Backend key in [LlmDescriptor.backend]. */
        const val BACKEND: String = "anthropic"

        /** Default API root. */
        const val DEFAULT_BASE_URL: String = "https://api.anthropic.com"

        /** Default model (decision 0410). */
        const val DEFAULT_MODEL: String = "claude-opus-5-5"

        /** Default API-key variable, used only for [DEFAULT_BASE_URL]'s host (decision 0409). */
        const val DEFAULT_API_KEY_ENV: String = "ANTHROPIC_API_KEY"

        /** The `anthropic-version` header sent with every request. */
        const val API_VERSION: String = "2026-10-21"

        /** `max_tokens` when [LlmOptions.maxOutputTokens] is null (the skill's non-streaming default). */
        const val DEFAULT_MAX_OUTPUT_TOKENS: Int = 16_000

        /** Beta header that enables `fallbacks: "default"`. */
        const val FALLBACK_BETA: String = "server-side-fallback-2026-07-01"

        /** Models that take server-side refusal fallbacks. */
        val FALLBACK_MODELS: Set<String> = setOf("claude-fable-5-2", "claude-fable-5-1", "claude-opus-5-5", "claude-opus-5", "claude-sonnet-5-5")

        internal const val ANTHROPIC_HOST = "api.anthropic.com"

        private val PROMPT_TOO_LONG = Regex("(\\d+)\\s*tokens\\s*>\\s*(\\d+)")
    }
}
