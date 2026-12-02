package ie.stu.arbiter.llm

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.LlmOutputTruncatedException
import ie.stu.arbiter.LlmResponseException
import ie.stu.arbiter.ModelNotFoundException
import ie.stu.arbiter.project.LlmBackend
import ie.stu.arbiter.project.LlmConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tests for the Phase 1 stand-in Ollama client. Never touches the network. */
class OllamaClientTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        OllamaClient(
            baseUrl = "http://ollama.test",
            model = "gpt-oss:20b",
            engine = MockEngine { request ->
                requests += request
                handler(request)
            },
        )

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun bodyOf(request: HttpRequestData): JsonObject =
        Json.parseToJsonElement((request.body as TextContent).text).jsonObject

    @Test
    fun `maps the request to api generate with options and schema`() = runTest {
        val llm = client { json("""{"response":"{}","done":true,"done_reason":"stop","prompt_eval_count":120,"eval_count":30,"thinking":"hmm"}""") }
        val schema = buildJsonObject { put("type", "object") }

        val response = llm.complete(
            LlmRequest(
                system = "Be strict.",
                user = "Chapter text",
                options = LlmOptions(temperature = 0.0, seed = 42, maxOutputTokens = 800, contextTokens = 16384),
                responseSchema = schema,
            )
        )

        val request = requests.single()
        assertEquals("http://ollama.test/api/generate", request.url.toString())
        val body = bodyOf(request)
        assertEquals("gpt-oss:20b", body["model"]!!.jsonPrimitive.content)
        assertEquals("Chapter text", body["prompt"]!!.jsonPrimitive.content)
        assertEquals("Be strict.", body["system"]!!.jsonPrimitive.content)
        assertEquals(false, body["stream"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(schema, body["format"])
        val options = body["options"]!!.jsonObject
        assertEquals(0.0, options["temperature"]!!.jsonPrimitive.content.toDouble())
        assertEquals(42, options["seed"]!!.jsonPrimitive.int)
        assertEquals(800, options["num_predict"]!!.jsonPrimitive.int)
        assertEquals(16384, options["num_ctx"]!!.jsonPrimitive.int)

        assertEquals("{}", response.text)
        assertEquals(120, response.promptTokens)
        assertEquals(30, response.outputTokens)
        assertEquals("hmm", response.reasoning)
        assertEquals(LlmResponse.FINISH_STOP, response.finishReason)
    }

    @Test
    fun `null options are not sent`() = runTest {
        val llm = client { json("""{"response":"ok","done_reason":"stop"}""") }

        llm.complete(LlmRequest(system = null, user = "u", options = LlmOptions(temperature = null, seed = null)))

        val body = bodyOf(requests.single())
        assertNull(body["system"])
        assertNull(body["format"])
        assertEquals(JsonObject(emptyMap()), body["options"])
    }

    @Test
    fun `404 means the model is missing`() = runTest {
        val llm = client { json("""{"error":"model 'gpt-oss:20b' not found"}""", HttpStatusCode.NotFound) }
        val e = assertFailsWith<ModelNotFoundException> { llm.complete(LlmRequest(null, "u")) }
        assertEquals("gpt-oss:20b", e.model)
        assertEquals("ollama", e.backend)
    }

    @Test
    fun `5xx and transport failures are connection errors`() = runTest {
        assertFailsWith<LlmConnectionException> {
            client { json("""{"error":"boom"}""", HttpStatusCode.InternalServerError) }.complete(LlmRequest(null, "u"))
        }
        assertFailsWith<LlmConnectionException> {
            client { throw IOException("connection refused") }.complete(LlmRequest(null, "u"))
        }
    }

    @Test
    fun `other statuses and undecodable bodies are response errors`() = runTest {
        assertFailsWith<LlmResponseException> {
            client { json("""{"error":"bad"}""", HttpStatusCode.BadRequest) }.complete(LlmRequest(null, "u"))
        }
        assertFailsWith<LlmResponseException> {
            client { json("not json") }.complete(LlmRequest(null, "u"))
        }
    }

    @Test
    fun `hitting the output limit throws truncation with the partial text`() = runTest {
        val llm = client { json("""{"response":"{\"status\":","done_reason":"length","eval_count":800}""") }
        val e = assertFailsWith<LlmOutputTruncatedException> { llm.complete(LlmRequest(null, "u")) }
        assertEquals("{\"status\":", e.partialText)
        assertEquals(800, e.outputTokens)
        assertIs<LlmResponseException>(e)
    }

    @Test
    fun `health reports reachability and model presence`() = runTest {
        val present = client { json("""{"models":[{"name":"llama3.2:3b"},{"name":"gpt-oss:20b","model":"gpt-oss:20b"}]}""") }.health()
        assertTrue(present.isReady)
        assertNull(present.message)

        val absent = client { json("""{"models":[{"name":"llama3.2:3b"}]}""") }.health()
        assertTrue(absent.reachable)
        assertFalse(absent.modelAvailable)
        assertTrue(absent.message!!.contains("gpt-oss:20b"))

        val down = client { throw IOException("refused") }.health()
        assertFalse(down.reachable)
        assertFalse(down.modelAvailable)
        assertTrue(down.message!!.contains("http://ollama.test"))
    }

    @Test
    fun `untagged model names match latest`() = runTest {
        val llm = OllamaClient("http://ollama.test", "llama3.2", engine = MockEngine { respond("""{"models":[{"name":"llama3.2:latest"}]}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) })
        assertTrue(llm.health().modelAvailable)
    }

    @Test
    fun `descriptor names backend, model and url`() {
        assertEquals(LlmDescriptor("ollama", "gpt-oss:20b", "http://ollama.test"), client { json("{}") }.descriptor)
    }

    @Test
    fun `LlmClients creates an Ollama client with defaults and rejects other backends for now`() = runTest {
        val llm = LlmClients.create(LlmConfig())
        assertEquals(LlmDescriptor("ollama", LlmConfig.DEFAULT_OLLAMA_MODEL, LlmConfig.DEFAULT_OLLAMA_BASE_URL), llm.descriptor)
        llm.close()

        val custom = LlmClients.create(LlmConfig(model = "llama3.2:3b", baseUrl = "http://other:1234/"))
        assertEquals(LlmDescriptor("ollama", "llama3.2:3b", "http://other:1234"), custom.descriptor)
        custom.close()

        assertFailsWith<ConfigException> { LlmClients.create(LlmConfig(backend = LlmBackend.ANTHROPIC)) }
    }
}
