package ie.stu.arbiter.llm

import ie.stu.arbiter.LlmConnectionException
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * LLM client implementation for Ollama running locally.
 *
 * @param baseUrl The base URL for Ollama API (default: http://127.0.0.1:11434)
 * @param model The model to use for generation (default: gpt-oss:20b)
 * @param timeoutMillis Request timeout in milliseconds (default: 120000 = 2 minutes)
 */
class OllamaClient(
    private val baseUrl: String = "http://127.0.0.1:11434",
    private val model: String = "gpt-oss:20b",
    private val timeoutMillis: Long = 120_000
) : LlmClient {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val client = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(json)
        }
        engine {
            requestTimeout = timeoutMillis
        }
    }

    override suspend fun generate(prompt: String): String {
        return try {
            val response = client.post("$baseUrl/api/generate") {
                contentType(ContentType.Application.Json)
                setBody(OllamaRequest(model = model, prompt = prompt, stream = false))
            }

            if (response.status != HttpStatusCode.OK) {
                throw LlmConnectionException("Ollama returned status ${response.status}")
            }

            val ollamaResponse = json.decodeFromString<OllamaResponse>(response.bodyAsText())
            ollamaResponse.response
        } catch (e: LlmConnectionException) {
            throw e
        } catch (e: Exception) {
            throw LlmConnectionException("Failed to communicate with Ollama: ${e.message}", e)
        }
    }

    override suspend fun isAvailable(): Boolean {
        return try {
            val response = client.get("$baseUrl/api/tags")
            response.status == HttpStatusCode.OK
        } catch (e: Exception) {
            // Log the actual error for debugging
            System.err.println("Ollama connection check failed: ${e::class.simpleName}: ${e.message}")
            false
        }
    }

    override suspend fun close() {
        client.close()
    }

    @Serializable
    private data class OllamaRequest(
        val model: String,
        val prompt: String,
        val stream: Boolean
    )

    @Serializable
    private data class OllamaResponse(
        val response: String
    )
}
