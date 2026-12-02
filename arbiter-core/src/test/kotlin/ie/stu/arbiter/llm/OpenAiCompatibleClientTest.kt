package ie.stu.arbiter.llm

import ie.stu.arbiter.ContextWindowExceededException
import ie.stu.arbiter.LlmAuthException
import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.LlmOutputTruncatedException
import ie.stu.arbiter.LlmResponseException
import ie.stu.arbiter.ModelNotFoundException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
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

class OpenAiCompatibleClientTest {

    private val server = MockHttp()

    private fun client(baseUrl: String = "https://api.openai.com/v1", apiKey: String? = KEY, model: String = "gpt-test") =
        OpenAiCompatibleClient(
            baseUrl = baseUrl,
            model = model,
            apiKey = apiKey,
            apiKeyEnv = "OPENAI_API_KEY",
            engine = server.engine,
        )

    private val closedSchema = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { putJsonObject("status") { put("type", "string") } }
        putJsonArray("required") { add(kotlinx.serialization.json.JsonPrimitive("status")) }
        put("additionalProperties", false)
    }

    private fun completions(body: String = COMPLETION_OK) = server.on("/chat/completions") { json(body) }

    private fun body(index: Int = 0): JsonObject = server.requestsTo("/chat/completions")[index].bodyJson()

    @Test
    fun `maps the request to chat completions with options, schema, reasoning and a bearer key`() = runTest {
        completions()

        val response = client().complete(
            LlmRequest(
                system = "Be strict.",
                user = "Chapter text",
                options = LlmOptions(maxOutputTokens = 900, reasoning = ReasoningEffort.MEDIUM),
                responseSchema = closedSchema,
            ),
        )

        val request = server.requestsTo("/chat/completions").single()
        assertEquals("https://api.openai.com/v1/chat/completions", request.url.toString())
        assertEquals("Bearer $KEY", request.header("Authorization"))
        val body = request.bodyJson()
        assertEquals("gpt-test", body["model"]!!.jsonPrimitive.content)
        assertEquals(listOf("system", "user"), body["messages"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content })
        assertEquals(0.0, body["temperature"]!!.jsonPrimitive.content.toDouble())
        assertEquals(42, body["seed"]!!.jsonPrimitive.int)
        assertEquals(900, body["max_completion_tokens"]!!.jsonPrimitive.int, "OpenAI's own API takes max_completion_tokens")
        assertNull(body["max_tokens"])
        assertEquals("medium", body["reasoning_effort"]!!.jsonPrimitive.content)
        val format = body["response_format"]!!.jsonObject
        assertEquals("json_schema", format["type"]!!.jsonPrimitive.content)
        val jsonSchema = format["json_schema"]!!.jsonObject
        assertEquals(closedSchema, jsonSchema["schema"])
        assertEquals("true", jsonSchema["strict"]!!.jsonPrimitive.content)

        assertEquals("{\"status\":\"satisfied\"}", response.text)
        assertEquals(50, response.promptTokens)
        assertEquals(12, response.outputTokens)
        assertEquals("thought", response.reasoning)
        assertEquals(LlmResponse.FINISH_STOP, response.finishReason)
    }

    @Test
    fun `local servers get max_tokens, no key, and non-strict schemas`() = runTest {
        completions()
        val openSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") { putJsonObject("note") { put("type", "string") } }
        }

        client(baseUrl = "http://localhost:1234/v1", apiKey = null)
            .complete(LlmRequest(null, "u", LlmOptions(maxOutputTokens = 300), responseSchema = openSchema))

        val request = server.requestsTo("/chat/completions").single()
        assertNull(request.header("Authorization"))
        val body = request.bodyJson()
        assertEquals(300, body["max_tokens"]!!.jsonPrimitive.int)
        assertNull(body["max_completion_tokens"])
        assertNull(body["reasoning_effort"])
        assertEquals("false", body["response_format"]!!.jsonObject["json_schema"]!!.jsonObject["strict"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a rejected temperature is dropped, noted, and remembered`() = runTest {
        server.sequence(
            "/chat/completions",
            { json(error("Unsupported value: 'temperature' does not support 0 with this model.", param = "temperature"), HttpStatusCode.BadRequest) },
            { json(COMPLETION_OK) },
        )
        val llm = client()

        val first = llm.complete(LlmRequest(null, "u"))
        llm.complete(LlmRequest(null, "u"))

        assertEquals(3, server.requestsTo("/chat/completions").size)
        assertTrue(body(0).containsKey("temperature"))
        assertFalse(body(1).containsKey("temperature"))
        assertFalse(body(2).containsKey("temperature"), "the adaptation is remembered")
        assertTrue(first.warnings.single().contains("temperature"))
    }

    @Test
    fun `token-limit field, reasoning effort and response format adapt to the server`() = runTest {
        server.sequence(
            "/chat/completions",
            { json(error("Unsupported parameter: 'max_completion_tokens'", param = "max_completion_tokens"), HttpStatusCode.BadRequest) },
            { json(error("Unrecognized request argument supplied: reasoning_effort"), HttpStatusCode.BadRequest) },
            { json(error("'response_format.type' must be 'json_schema' or 'text'", param = "response_format"), HttpStatusCode.BadRequest) },
            { json(error("response_format json_object is not supported"), HttpStatusCode.BadRequest) },
            { json(COMPLETION_OK) },
        )

        val response = client().complete(
            LlmRequest(null, "u", LlmOptions(maxOutputTokens = 100, reasoning = ReasoningEffort.LOW), responseSchema = closedSchema),
        )

        assertEquals(5, server.requestsTo("/chat/completions").size)
        val last = body(4)
        assertEquals(100, last["max_tokens"]!!.jsonPrimitive.int)
        assertNull(last["reasoning_effort"])
        assertNull(last["response_format"])
        assertEquals("json_object", body(3)["response_format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(3, response.warnings.size)
    }

    @Test
    fun `a token limit that is too large is not taken as an unsupported field`() = runTest {
        server.sequence(
            "/chat/completions",
            {
                json(
                    error("max_completion_tokens is too large: 5000. This model supports at most 1000 completion tokens.", param = "max_completion_tokens"),
                    HttpStatusCode.BadRequest,
                )
            },
            { json(COMPLETION_OK) },
        )
        val llm = client()

        val e = assertFailsWith<LlmResponseException> { llm.complete(LlmRequest(null, "u", LlmOptions(maxOutputTokens = 5000))) }
        assertTrue(e.message!!.contains("too large"), e.message)
        llm.complete(LlmRequest(null, "u", LlmOptions(maxOutputTokens = 100)))

        assertEquals(2, server.requestsTo("/chat/completions").size, "no retry with the other field")
        assertEquals(100, body(1)["max_completion_tokens"]!!.jsonPrimitive.int, "the field is unchanged for later requests")
        assertNull(body(1)["max_tokens"])
    }

    @Test
    fun `a value-range message without a param field does not switch the field either`() = runTest {
        server.sequence(
            "/chat/completions",
            { json(error("Invalid max_tokens value, the valid range of max_tokens is [1, 8192]"), HttpStatusCode.BadRequest) },
            { json(COMPLETION_OK) },
        )
        val llm = client(baseUrl = "https://api.deepseek.example/v1")

        assertFailsWith<LlmResponseException> { llm.complete(LlmRequest(null, "u", LlmOptions(maxOutputTokens = 12544))) }
        llm.complete(LlmRequest(null, "u", LlmOptions(maxOutputTokens = 100)))

        assertEquals(2, server.requestsTo("/chat/completions").size)
        assertEquals(100, body(1)["max_tokens"]!!.jsonPrimitive.int)
    }

    @Test
    fun `an adaptation is remembered only after a request with it succeeds`() = runTest {
        server.sequence(
            "/chat/completions",
            { json(error("Unsupported parameter: 'max_completion_tokens'", param = "max_completion_tokens"), HttpStatusCode.BadRequest) },
            { json(error("messages must not be empty"), HttpStatusCode.BadRequest) },
            { json(COMPLETION_OK) },
        )
        val llm = client()

        assertFailsWith<LlmResponseException> { llm.complete(LlmRequest(null, "u", LlmOptions(maxOutputTokens = 100))) }
        llm.complete(LlmRequest(null, "u", LlmOptions(maxOutputTokens = 100)))

        assertTrue(body(1).containsKey("max_tokens"))
        assertTrue(body(2).containsKey("max_completion_tokens"), "the failed attempt's switch was not kept")
    }

    @Test
    fun `other 400s are not retried`() = runTest {
        completions(COMPLETION_OK)
        server.on("/chat/completions") { json(error("messages must not be empty"), HttpStatusCode.BadRequest) }

        val e = assertFailsWith<LlmResponseException> { client().complete(LlmRequest(null, "u")) }
        assertTrue(e.message!!.contains("messages must not be empty"))
        assertEquals(1, server.requestsTo("/chat/completions").size)
    }

    @Test
    fun `finish_reason length is truncation`() = runTest {
        completions(COMPLETION_OK.replace("\"stop\"", "\"length\""))
        val e = assertFailsWith<LlmOutputTruncatedException> { client().complete(LlmRequest(null, "u")) }
        assertEquals("{\"status\":\"satisfied\"}", e.partialText)
        assertEquals(12, e.outputTokens)
    }

    @Test
    fun `refusals and content filtering are response errors`() = runTest {
        completions("""{"choices":[{"message":{"role":"assistant","content":null,"refusal":"I can't help with that."},"finish_reason":"stop"}]}""")
        assertTrue(assertFailsWith<LlmResponseException> { client().complete(LlmRequest(null, "u")) }.message!!.contains("declined"))

        completions(COMPLETION_OK.replace("\"stop\"", "\"content_filter\""))
        assertFailsWith<LlmResponseException> { client().complete(LlmRequest(null, "u")) }
    }

    @Test
    fun `array content parts are joined`() = runTest {
        completions("""{"choices":[{"message":{"content":[{"type":"text","text":"{\"a\":"},{"type":"text","text":"1}"}]},"finish_reason":"stop"}]}""")
        assertEquals("{\"a\":1}", client().complete(LlmRequest(null, "u")).text)
    }

    @Test
    fun `auth failures name the variable and never the key`() = runTest {
        server.on("/chat/completions") { json(error("Incorrect API key provided: sk-abc***"), HttpStatusCode.Unauthorized) }

        val e = assertFailsWith<LlmAuthException> { client().complete(LlmRequest(null, "u")) }

        assertTrue(e.message!!.contains("OPENAI_API_KEY"))
        assertFalse(e.message!!.contains(KEY))
        assertEquals(1, server.requestsTo("/chat/completions").size)
    }

    @Test
    fun `unknown models and wrong base URLs are told apart`() = runTest {
        server.on("/chat/completions") {
            json(error("The model `gpt-nope` does not exist or you do not have access to it.", code = "model_not_found"), HttpStatusCode.NotFound)
        }
        val missing = assertFailsWith<ModelNotFoundException> { client(model = "gpt-nope").complete(LlmRequest(null, "u")) }
        assertEquals("gpt-nope", missing.model)
        assertEquals("openai-compatible", missing.backend)

        server.on("/chat/completions") { json("""{"detail":"Not Found"}""", HttpStatusCode.NotFound) }
        val wrongUrl = assertFailsWith<LlmConnectionException> { client().complete(LlmRequest(null, "u")) }
        assertTrue(wrongUrl.message!!.contains("base_url"))
    }

    @Test
    fun `context-length errors become ContextWindowExceededException`() = runTest {
        server.on("/chat/completions") {
            json(
                error(
                    "This model's maximum context length is 128000 tokens. However, your messages resulted in 130500 tokens.",
                    code = "context_length_exceeded",
                    param = "messages",
                ),
                HttpStatusCode.BadRequest,
            )
        }
        val e = assertFailsWith<ContextWindowExceededException> { client().complete(LlmRequest(null, "u")) }
        assertEquals(128000, e.availableTokens)
        assertEquals(130500, e.requiredTokens)
    }

    @Test
    fun `429 and 5xx are retried, quota exhaustion is not`() = runTest {
        server.sequence(
            "/chat/completions",
            { json(error("Rate limit reached"), HttpStatusCode.TooManyRequests, mapOf("retry-after-ms" to "1500")) },
            { json(error("upstream"), HttpStatusCode.BadGateway) },
            { json(COMPLETION_OK) },
        )
        client().complete(LlmRequest(null, "u"))
        assertEquals(3, server.requestsTo("/chat/completions").size)

        val quota = MockHttp().on("/chat/completions") {
            json(error("You exceeded your current quota", code = "insufficient_quota"), HttpStatusCode.TooManyRequests, mapOf("x-should-retry" to "false"))
        }
        val llm = OpenAiCompatibleClient(model = "gpt-test", apiKey = KEY, engine = quota.engine)
        val e = assertFailsWith<LlmConnectionException> { llm.complete(LlmRequest(null, "u")) }
        assertTrue(e.message!!.contains("quota"))
        assertEquals(1, quota.requests.size)
    }

    @Test
    fun `health lists models and reports the context length when the server gives one`() = runTest {
        server.on("/models") {
            json("""{"object":"list","data":[{"id":"other"},{"id":"gpt-test","context_length":200000}]}""")
        }
        val health = client().health()
        assertTrue(health.isReady)
        assertEquals(200000, health.modelContextLength)
        assertNull(health.supportsReasoning)
        assertEquals("Bearer $KEY", server.requests.single().header("Authorization"))

        val absent = client(model = "missing").health()
        assertTrue(absent.reachable)
        assertFalse(absent.modelAvailable)
        assertTrue(absent.message!!.contains("other"))
    }

    @Test
    fun `health reports rejected keys and unreachable servers without throwing`() = runTest {
        server.on("/models") { json(error("bad key"), HttpStatusCode.Unauthorized) }
        val rejected = client().health()
        assertTrue(rejected.reachable)
        assertFalse(rejected.modelAvailable)
        assertFalse(rejected.message!!.contains(KEY))

        val down = MockHttp().on("/models") { throw java.io.IOException("refused") }
        val unreachable = OpenAiCompatibleClient(model = "m", engine = down.engine).health()
        assertFalse(unreachable.reachable)
        assertEquals(1, down.requests.size)
    }

    private fun error(message: String, code: String? = null, param: String? = null): String = buildJsonObject {
        putJsonObject("error") {
            put("message", message)
            put("type", "invalid_request_error")
            code?.let { put("code", it) }
            param?.let { put("param", it) }
        }
    }.toString()

    companion object {
        const val KEY = "sk-test-secret-value"
        const val COMPLETION_OK = """{"id":"c1","object":"chat.completion","model":"gpt-test","choices":[{"index":0,"message":{"role":"assistant","content":"{\"status\":\"satisfied\"}","reasoning_content":"thought"},"finish_reason":"stop"}],"usage":{"prompt_tokens":50,"completion_tokens":12,"total_tokens":62}}"""
    }
}
