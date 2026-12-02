package ie.stu.arbiter.llm

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.LlmOutputTruncatedException
import ie.stu.arbiter.LlmResponseException
import ie.stu.arbiter.ModelNotFoundException
import ie.stu.arbiter.project.LlmConfig
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Phase 1 stand-in Ollama client (replaced by the LLM workstream's `/api/chat` client).
 *
 * Adapts the v1 `/api/generate` client to [LlmClient]: sends `system`, `prompt`, `format` (the response schema)
 * and `options` (`temperature`, `seed`, `num_predict`, and `num_ctx` only when [LlmOptions.contextTokens] is
 * set). Ignores [LlmOptions.reasoning]. Does not size `num_ctx` automatically (finding F01 is the LLM
 * workstream's). No retries.
 *
 * @param baseUrl Ollama base URL.
 * @param model model name.
 * @param timeoutMillis per-request timeout.
 * @param engine HTTP engine; null uses CIO. Tests pass a Ktor `MockEngine`.
 */
class OllamaClient(
    private val baseUrl: String = LlmConfig.DEFAULT_OLLAMA_BASE_URL,
    private val model: String = LlmConfig.DEFAULT_OLLAMA_MODEL,
    private val timeoutMillis: Long = 300_000,
    engine: HttpClientEngine? = null,
) : LlmClient {

    override val descriptor: LlmDescriptor = LlmDescriptor(backend = "ollama", model = model, baseUrl = baseUrl)

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val client: HttpClient =
        if (engine != null) HttpClient(engine) { configure() } else HttpClient(CIO) { configure() }

    private fun HttpClientConfig<*>.configure() {
        install(HttpTimeout) {
            requestTimeoutMillis = timeoutMillis
        }
    }

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val body = buildJsonObject {
            put("model", model)
            put("prompt", request.user)
            request.system?.let { put("system", it) }
            put("stream", false)
            request.responseSchema?.let { put("format", it) }
            put("options", buildJsonObject {
                request.options.temperature?.let { put("temperature", it) }
                request.options.seed?.let { put("seed", it) }
                request.options.maxOutputTokens?.let { put("num_predict", it) }
                request.options.contextTokens?.let { put("num_ctx", it) }
            })
        }
        val (status, text) = send {
            client.post("$baseUrl/api/generate") {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }
        when {
            status == HttpStatusCode.NotFound -> throw ModelNotFoundException(model, "ollama")
            status.value >= 500 -> throw LlmConnectionException("Ollama returned status $status")
            status != HttpStatusCode.OK -> throw LlmResponseException("Ollama returned status $status: ${text.take(200)}")
        }
        val parsed = try {
            json.decodeFromString(GenerateResponse.serializer(), text)
        } catch (e: Exception) {
            throw LlmResponseException("Could not decode the Ollama reply: ${e.message}", e)
        }
        if (parsed.doneReason == "length") {
            throw LlmOutputTruncatedException(partialText = parsed.response, outputTokens = parsed.evalCount)
        }
        return LlmResponse(
            text = parsed.response,
            promptTokens = parsed.promptEvalCount,
            outputTokens = parsed.evalCount,
            reasoning = parsed.thinking,
            finishReason = parsed.doneReason,
        )
    }

    override suspend fun health(): LlmHealth {
        val (status, text) = try {
            send { client.get("$baseUrl/api/tags") }
        } catch (e: LlmConnectionException) {
            return LlmHealth(reachable = false, modelAvailable = false, message = "Cannot reach Ollama at $baseUrl")
        }
        if (status != HttpStatusCode.OK) {
            return LlmHealth(reachable = false, modelAvailable = false, message = "Ollama at $baseUrl returned $status")
        }
        val names = try {
            json.decodeFromString(TagsResponse.serializer(), text).models.flatMap { listOfNotNull(it.name, it.model) }
        } catch (e: Exception) {
            return LlmHealth(reachable = true, modelAvailable = false, message = "Unexpected /api/tags reply from Ollama")
        }
        val wanted = if (':' in model) setOf(model) else setOf(model, "$model:latest")
        val available = names.any { it in wanted }
        return LlmHealth(
            reachable = true,
            modelAvailable = available,
            message = if (available) null else "Model '$model' is not available on Ollama at $baseUrl",
        )
    }

    override suspend fun close() {
        client.close()
    }

    /** Runs an HTTP call; maps transport failures to [LlmConnectionException], keeping cancellation intact. */
    private suspend fun send(call: suspend () -> HttpResponse): Pair<HttpStatusCode, String> {
        return try {
            val response = call()
            response.status to response.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ArbiterException) {
            throw e
        } catch (e: Exception) {
            throw LlmConnectionException("Failed to communicate with Ollama at $baseUrl: ${e.message ?: e::class.simpleName}", e)
        }
    }

    @Serializable
    private data class GenerateResponse(
        val response: String = "",
        val thinking: String? = null,
        @SerialName("done_reason") val doneReason: String? = null,
        @SerialName("prompt_eval_count") val promptEvalCount: Int? = null,
        @SerialName("eval_count") val evalCount: Int? = null,
    )

    @Serializable
    private data class TagsResponse(val models: List<TagModel> = emptyList())

    @Serializable
    private data class TagModel(val name: String? = null, val model: String? = null)
}
