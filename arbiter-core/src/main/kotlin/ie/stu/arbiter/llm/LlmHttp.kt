package ie.stu.arbiter.llm

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.LlmConnectionException
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI

/** One HTTP exchange: final status, body text and headers. */
internal class HttpReply(val status: HttpStatusCode, val body: String, val headers: Headers) {
    val isSuccess: Boolean get() = status.value in 200..299
}

/**
 * The error a backend put in a non-2xx body, in whichever of the common shapes it used:
 * Ollama `{"error": "text"}`, OpenAI / Anthropic `{"error": {"message", "type", "code", "param"}}`.
 */
internal data class ErrorDetail(val message: String?, val type: String? = null, val code: String? = null, val param: String? = null) {
    /** The message, or a short placeholder, trimmed for display. */
    fun display(limit: Int = 300): String = (message?.takeIf { it.isNotBlank() } ?: "no details").trim().take(limit)

    companion object {
        fun parse(body: String): ErrorDetail {
            val root = try {
                LlmJson.parseToJsonElement(body) as? JsonObject
            } catch (e: Exception) {
                null
            } ?: return ErrorDetail(body.trim().take(300).ifEmpty { null })
            return when (val error = root["error"]) {
                is JsonPrimitive -> ErrorDetail(error.contentOrNull)
                is JsonObject -> ErrorDetail(
                    message = (error["message"] as? JsonPrimitive)?.contentOrNull,
                    type = (error["type"] as? JsonPrimitive)?.contentOrNull,
                    code = (error["code"] as? JsonPrimitive)?.contentOrNull,
                    param = (error["param"] as? JsonPrimitive)?.contentOrNull,
                )
                else -> ErrorDetail((root["message"] as? JsonPrimitive)?.contentOrNull ?: body.trim().take(300).ifEmpty { null })
            }
        }
    }
}

/** The lenient JSON reader/writer every client uses for wire formats. */
internal val LlmJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
}

/**
 * Shared HTTP plumbing for the LLM clients: client construction with the configured timeout, retries with
 * backoff, and mapping transport failures to [LlmConnectionException].
 *
 * @param backendName how messages name the server, e.g. "Ollama".
 * @param baseUrl the configured base URL, for messages.
 * @param timeoutMillis the whole-request timeout (`llm.timeout_seconds`).
 * @param engine the HTTP engine; null uses CIO. Tests pass a Ktor `MockEngine`.
 * @param retryPolicy how transient failures are retried.
 */
internal class LlmHttp(
    private val backendName: String,
    private val baseUrl: String,
    private val timeoutMillis: Long,
    engine: HttpClientEngine?,
    private val retryPolicy: RetryPolicy,
) {
    val client: HttpClient = createClient(engine, timeoutMillis)

    /**
     * Sends a request built by [call], retrying connection failures and retryable statuses (429, 5xx, or
     * any status the server marks with `x-should-retry: true`) as [policy] allows. Returns the last reply,
     * which may still be a non-2xx status: callers map statuses to exceptions.
     *
     * @throws LlmConnectionException when the server cannot be reached after the allowed attempts, or the
     *   request timed out.
     */
    suspend fun execute(policy: RetryPolicy = retryPolicy, call: suspend HttpClient.() -> HttpResponse): HttpReply {
        var attempt = 0
        while (true) {
            attempt++
            val reply = try {
                val response = client.call()
                HttpReply(response.status, response.bodyAsText(), response.headers)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ArbiterException) {
                throw e
            } catch (e: HttpRequestTimeoutException) {
                throw LlmConnectionException(
                    "$backendName at $baseUrl did not finish answering within ${formatSeconds(timeoutMillis)} " +
                        "(llm.timeout_seconds). Raise the timeout, or use a smaller model or batch.",
                    e,
                )
            } catch (e: Exception) {
                if (attempt >= policy.maxAttempts) {
                    throw LlmConnectionException(
                        "Cannot reach $backendName at $baseUrl" + attemptsSuffix(attempt) + ": " + describe(e),
                        e,
                    )
                }
                delay(policy.backoffMillis(attempt))
                continue
            }
            if (attempt < policy.maxAttempts && isRetryable(reply)) {
                val wait = retryAfterMillis(reply.headers)
                if (wait == null) {
                    delay(policy.backoffMillis(attempt))
                    continue
                }
                if (wait <= policy.maxRetryAfterMillis) {
                    delay(wait)
                    continue
                }
            }
            return reply
        }
    }

    /** Closes the underlying HTTP client. */
    fun close() = client.close()

    private fun isRetryable(reply: HttpReply): Boolean {
        when (reply.headers["x-should-retry"]?.trim()?.lowercase()) {
            "true" -> return true
            "false" -> return false
        }
        return reply.status.value == 429 || reply.status.value >= 500
    }

    companion object {
        /** Builds a Ktor client whose whole-request timeout is [timeoutMillis] and that never throws on status. */
        fun createClient(engine: HttpClientEngine?, timeoutMillis: Long): HttpClient {
            val common: HttpClientConfig<*>.() -> Unit = {
                expectSuccess = false
                install(HttpTimeout) {
                    requestTimeoutMillis = timeoutMillis
                    connectTimeoutMillis = minOf(timeoutMillis, CONNECT_TIMEOUT_MILLIS)
                }
            }
            return if (engine != null) {
                HttpClient(engine) { common() }
            } else {
                HttpClient(CIO) {
                    engine { requestTimeout = timeoutMillis }
                    common()
                }
            }
        }

        /** Longest wait for a TCP connection; the configured timeout still applies when it is shorter. */
        const val CONNECT_TIMEOUT_MILLIS: Long = 10_000

        /** Server-requested wait in milliseconds from `retry-after-ms` or `Retry-After` (seconds), or null. */
        fun retryAfterMillis(headers: Headers): Long? {
            headers["retry-after-ms"]?.trim()?.toDoubleOrNull()?.let { if (it >= 0) return it.toLong() }
            headers["Retry-After"]?.trim()?.toDoubleOrNull()?.let { if (it >= 0) return (it * 1000).toLong() }
            return null
        }

        fun formatSeconds(millis: Long): String = if (millis % 1000 == 0L) "${millis / 1000} s" else "$millis ms"

        private fun attemptsSuffix(attempts: Int) = if (attempts > 1) " after $attempts attempts" else ""

        private fun describe(e: Exception): String = e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "unknown error"
    }
}

/**
 * Normalizes a configured base URL: trims whitespace and trailing slashes, and checks it is an absolute
 * http(s) URL.
 *
 * @throws IllegalArgumentException if [raw] is not an absolute http or https URL.
 */
internal fun normalizeBaseUrl(raw: String): String {
    val trimmed = raw.trim().trimEnd('/')
    val uri = try {
        URI(trimmed)
    } catch (e: Exception) {
        throw IllegalArgumentException("'$raw' is not a valid URL")
    }
    require(uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrBlank()) {
        "'$raw' is not an absolute http(s) URL"
    }
    return trimmed
}

/** The lower-cased host of [url], or null if it has none. */
internal fun hostOf(url: String): String? = try {
    URI(url).host?.lowercase()
} catch (e: Exception) {
    null
}
