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
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * [LlmClient] for any server that speaks the OpenAI Chat Completions API (`POST {baseUrl}/chat/completions`):
 * OpenAI, OpenRouter, LM Studio, llama.cpp server, vLLM (plan F30).
 *
 * Requests carry the system and user messages, `temperature` and `seed` when set, an output limit, the
 * response schema as `response_format: {type: "json_schema", …}` (strict when the schema meets OpenAI's strict
 * rules), and `reasoning_effort` when [LlmOptions.reasoning] is set.
 *
 * Servers differ in which parameters they accept, so when a server rejects one with HTTP 400 the client adapts
 * and retries (decision 0408): it drops `temperature`, `seed` or `reasoning_effort`, switches between
 * `max_completion_tokens` and `max_tokens`, or falls back from `json_schema` to `json_object` to no
 * `response_format`. Each adaptation adds a note to [LlmResponse.warnings] and, once the adapted request
 * succeeds, is remembered for later requests. A 400 that rejects the token limit's *value* ("too large", "at
 * most N") is not taken as the field being unsupported (decision 0906).
 *
 * Errors: 401/403 → [LlmAuthException]; unknown model → [ModelNotFoundException]; a context-length error →
 * [ContextWindowExceededException]; unreachable or 5xx/429 after retries → [LlmConnectionException];
 * `finish_reason: "length"` → [LlmOutputTruncatedException]; refusals and other unusable replies →
 * [LlmResponseException]. The API key is sent as a bearer token and never logged or put in a message.
 *
 * @param baseUrl the API base including its version path, e.g. `https://api.openai.com/v1`,
 *   `http://localhost:1234/v1`.
 * @param model the model id; required.
 * @param apiKey the bearer token, or null to send none (local servers).
 * @param apiKeyEnv the name of the variable the key came from, used only in error messages.
 * @param timeoutMillis whole-request timeout.
 * @param engine HTTP engine; null uses CIO.
 * @param retryPolicy retries for connection errors, 5xx and 429.
 */
