package ie.stu.arbiter.llm

import ie.stu.arbiter.ContextWindowExceededException
import ie.stu.arbiter.LlmAuthException
import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.LlmOutputTruncatedException
import ie.stu.arbiter.LlmResponseException
import ie.stu.arbiter.ModelNotFoundException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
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
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tests for the `/api/chat` Ollama client. Never touches the network (Ktor MockEngine). */
@OptIn(ExperimentalCoroutinesApi::class)
class OllamaClientTest {

    private val server = MockHttp()

    private fun client(
        model: String = "gpt-oss:20b",
        timeoutMillis: Long = 300_000,
        apiKey: String? = null,
        estimator: TokenEstimator = ConservativeTokenEstimator,
    ) = OllamaClient(
        baseUrl = "http://ollama.test/",
        model = model,
        timeoutMillis = timeoutMillis,
        engine = server.engine,
        tokenEstimator = estimator,
        apiKey = apiKey,
    )

    private fun showing(show: String) = server.on("/api/show") { json(show) }

    private fun chatReplies(body: String = CHAT_OK) = server.on("/api/chat") { json(body) }

    private fun chatBody(index: Int = 0): JsonObject = server.requestsTo("/api/chat")[index].bodyJson()

    private fun JsonObject.options(): JsonObject = this["options"]!!.jsonObject

