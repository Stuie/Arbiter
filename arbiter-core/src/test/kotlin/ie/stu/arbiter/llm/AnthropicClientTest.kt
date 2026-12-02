package ie.stu.arbiter.llm

import ie.stu.arbiter.ContextWindowExceededException
import ie.stu.arbiter.LlmAuthException
import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.LlmOutputTruncatedException
import ie.stu.arbiter.LlmResponseException
import ie.stu.arbiter.ModelNotFoundException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AnthropicClientTest {

    private val server = MockHttp()

    private fun client(model: String = AnthropicClient.DEFAULT_MODEL) =
        AnthropicClient(model = model, apiKey = KEY, apiKeyEnv = "ANTHROPIC_API_KEY", engine = server.engine)

    private val schema = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("results") {
                put("type", "array")
                put("minItems", 1)
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("quote") {
                            put("type", "string")
                            put("maxLength", 400)
                        }
                    }
                }
            }
        }
        putJsonArray("required") { add(JsonPrimitive("results")) }
    }

    private fun messages(body: String = MESSAGE_OK) = server.on("/v1/messages") { json(body) }

    private fun body(): JsonObject = server.requestsTo("/v1/messages").single().bodyJson()

    @Test
    fun `sends a Messages API request with version header, key, structured output, effort and fallbacks`() = runTest {
        messages()

        val response = client().complete(
            LlmRequest(
                system = "Be strict.",
                user = "Chapter text",
                options = LlmOptions(reasoning = ReasoningEffort.LOW),
                responseSchema = schema,
            ),
        )

        val request = server.requestsTo("/v1/messages").single()
        assertEquals("https://api.anthropic.com/v1/messages", request.url.toString())
        assertEquals(KEY, request.header("x-api-key"))
        assertEquals("2026-10-21", request.header("anthropic-version"))
        assertEquals(AnthropicClient.FALLBACK_BETA, request.header("anthropic-beta"))
        val body = request.bodyJson()
        assertEquals("claude-opus-5-5", body["model"]!!.jsonPrimitive.content)
        assertEquals(AnthropicClient.DEFAULT_MAX_OUTPUT_TOKENS, body["max_tokens"]!!.jsonPrimitive.int)
        assertEquals("Be strict.", body["system"]!!.jsonPrimitive.content)
        val messages = body["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals("user", messages.single()["role"]!!.jsonPrimitive.content)
        assertEquals("Chapter text", messages.single()["content"]!!.jsonPrimitive.content)
        val outputConfig = body["output_config"]!!.jsonObject
        assertEquals("low", outputConfig["effort"]!!.jsonPrimitive.content)
        val format = outputConfig["format"]!!.jsonObject
        assertEquals("json_schema", format["type"]!!.jsonPrimitive.content)
        assertEquals(JsonSchemas.forAnthropic(schema), format["schema"])
        assertEquals("adaptive", body["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("default", body["fallbacks"]!!.jsonPrimitive.content)
        assertNull(body["temperature"], "API version 2026-10-21 rejects sampling parameters")
        assertNull(body["seed"])

        assertEquals("{\"results\":[]}", response.text)
        assertEquals(1000 + 200 + 300, response.promptTokens)
        assertEquals(42, response.outputTokens)
        assertNull(response.reasoning, "omitted thinking text is not reported")
        assertEquals(LlmResponse.FINISH_STOP, response.finishReason)
        assertEquals(emptyList(), response.warnings)
    }

    @Test
    fun `without reasoning or schema no output_config or thinking is sent, and other models get no fallbacks`() = runTest {
        messages(MESSAGE_OK.replace("claude-opus-5-5", "claude-haiku-4-5"))

        client(model = "claude-haiku-4-5").complete(LlmRequest(null, "u", LlmOptions(maxOutputTokens = 500)))

        val request = server.requestsTo("/v1/messages").single()
        assertNull(request.header("anthropic-beta"))
        val body = request.bodyJson()
        assertEquals(500, body["max_tokens"]!!.jsonPrimitive.int)
        assertNull(body["system"])
        assertNull(body["output_config"])
        assertNull(body["thinking"])
        assertNull(body["fallbacks"])
    }

    @Test
    fun `max_tokens stop is truncation`() = runTest {
        messages(MESSAGE_OK.replace("end_turn", "max_tokens"))
        val e = assertFailsWith<LlmOutputTruncatedException> { client().complete(LlmRequest(null, "u")) }
        assertEquals("{\"results\":[]}", e.partialText)
        assertEquals(42, e.outputTokens)
    }

    @Test
    fun `a refusal is a response error naming the category`() = runTest {
        messages(
            """{"model":"claude-opus-5-5","content":[],"stop_reason":"refusal","stop_details":{"type":"refusal","category":"cyber","explanation":"Declined."},"usage":{"input_tokens":10,"output_tokens":0}}""",
        )
        val e = assertFailsWith<LlmResponseException> { client().complete(LlmRequest(null, "u")) }
        assertTrue(e.message!!.contains("cyber"))
    }

    @Test
    fun `an answer from a fallback model is flagged`() = runTest {
        messages(
            """{"model":"claude-opus-4-8","content":[{"type":"fallback","from":{"model":"claude-opus-5-5"},"to":{"model":"claude-opus-4-8"}},{"type":"text","text":"{}"}],"stop_reason":"end_turn","usage":{"input_tokens":10,"output_tokens":2}}""",
        )
        val response = client().complete(LlmRequest(null, "u"))
        assertEquals("{}", response.text)
        assertTrue(response.warnings.single().contains("claude-opus-4-8"))
    }

    @Test
    fun `auth, billing and permission failures are LlmAuthException without the key`() = runTest {
        for (status in listOf(HttpStatusCode.Unauthorized, HttpStatusCode.PaymentRequired, HttpStatusCode.Forbidden)) {
            server.on("/v1/messages") { json(error("authentication_error", "invalid x-api-key"), status) }
            val e = assertFailsWith<LlmAuthException> { client().complete(LlmRequest(null, "u")) }
            assertFalse(e.message!!.contains(KEY))
        }
        assertTrue(assertFailsWith<LlmAuthException> { client().complete(LlmRequest(null, "u")) }.message!!.contains("403"))
    }

    @Test
    fun `an unknown model is ModelNotFoundException`() = runTest {
        server.on("/v1/messages") { json(error("not_found_error", "model: claude-nope"), HttpStatusCode.NotFound) }
        val e = assertFailsWith<ModelNotFoundException> { client(model = "claude-nope").complete(LlmRequest(null, "u")) }
        assertEquals("claude-nope", e.model)
        assertEquals("anthropic", e.backend)
    }

    @Test
    fun `prompt is too long becomes ContextWindowExceededException`() = runTest {
        server.on("/v1/messages") {
            json(error("invalid_request_error", "prompt is too long: 1050000 tokens > 1000000 maximum"), HttpStatusCode.BadRequest)
        }
        val e = assertFailsWith<ContextWindowExceededException> { client().complete(LlmRequest(null, "u")) }
        assertEquals(1050000, e.requiredTokens)
        assertEquals(1000000, e.availableTokens)
    }

    @Test
    fun `overloaded and rate-limited requests are retried, honouring retry-after`() = runTest {
        server.sequence(
            "/v1/messages",
            { json(error("overloaded_error", "Overloaded"), HttpStatusCode.fromValue(529)) },
            { json(error("rate_limit_error", "slow down"), HttpStatusCode.TooManyRequests, mapOf("retry-after" to "7")) },
            { json(MESSAGE_OK) },
        )
        client().complete(LlmRequest(null, "u"))
        assertEquals(3, server.requestsTo("/v1/messages").size)
        assertEquals(1_000 + 7_000, currentTime)
    }

    @Test
    fun `x-should-retry false stops retries and persistent overload is a connection error`() = runTest {
        server.on("/v1/messages") {
            json(error("api_error", "Internal error"), HttpStatusCode.InternalServerError, mapOf("x-should-retry" to "false"))
        }
        assertFailsWith<LlmConnectionException> { client().complete(LlmRequest(null, "u")) }
        assertEquals(1, server.requestsTo("/v1/messages").size)
    }

    @Test
    fun `other 400s are response errors`() = runTest {
        server.on("/v1/messages") { json(error("invalid_request_error", "max_tokens: too large"), HttpStatusCode.BadRequest) }
        val e = assertFailsWith<LlmResponseException> { client().complete(LlmRequest(null, "u")) }
        assertTrue(e.message!!.contains("max_tokens: too large"))
    }

    @Test
    fun `health reads the model's context window and thinking support`() = runTest {
        server.on("/v1/models/claude-opus-5-5") {
            json("""{"id":"claude-opus-5-5","display_name":"Claude Opus 5.5","max_input_tokens":1000000,"max_tokens":128000,"capabilities":{"thinking":{"supported":true,"types":{"adaptive":{"supported":true}}}}}""")
        }
        val health = client().health()
        assertTrue(health.isReady)
        assertEquals(1_000_000, health.modelContextLength)
        assertEquals(true, health.supportsReasoning)
        assertEquals(KEY, server.requests.single().header("x-api-key"))
    }

    @Test
    fun `health reports unknown models, rejected keys and outages without throwing`() = runTest {
        server.on("/v1/models/claude-nope") { json(error("not_found_error", "model: claude-nope"), HttpStatusCode.NotFound) }
        val missing = client(model = "claude-nope").health()
        assertTrue(missing.reachable)
        assertFalse(missing.modelAvailable)

        server.on("/v1/models/claude-opus-5-5") { json(error("authentication_error", "invalid x-api-key"), HttpStatusCode.Unauthorized) }
        val rejected = client().health()
        assertTrue(rejected.reachable)
        assertFalse(rejected.modelAvailable)
        assertTrue(rejected.message!!.contains("ANTHROPIC_API_KEY"))
        assertFalse(rejected.message!!.contains(KEY))

        server.on("/v1/models/claude-opus-5-5") { throw java.io.IOException("refused") }
        assertFalse(client().health().reachable)
    }

    @Test
    fun `a base URL ending in v1 is accepted`() {
        val llm = AnthropicClient(baseUrl = "https://proxy.example/v1/", apiKey = KEY, engine = server.engine)
        assertEquals("https://proxy.example", llm.descriptor.baseUrl)
    }

    private fun error(type: String, message: String): String = buildJsonObject {
        put("type", "error")
        putJsonObject("error") {
            put("type", type)
            put("message", message)
        }
        put("request_id", "req_test")
    }.toString()

    companion object {
        const val KEY = "sk-ant-test-secret"
        const val MESSAGE_OK = """{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5","content":[{"type":"thinking","thinking":"","signature":"sig"},{"type":"text","text":"{\"results\":"},{"type":"text","text":"[]}"}],"stop_reason":"end_turn","stop_details":null,"usage":{"input_tokens":1000,"cache_creation_input_tokens":200,"cache_read_input_tokens":300,"output_tokens":42}}"""
    }
}