class OpenAiCompatibleClient(
    baseUrl: String = DEFAULT_BASE_URL,
    private val model: String,
    private val apiKey: String? = null,
    private val apiKeyEnv: String? = null,
    timeoutMillis: Long = OllamaClient.DEFAULT_TIMEOUT_MILLIS,
    engine: HttpClientEngine? = null,
    retryPolicy: RetryPolicy = RetryPolicy.DEFAULT,
) : LlmClient {

    private val baseUrl: String = baseUrl.trim().trimEnd('/')

    override val descriptor: LlmDescriptor = LlmDescriptor(backend = BACKEND, model = model, baseUrl = this.baseUrl)

    private val http = LlmHttp("The server", this.baseUrl, timeoutMillis, engine, retryPolicy)

    private val isOpenAi: Boolean = hostOf(this.baseUrl) == OPENAI_HOST

    /** What this server has been found to accept; starts optimistic and only ever narrows. */
    @Volatile
    private var compat = Compat(tokenLimitField = if (isOpenAi) FIELD_MAX_COMPLETION_TOKENS else FIELD_MAX_TOKENS)

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val maxOutput = request.options.maxOutputTokens
        require(maxOutput == null || maxOutput > 0) { "maxOutputTokens must be positive" }
        val warnings = mutableListOf<String>()
        var current = compat
        repeat(MAX_ADAPTATIONS + 1) {
            val reply = http.execute {
                post("$baseUrl/chat/completions") {
                    authorize()
                    contentType(ContentType.Application.Json)
                    setBody(requestBody(request, current).toString())
                }
            }
            if (reply.status.value == 400) {
                val adapted = adapt(current, request, ErrorDetail.parse(reply.body), warnings)
                if (adapted != null) {
                    current = adapted
                    return@repeat
                }
            }
            if (!reply.isSuccess) throw statusError(reply, request)
            // Remember what this server accepts only once a request in that dialect has worked.
            compat = current
            return parseCompletion(reply.body, warnings)
        }
        throw LlmResponseException("The server at $baseUrl kept rejecting the request after adjusting its parameters")
    }

    override suspend fun health(): LlmHealth {
        try {
            val reply = http.execute(RetryPolicy.NONE) { get("$baseUrl/models") { authorize() } }
            val status = reply.status.value
            if (status == 401 || status == 403) {
                return LlmHealth(reachable = true, modelAvailable = false, message = authMessage(status))
            }
            if (!reply.isSuccess) {
                return LlmHealth(
                    reachable = status in 400..499,
                    modelAvailable = false,
                    message = "The server at $baseUrl answered /models with HTTP $status: ${ErrorDetail.parse(reply.body).display(200)}",
                )
            }
            val entries = try {
                ((LlmJson.parseToJsonElement(reply.body) as JsonObject)["data"] as JsonArray).mapNotNull { it as? JsonObject }
            } catch (e: Exception) {
                return LlmHealth(reachable = true, modelAvailable = false, message = "The server at $baseUrl sent an unexpected /models reply")
            }
            val ids = entries.mapNotNull { (it["id"] as? JsonPrimitive)?.contentOrNull }
            val entry = entries.firstOrNull { (it["id"] as? JsonPrimitive)?.contentOrNull == model }
                ?: return LlmHealth(
                    reachable = true,
                    modelAvailable = false,
                    message = "Model '$model' is not offered by the server at $baseUrl." +
                        if (ids.isEmpty()) "" else " Available: ${ids.take(8).joinToString(", ")}${if (ids.size > 8) ", …" else ""}.",
                )
            return LlmHealth(reachable = true, modelAvailable = true, modelContextLength = contextLength(entry))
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

    internal fun requestBody(request: LlmRequest, c: Compat): JsonObject = buildJsonObject {
        put("model", model)
        put("messages", buildJsonArray {
            request.system?.let { add(message("system", it)) }
            add(message("user", request.user))
        })
        put("stream", false)
        if (c.sendTemperature) request.options.temperature?.let { put("temperature", it) }
        if (c.sendSeed) request.options.seed?.let { put("seed", it) }
        request.options.maxOutputTokens?.let { put(c.tokenLimitField, it) }
        if (c.sendReasoning) request.options.reasoning?.let { put("reasoning_effort", it.name.lowercase()) }
        val schema = request.responseSchema
        if (schema != null) {
            when (c.responseFormat) {
                ResponseFormatMode.JSON_SCHEMA -> put("response_format", buildJsonObject {
                    put("type", "json_schema")
                    put("json_schema", buildJsonObject {
                        put("name", SCHEMA_NAME)
                        put("schema", schema)
                        put("strict", JsonSchemas.isOpenAiStrictCompatible(schema))
                    })
                })
                ResponseFormatMode.JSON_OBJECT -> put("response_format", buildJsonObject { put("type", "json_object") })
                ResponseFormatMode.NONE -> Unit
            }
        }
    }

    /** A narrower [Compat] after the server rejected a parameter we sent, or null if the 400 was about something else. */
    private fun adapt(c: Compat, request: LlmRequest, error: ErrorDetail, warnings: MutableList<String>): Compat? {
        val param = error.param?.lowercase()
        val text = (error.message ?: "").lowercase()
        fun mentions(name: String): Boolean {
            if (param != null) return param == name || param.startsWith("$name.") || param.startsWith("$name[")
            return text.contains(name) && REJECTION_WORDS.any { text.contains(it) }
        }

        if (c.sendTemperature && request.options.temperature != null && mentions("temperature")) {
            warnings += "The model does not accept temperature ${request.options.temperature}; its default was used."
            return c.copy(sendTemperature = false)
        }
        if (c.sendSeed && request.options.seed != null && mentions("seed")) {
            warnings += "The server does not accept a sampling seed; none was sent."
            return c.copy(sendSeed = false)
        }
        if (c.sendReasoning && request.options.reasoning != null && mentions("reasoning_effort")) {
            warnings += "The model does not accept reasoning effort; " +
                "'${request.options.reasoning.name.lowercase()}' was ignored."
            return c.copy(sendReasoning = false)
        }
        if (request.options.maxOutputTokens != null && mentions(c.tokenLimitField) && VALUE_WORDS.none { text.contains(it) }) {
            val other = if (c.tokenLimitField == FIELD_MAX_TOKENS) FIELD_MAX_COMPLETION_TOKENS else FIELD_MAX_TOKENS
            if (!c.triedOtherTokenField) return c.copy(tokenLimitField = other, triedOtherTokenField = true)
        }
        if (request.responseSchema != null && c.responseFormat != ResponseFormatMode.NONE &&
            (mentions("response_format") || mentions("json_schema") || mentions("json_object"))
        ) {
            return if (c.responseFormat == ResponseFormatMode.JSON_SCHEMA) {
                warnings += "The server does not support JSON Schema output; plain JSON mode was used instead."
                c.copy(responseFormat = ResponseFormatMode.JSON_OBJECT)
            } else {
                warnings += "The server does not support a JSON output mode; the reply format was not enforced."
                c.copy(responseFormat = ResponseFormatMode.NONE)
            }
        }
        return null
    }

    private fun parseCompletion(body: String, warnings: List<String>): LlmResponse {
        val root = try {
            LlmJson.parseToJsonElement(body) as JsonObject
        } catch (e: Exception) {
            throw LlmResponseException("Could not decode the reply from $baseUrl: ${e.message?.take(200)}", e)
        }
        val choice = ((root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)
            ?: throw LlmResponseException("The reply from $baseUrl contained no choices")
        val message = choice["message"] as? JsonObject
        val content = textOf(message?.get("content"))
        val reasoning = (message?.get("reasoning_content") as? JsonPrimitive)?.contentOrNull
            ?: (message?.get("reasoning") as? JsonPrimitive)?.contentOrNull
        val refusal = (message?.get("refusal") as? JsonPrimitive)?.contentOrNull
        val finish = (choice["finish_reason"] as? JsonPrimitive)?.contentOrNull
        val usage = root["usage"] as? JsonObject
        val promptTokens = (usage?.get("prompt_tokens") as? JsonPrimitive)?.intOrNull
        val outputTokens = (usage?.get("completion_tokens") as? JsonPrimitive)?.intOrNull

        if (!refusal.isNullOrBlank()) throw LlmResponseException("The model declined to answer: ${refusal.take(300)}")
        when (finish) {
            "length" -> throw LlmOutputTruncatedException(
                message = "The model reached its output limit before finishing its answer",
                partialText = content,
                outputTokens = outputTokens,
                promptTokens = promptTokens,
            )
            "content_filter" -> throw LlmResponseException("The server's content filter stopped the reply")
        }
        return LlmResponse(
            text = content,
            promptTokens = promptTokens,
            outputTokens = outputTokens,
            reasoning = reasoning?.takeIf { it.isNotEmpty() },
            finishReason = finish ?: LlmResponse.FINISH_STOP,
            warnings = warnings.toList(),
        )
    }

    private fun statusError(reply: HttpReply, request: LlmRequest): ArbiterException {
        val status = reply.status.value
        val detail = ErrorDetail.parse(reply.body)
        val text = (detail.message ?: "").lowercase()
        return when {
            status == 401 || status == 403 -> LlmAuthException(authMessage(status))
            status == 404 && (detail.code == "model_not_found" || text.contains("model")) -> ModelNotFoundException(
                model = model,
                backend = BACKEND,
                message = "Model '$model' is not available on the server at $baseUrl: ${detail.display(200)}",
            )
            status == 404 -> LlmConnectionException(
                "The server at $baseUrl has no /chat/completions endpoint (HTTP 404). Check llm.base_url; it usually ends in /v1.",
            )
            status == 429 && detail.code == "insufficient_quota" -> LlmConnectionException(
                "The server at $baseUrl reports the account's quota is used up: ${detail.display(200)}",
            )
            status == 429 || status >= 500 -> LlmConnectionException(
                "The server at $baseUrl failed with HTTP $status: ${detail.display(200)}",
            )
            status == 400 && isContextError(detail, text) -> contextExceeded(detail, request)
            else -> LlmResponseException("The server at $baseUrl rejected the request (HTTP $status): ${detail.display()}")
        }
    }

    private fun isContextError(detail: ErrorDetail, lowerMessage: String): Boolean =
        detail.code == "context_length_exceeded" ||
            detail.type?.contains("context", ignoreCase = true) == true ||
            listOf("context length", "context window", "context size").any { lowerMessage.contains(it) }

    private fun contextExceeded(detail: ErrorDetail, request: LlmRequest): ContextWindowExceededException {
        val numbers = Regex("\\d[\\d,]*").findAll(detail.message.orEmpty())
            .mapNotNull { it.value.replace(",", "").toIntOrNull() }.toList()
        val available = numbers.firstOrNull()
        val required = numbers.drop(1).firstOrNull { available == null || it > available }
            ?: ConservativeTokenEstimator.estimatePrompt(request) + (request.options.maxOutputTokens ?: 0)
        return ContextWindowExceededException(
            requiredTokens = required,
            availableTokens = available ?: 0,
            message = "The request does not fit in the context window of '$model': ${detail.display(200)}",
        )
    }

    private fun authMessage(status: Int): String {
        val source = when {
            apiKey == null -> "no API key was sent; set llm.api_key_env to the name of the variable holding the key"
            apiKeyEnv != null -> "check the key in the environment variable $apiKeyEnv"
            else -> "check the API key"
        }
        return "The server at $baseUrl rejected the request (HTTP $status): $source."
    }

    private fun HttpRequestBuilder.authorize() {
        apiKey?.let { header(HttpHeaders.Authorization, "Bearer $it") }
    }

    private fun message(role: String, content: String) = buildJsonObject {
        put("role", role)
        put("content", content)
    }

    /** Message content as text: a plain string, or the text parts of a content array. */
    private fun textOf(element: JsonElement?): String = when (element) {
        is JsonPrimitive -> element.contentOrNull.orEmpty()
        is JsonArray -> element.joinToString("") { part ->
            ((part as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull.orEmpty()
        }
        else -> ""
    }

    private fun contextLength(entry: JsonObject): Int? = CONTEXT_FIELDS.firstNotNullOfOrNull { field ->
        val value = entry[field] as? JsonPrimitive
        (value?.intOrNull ?: value?.longOrNull?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt())?.takeIf { it > 0 }
    }

    /** Server dialect learned from 400 replies. */
    internal data class Compat(
        val sendTemperature: Boolean = true,
        val sendSeed: Boolean = true,
        val sendReasoning: Boolean = true,
        val tokenLimitField: String,
        val triedOtherTokenField: Boolean = false,
        val responseFormat: ResponseFormatMode = ResponseFormatMode.JSON_SCHEMA,
    )

    internal enum class ResponseFormatMode { JSON_SCHEMA, JSON_OBJECT, NONE }

    companion object {
        /** Backend key in [LlmDescriptor.backend]. */
        const val BACKEND: String = "openai-compatible"

        /** Default base URL: OpenAI's API. */
        const val DEFAULT_BASE_URL: String = "https://api.openai.com/v1"

        /** Default API-key variable, used only for [DEFAULT_BASE_URL]'s host (decision 0409). */
        const val DEFAULT_API_KEY_ENV: String = "OPENAI_API_KEY"

        internal const val OPENAI_HOST = "api.openai.com"
        internal const val FIELD_MAX_TOKENS = "max_tokens"
        internal const val FIELD_MAX_COMPLETION_TOKENS = "max_completion_tokens"
        private const val SCHEMA_NAME = "arbiter_response"
        private const val MAX_ADAPTATIONS = 6

        /** Words that mark a 400 message (without a `param` field) as rejecting a named parameter. */
        private val REJECTION_WORDS = listOf(
            "unsupported", "not supported", "does not support", "unrecognized", "unknown", "not allowed",
            "not permitted", "extra inputs", "invalid", "must be",
        )

        /**
         * Words that mark a 400 about the token limit as rejecting its value (too large for the model), not the
         * field itself; switching fields would not help then.
         */
        private val VALUE_WORDS = listOf(
            "too large", "too small", "too high", "at most", "at least", "range", "less than", "greater than",
            "maximum", "minimum", "exceed",
        )

        /** Context-length fields servers put on `/models` entries (OpenRouter, vLLM, LM Studio and others). */
        private val CONTEXT_FIELDS = listOf("context_length", "max_model_len", "max_context_length", "context_window")
    }
}