    @Test
    fun `sends a chat request with messages, schema, sampling options, keep_alive and an explicit num_ctx`() = runTest {
        showing(GPT_OSS_SHOW)
        chatReplies()
        val schema = buildJsonObject { put("type", "object") }

        val response = client().complete(
            LlmRequest(system = "Be strict.", user = "Chapter text", responseSchema = schema),
        )

        val request = server.requestsTo("/api/chat").single()
        assertEquals("http://ollama.test/api/chat", request.url.toString())
        val body = request.bodyJson()
        assertEquals("gpt-oss:20b", body["model"]!!.jsonPrimitive.content)
        val messages = body["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("system", "user"), messages.map { it["role"]!!.jsonPrimitive.content })
        assertEquals(listOf("Be strict.", "Chapter text"), messages.map { it["content"]!!.jsonPrimitive.content })
        assertEquals("false", body["stream"]!!.jsonPrimitive.content)
        assertEquals(schema, body["format"])
        assertEquals(OllamaClient.DEFAULT_KEEP_ALIVE, body["keep_alive"]!!.jsonPrimitive.content)
        assertNull(body["think"], "no reasoning requested, so no think parameter")
        val options = body.options()
        // A tiny prompt plus the default 8192-token output budget rounds up to 9216.
        assertEquals(9216, options["num_ctx"]!!.jsonPrimitive.int)
        assertEquals(OllamaClient.DEFAULT_MAX_OUTPUT_TOKENS, options["num_predict"]!!.jsonPrimitive.int)
        assertEquals(1.0, options["temperature"]!!.jsonPrimitive.content.toDouble())
        assertEquals(42, options["seed"]!!.jsonPrimitive.int)

        assertEquals("{\"ok\":true}", response.text)
        assertEquals(120, response.promptTokens)
        assertEquals(30, response.outputTokens)
        assertEquals("hmm", response.reasoning)
        assertEquals(LlmResponse.FINISH_STOP, response.finishReason)
        assertEquals(emptyList(), response.warnings)
    }

    @Test
    fun `num_ctx is sent even when every optional parameter is null`() = runTest {
        showing(GPT_OSS_SHOW)
        chatReplies()

        client().complete(LlmRequest(system = null, user = "u", options = LlmOptions(temperature = null, seed = null)))

        val body = chatBody()
        assertNull(body["system"])
        assertNull(body["format"])
        assertEquals(listOf("user"), body["messages"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content })
        assertEquals(setOf("num_ctx", "num_predict"), body.options().keys)
    }

    @Test
    fun `explicit contextTokens and maxOutputTokens are sent as given`() = runTest {
        showing(GPT_OSS_SHOW)
        chatReplies()

        client().complete(LlmRequest(null, "u", LlmOptions(contextTokens = 20000, maxOutputTokens = 1500)))

        assertEquals(20000, chatBody().options()["num_ctx"]!!.jsonPrimitive.int)
        assertEquals(1500, chatBody().options()["num_predict"]!!.jsonPrimitive.int)
    }

    @Test
    fun `auto num_ctx covers the estimated prompt plus the output budget in multiples of 1024`() = runTest {
        showing(GPT_OSS_SHOW)
        chatReplies()
        val user = "word ".repeat(30_000)
        val request = LlmRequest(system = "s", user = user, options = LlmOptions(maxOutputTokens = 4000))
        val needed = ConservativeTokenEstimator.estimatePrompt(request) + 4000

        client().complete(request)

        val numCtx = chatBody().options()["num_ctx"]!!.jsonPrimitive.int
        assertEquals(0, numCtx % 1024)
        assertTrue(numCtx >= needed, "num_ctx $numCtx must cover $needed")
        assertTrue(numCtx < needed + 1024)
    }

    @Test
    fun `a request too big for the model's context is refused before anything is sent to chat`() = runTest {
        showing(GPT_OSS_SHOW.replace("131072", "16384"))
        chatReplies()

        val e = assertFailsWith<ContextWindowExceededException> {
            client().complete(LlmRequest(null, "word ".repeat(40_000)))
        }
        assertEquals(16384, e.availableTokens)
        assertTrue(e.requiredTokens > 16384)
        assertTrue(server.requestsTo("/api/chat").isEmpty())
    }

    @Test
    fun `an explicit window too small for the request is refused`() = runTest {
        showing(GPT_OSS_SHOW)
        chatReplies()

        val e = assertFailsWith<ContextWindowExceededException> {
            client().complete(LlmRequest(null, "word ".repeat(10_000), LlmOptions(contextTokens = 8192)))
        }
        assertEquals(8192, e.availableTokens)
        assertTrue(server.requestsTo("/api/chat").isEmpty())
    }

    @Test
    fun `the auto window never shrinks within a client, so the model is not reloaded`() = runTest {
        showing(GPT_OSS_SHOW)
        chatReplies()
        val llm = client()

        llm.complete(LlmRequest(null, "word ".repeat(20_000)))
        llm.complete(LlmRequest(null, "short"))

        val first = chatBody(0).options()["num_ctx"]!!.jsonPrimitive.int
        val second = chatBody(1).options()["num_ctx"]!!.jsonPrimitive.int
        assertTrue(first > ContextSizing.FLOOR)
        assertEquals(first, second)
    }

    @Test
    fun `think carries the effort level for models that accept levels`() = runTest {
        showing(GPT_OSS_SHOW)
        chatReplies()

        val response = client().complete(LlmRequest(null, "u", LlmOptions(reasoning = ReasoningEffort.HIGH)))

        assertEquals(JsonPrimitive("high"), chatBody()["think"])
        assertEquals(emptyList(), response.warnings)
    }

    @Test
    fun `think is never sent to a model without the thinking capability`() = runTest {
        showing(LLAMA_SHOW)
        chatReplies()

        val response = client(model = "llama3.2:3b").complete(LlmRequest(null, "u", LlmOptions(reasoning = ReasoningEffort.LOW)))

        assertNull(chatBody()["think"])
        assertTrue(response.warnings.single().contains("does not support reasoning"))
    }

    @Test
    fun `models that only switch thinking on or off get think true`() = runTest {
        showing(GLM_SHOW)
        chatReplies()

        val response = client(model = "glm-4.7-flash").complete(LlmRequest(null, "u", LlmOptions(reasoning = ReasoningEffort.MEDIUM)))

        assertEquals(JsonPrimitive(true), chatBody()["think"])
        assertTrue(response.warnings.single().contains("on or off"))
    }

    @Test
    fun `an unavailable level falls back to the nearest one the model offers`() = runTest {
        showing(GPT_OSS_SHOW.replace("[\"low\",\"medium\",\"high\"]", "[\"low\",\"high\"]"))
        chatReplies()

        val response = client().complete(LlmRequest(null, "u", LlmOptions(reasoning = ReasoningEffort.MEDIUM)))

        assertEquals(JsonPrimitive("high"), chatBody()["think"])
        assertTrue(response.warnings.single().contains("'high' was used"))
    }

    @Test
    fun `model details are fetched once per client`() = runTest {
        showing(GPT_OSS_SHOW)
        chatReplies()
        server.on("/api/tags") { json(TAGS) }
        val llm = client()

        llm.complete(LlmRequest(null, "a"))
        llm.complete(LlmRequest(null, "b"))
        llm.health()

        assertEquals(1, server.requestsTo("/api/show").size)
        assertEquals("gpt-oss:20b", server.requestsTo("/api/show").single().bodyJson()["model"]!!.jsonPrimitive.content)
    }

    @Test
    fun `an unreadable show reply lets the request through uncapped, with a warning`() = runTest {
        server.on("/api/show") { json("""{"error":"bad"}""", HttpStatusCode.BadRequest) }
        chatReplies()

        val response = client().complete(LlmRequest(null, "u", LlmOptions(reasoning = ReasoningEffort.LOW, maxOutputTokens = 1000)))

        assertNull(chatBody()["think"])
        assertEquals(ContextSizing.FLOOR, chatBody().options()["num_ctx"]!!.jsonPrimitive.int)
        assertTrue(response.warnings.single().contains("Could not read details"))
    }

    @Test
    fun `a missing model is ModelNotFoundException`() = runTest {
        server.on("/api/show") { json("""{"error":"model 'gpt-oss:20b' not found"}""", HttpStatusCode.NotFound) }

        val e = assertFailsWith<ModelNotFoundException> { client().complete(LlmRequest(null, "u")) }
        assertEquals("gpt-oss:20b", e.model)
        assertEquals("ollama", e.backend)
        assertTrue(e.message!!.contains("ollama pull gpt-oss:20b"))

        showing(GPT_OSS_SHOW)
        server.on("/api/chat") { json("""{"error":"model not found"}""", HttpStatusCode.NotFound) }
        assertFailsWith<ModelNotFoundException> { client().complete(LlmRequest(null, "u")) }
    }

    @Test
    fun `5xx replies are retried with backoff and can recover`() = runTest {
        showing(GPT_OSS_SHOW)
        server.sequence(
            "/api/chat",
            { json("""{"error":"busy"}""", HttpStatusCode.ServiceUnavailable) },
            { json("""{"error":"busy"}""", HttpStatusCode.InternalServerError) },
            { json(CHAT_OK) },
        )

        val response = client().complete(LlmRequest(null, "u"))

        assertEquals("{\"ok\":true}", response.text)
        assertEquals(3, server.requestsTo("/api/chat").size)
        assertEquals(3_000, currentTime, "backs off 1 s then 2 s")
    }

    @Test
    fun `persistent 5xx becomes LlmConnectionException after three attempts`() = runTest {
        showing(GPT_OSS_SHOW)
        server.on("/api/chat") { json("""{"error":"runner crashed"}""", HttpStatusCode.InternalServerError) }

        val e = assertFailsWith<LlmConnectionException> { client().complete(LlmRequest(null, "u")) }

        assertEquals(3, server.requestsTo("/api/chat").size)
        assertTrue(e.message!!.contains("runner crashed"))
    }

    @Test
    fun `429 honours Retry-After`() = runTest {
        showing(GPT_OSS_SHOW)
        server.sequence(
            "/api/chat",
            { json("""{"error":"slow down"}""", HttpStatusCode.TooManyRequests, mapOf("Retry-After" to "5")) },
            { json(CHAT_OK) },
        )

        client().complete(LlmRequest(null, "u"))

        assertEquals(2, server.requestsTo("/api/chat").size)
        assertEquals(5_000, currentTime)
    }

    @Test
    fun `connection failures are retried, then reported as LlmConnectionException`() = runTest {
        showing(GPT_OSS_SHOW)
        server.on("/api/chat") { throw IOException("Connection refused") }

        val e = assertFailsWith<LlmConnectionException> { client().complete(LlmRequest(null, "u")) }

        assertEquals(3, server.requestsTo("/api/chat").size)
        assertTrue(e.message!!.contains("http://ollama.test"))
        assertTrue(e.message!!.contains("Connection refused"))
    }

    @Test
    fun `client errors are not retried and become LlmResponseException`() = runTest {
        showing(GPT_OSS_SHOW)
        server.on("/api/chat") { json("""{"error":"invalid format"}""", HttpStatusCode.BadRequest) }

        val e = assertFailsWith<LlmResponseException> { client().complete(LlmRequest(null, "u")) }

        assertEquals(1, server.requestsTo("/api/chat").size)
        assertTrue(e.message!!.contains("invalid format"))
    }

    @Test
    fun `401 is LlmAuthException and the bearer key is sent but never echoed`() = runTest {
        showing(GPT_OSS_SHOW)
        server.on("/api/chat") { json("""{"error":"unauthorized"}""", HttpStatusCode.Unauthorized) }

        val e = assertFailsWith<LlmAuthException> { client(apiKey = "secret-key-123").complete(LlmRequest(null, "u")) }

        assertEquals("Bearer secret-key-123", server.requestsTo("/api/chat").single().header("Authorization"))
        assertFalse(e.message!!.contains("secret-key-123"))
    }

    @Test
    fun `undecodable bodies are LlmResponseException`() = runTest {
        showing(GPT_OSS_SHOW)
        chatReplies("not json")
        assertFailsWith<LlmResponseException> { client().complete(LlmRequest(null, "u")) }
    }

    @Test
    fun `hitting the output limit throws truncation with the partial text`() = runTest {
        showing(GPT_OSS_SHOW)
        chatReplies("""{"message":{"role":"assistant","content":"{\"status\":","thinking":"long"},"done_reason":"length","eval_count":800}""")

        val e = assertFailsWith<LlmOutputTruncatedException> {
            client().complete(LlmRequest(null, "u", LlmOptions(maxOutputTokens = 800)))
        }
        assertEquals("{\"status\":", e.partialText)
        assertEquals(800, e.outputTokens)
        assertTrue(e.message!!.contains("800"))
        assertIs<LlmResponseException>(e)
    }

    @Test
    fun `a prompt that fills the window adds a truncation warning`() = runTest {
        showing(GPT_OSS_SHOW)
        chatReplies(CHAT_OK.replace("\"prompt_eval_count\":120", "\"prompt_eval_count\":8190"))

        val response = client().complete(LlmRequest(null, "u", LlmOptions(maxOutputTokens = 1000)))

        assertTrue(response.warnings.single().contains("8190 of the 8192-token context window"))
    }

    @Test
    fun `the truncation guard recognises Ollama's half-window cut and stays quiet otherwise`() {
        assertTrue(OllamaClient.truncationWarning(promptEvalCount = 8194, numCtx = 16384, estimatedPrompt = 12000)!!.contains("8194"))
        assertNull(OllamaClient.truncationWarning(promptEvalCount = 8194, numCtx = 16384, estimatedPrompt = 8200))
        assertNull(OllamaClient.truncationWarning(promptEvalCount = 5000, numCtx = 16384, estimatedPrompt = 7000))
        assertNull(OllamaClient.truncationWarning(promptEvalCount = null, numCtx = 16384, estimatedPrompt = 7000))
        assertTrue(OllamaClient.truncationWarning(promptEvalCount = 16330, numCtx = 16384, estimatedPrompt = 7000) != null)
    }

    @Test
    fun `the configured timeout applies and a timed-out request is not retried`() = kotlinx.coroutines.runBlocking {
        showing(GPT_OSS_SHOW)
        server.on("/api/chat") {
            kotlinx.coroutines.delay(10_000)
            json(CHAT_OK)
        }

        val e = assertFailsWith<LlmConnectionException> { client(timeoutMillis = 200).complete(LlmRequest(null, "u")) }

        assertTrue(e.message!!.contains("200 ms"), e.message)
        assertEquals(1, server.requestsTo("/api/chat").size)
    }

    @Test
    fun `cancellation is not wrapped`() = runTest {
        showing(GPT_OSS_SHOW)
        val started = CompletableDeferred<Unit>()
        server.on("/api/chat") {
            started.complete(Unit)
            awaitCancellation()
        }
        val llm = client()

        val call = async { llm.complete(LlmRequest(null, "u")) }
        started.await()
        call.cancel()

        assertFailsWith<CancellationException> { call.await() }
        assertEquals(1, server.requestsTo("/api/chat").size)
    }

    @Test
    fun `health reports reachability, model presence, context length and reasoning support`() = runTest {
        server.on("/api/tags") { json(TAGS) }
        showing(GPT_OSS_SHOW)

        val health = client().health()

        assertTrue(health.isReady)
        assertEquals(131072, health.modelContextLength)
        assertEquals(true, health.supportsReasoning)
        assertNull(health.message)
    }

    @Test
    fun `health reports a model that is not installed`() = runTest {
        server.on("/api/tags") { json("""{"models":[{"name":"llama3.2:3b","model":"llama3.2:3b"}]}""") }

        val health = client().health()

        assertTrue(health.reachable)
        assertFalse(health.modelAvailable)
        assertTrue(health.message!!.contains("ollama pull gpt-oss:20b"))
        assertTrue(health.message!!.contains("llama3.2:3b"))
        assertTrue(server.requestsTo("/api/show").isEmpty())
    }

    @Test
    fun `health reports a server that is down without retrying or throwing`() = runTest {
        server.on("/api/tags") { throw IOException("refused") }

        val health = client().health()

        assertFalse(health.reachable)
        assertFalse(health.modelAvailable)
        assertTrue(health.message!!.contains("http://ollama.test"))
        assertEquals(1, server.requests.size)
        assertEquals(1, Regex("Cannot reach Ollama").findAll(health.message!!).count(), health.message)
        assertTrue(health.message!!.contains("refused") && health.message!!.endsWith("Is it running (`ollama serve`)?"), health.message)
    }

    @Test
    fun `health matches untagged names to latest and rejects embedding-only models`() = runTest {
        server.on("/api/tags") { json("""{"models":[{"name":"llama3.2:latest"},{"name":"nomic-embed-text:latest"}]}""") }
        showing(LLAMA_SHOW)
        assertTrue(client(model = "llama3.2").health().isReady)

        showing("""{"capabilities":["embedding"],"model_info":{"general.architecture":"nomic-bert","nomic-bert.context_length":2048}}""")
        val embed = client(model = "nomic-embed-text").health()
        assertTrue(embed.reachable)
        assertFalse(embed.modelAvailable)
        assertTrue(embed.message!!.contains("cannot generate text"))
    }

    @Test
    fun `model name matching`() {
        assertTrue(OllamaClient.sameModel("gpt-oss:20b", "GPT-OSS:20b"))
        assertTrue(OllamaClient.sameModel("llama3.2", "llama3.2:latest"))
        assertFalse(OllamaClient.sameModel("llama3.2", "llama3.2:3b"))
        assertTrue(OllamaClient.sameModel("hf.co/org/model-GGUF:IQ4_XS", "hf.co/org/model-gguf:iq4_xs"))
        assertTrue(OllamaClient.sameModel("hf.co/org/model", "hf.co/org/model:latest"))
    }

    @Test
    fun `descriptor names backend, model and url`() {
        assertEquals(LlmDescriptor("ollama", "gpt-oss:20b", "http://ollama.test"), client().descriptor)
    }

    @Test
    fun `show details are parsed from the Ollama 0_35 shape`() {
        val gptOss = OllamaModelInfo.parse(kotlinx.serialization.json.Json.parseToJsonElement(GPT_OSS_SHOW).jsonObject)
        assertEquals(131072, gptOss.contextLength)
        assertEquals(true, gptOss.supportsThinking)
        assertEquals(listOf("low", "medium", "high"), gptOss.thinkLevels)

        val glm = OllamaModelInfo.parse(kotlinx.serialization.json.Json.parseToJsonElement(GLM_SHOW).jsonObject)
        assertEquals(emptyList(), glm.thinkLevels)

        val bare = OllamaModelInfo.parse(buildJsonObject { })
        assertNull(bare.contextLength)
        assertNull(bare.supportsThinking)
        assertNull(bare.thinkLevels)
        assertTrue(bare.canComplete)
    }

    companion object {
        const val CHAT_OK = """{"model":"gpt-oss:20b","message":{"role":"assistant","content":"{\"ok\":true}","thinking":"hmm"},"done":true,"done_reason":"stop","prompt_eval_count":120,"prompt_eval_cached_count":0,"eval_count":30}"""

        const val GPT_OSS_SHOW = """{"capabilities":["completion","tools","thinking"],"thinking":{"values":["low","medium","high"],"default":"medium"},"model_info":{"general.architecture":"gptoss","gptoss.context_length":131072,"gptoss.rope.scaling.original_context_length":4096},"details":{"family":"gptoss"}}"""

        const val LLAMA_SHOW = """{"capabilities":["completion","tools"],"thinking":{"values":[false],"default":false},"model_info":{"general.architecture":"llama","llama.context_length":131072}}"""

        const val GLM_SHOW = """{"capabilities":["completion","tools","thinking"],"thinking":{"values":[false,true],"default":true},"model_info":{"general.architecture":"glm4moelite","glm4moelite.context_length":202752}}"""

        const val TAGS = """{"models":[{"name":"llama3.2:3b","model":"llama3.2:3b"},{"name":"gpt-oss:20b","model":"gpt-oss:20b"}]}"""
    }
}
