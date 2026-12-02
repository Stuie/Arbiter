package ie.stu.arbiter.llm

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.LlmAuthException
import ie.stu.arbiter.project.LlmBackend
import ie.stu.arbiter.project.LlmConfig
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LlmClientsTest {

    private val server = MockHttp()

    private fun create(config: LlmConfig, env: Map<String, String> = emptyMap()) =
        LlmClients.create(config, env::get, server.engine)

    @Test
    fun `ollama defaults`() = runTest {
        val llm = LlmClients.create(LlmConfig())
        assertIs<OllamaClient>(llm)
        assertEquals(LlmDescriptor("ollama", LlmConfig.DEFAULT_OLLAMA_MODEL, LlmConfig.DEFAULT_OLLAMA_BASE_URL), llm.descriptor)
        llm.close()

        val custom = create(LlmConfig(model = " llama3.2:3b ", baseUrl = "http://other:1234/"))
        assertEquals(LlmDescriptor("ollama", "llama3.2:3b", "http://other:1234"), custom.descriptor)
    }

    @Test
    fun `the configured timeout reaches the client`() = kotlinx.coroutines.runBlocking {
        server.on("/api/show") { json(OllamaClientTest.GPT_OSS_SHOW) }
        server.on("/api/chat") {
            kotlinx.coroutines.delay(5_000)
            json(OllamaClientTest.CHAT_OK)
        }
        // A 1-second timeout through the config: the request fails long before the 5 s reply.
        val llm = create(LlmConfig(timeoutSeconds = 1))
        val e = assertFailsWith<ie.stu.arbiter.LlmConnectionException> { llm.complete(LlmRequest(null, "u")) }
        assertTrue(e.message!!.contains("1 s"), e.message)
    }

    @Test
    fun `ollama sends a bearer key only when api_key_env is configured`() = runTest {
        server.on("/api/tags") { json("""{"models":[]}""") }
        create(LlmConfig()).health()
        assertEquals(null, server.requests.last().header("Authorization"))

        create(LlmConfig(apiKeyEnv = "OLLAMA_API_KEY"), mapOf("OLLAMA_API_KEY" to "k1")).health()
        assertEquals("Bearer k1", server.requests.last().header("Authorization"))

        assertFailsWith<LlmAuthException> { create(LlmConfig(apiKeyEnv = "OLLAMA_API_KEY")) }
    }

    @Test
    fun `openai-compatible needs a model and reads OPENAI_API_KEY only for OpenAI's own API`() = runTest {
        val noModel = assertFailsWith<ConfigException> { create(LlmConfig(backend = LlmBackend.OPENAI_COMPATIBLE)) }
        assertTrue(noModel.message!!.contains("llm.model"))

        val missingKey = assertFailsWith<LlmAuthException> {
            create(LlmConfig(backend = LlmBackend.OPENAI_COMPATIBLE, model = "gpt-test"))
        }
        assertTrue(missingKey.message!!.contains("OPENAI_API_KEY"))

        val openAi = create(LlmConfig(backend = LlmBackend.OPENAI_COMPATIBLE, model = "gpt-test"), mapOf("OPENAI_API_KEY" to "sk-1"))
        assertEquals(LlmDescriptor("openai-compatible", "gpt-test", OpenAiCompatibleClient.DEFAULT_BASE_URL), openAi.descriptor)
        server.on("/models") { json("""{"data":[]}""") }
        openAi.health()
        assertEquals("Bearer sk-1", server.requests.last().header("Authorization"))

        // Another server never receives the OpenAI key unless api_key_env says so.
        val local = create(
            LlmConfig(backend = LlmBackend.OPENAI_COMPATIBLE, model = "qwen", baseUrl = "http://localhost:1234/v1"),
            mapOf("OPENAI_API_KEY" to "sk-1"),
        )
        local.health()
        assertEquals(null, server.requests.last().header("Authorization"))

        val router = create(
            LlmConfig(backend = LlmBackend.OPENAI_COMPATIBLE, model = "m", baseUrl = "https://openrouter.ai/api/v1", apiKeyEnv = "OPENROUTER_API_KEY"),
            mapOf("OPENROUTER_API_KEY" to "or-1", "OPENAI_API_KEY" to "sk-1"),
        )
        router.health()
        assertEquals("Bearer or-1", server.requests.last().header("Authorization"))
    }

    @Test
    fun `anthropic defaults to claude-opus-5-5 and needs its key`() {
        val missing = assertFailsWith<LlmAuthException> { create(LlmConfig(backend = LlmBackend.ANTHROPIC)) }
        assertTrue(missing.message!!.contains("ANTHROPIC_API_KEY"))

        val llm = create(LlmConfig(backend = LlmBackend.ANTHROPIC), mapOf("ANTHROPIC_API_KEY" to "sk-ant-1"))
        assertEquals(LlmDescriptor("anthropic", "claude-opus-5-5", "https://api.anthropic.com"), llm.descriptor)

        val custom = create(LlmConfig(backend = LlmBackend.ANTHROPIC, apiKeyEnv = "MY_KEY", model = "claude-sonnet-5-5"), mapOf("MY_KEY" to "x"))
        assertEquals("claude-sonnet-5-5", custom.descriptor.model)

        val proxyWithoutEnv = assertFailsWith<ConfigException> {
            create(LlmConfig(backend = LlmBackend.ANTHROPIC, baseUrl = "https://proxy.example"), mapOf("ANTHROPIC_API_KEY" to "sk-ant-1"))
        }
        assertTrue(proxyWithoutEnv.message!!.contains("api_key_env"))
    }

    @Test
    fun `a blank key variable counts as unset`() {
        val e = assertFailsWith<LlmAuthException> {
            create(LlmConfig(backend = LlmBackend.ANTHROPIC, apiKeyEnv = "EMPTY_KEY"), mapOf("EMPTY_KEY" to "   "))
        }
        assertTrue(e.message!!.contains("EMPTY_KEY"))
    }

    @Test
    fun `bad URLs and timeouts are configuration errors`() {
        assertFailsWith<ConfigException> { create(LlmConfig(baseUrl = "localhost:11434")) }
        assertFailsWith<ConfigException> { create(LlmConfig(baseUrl = "ftp://host")) }
        assertFailsWith<ConfigException> { create(LlmConfig(timeoutSeconds = 0)) }
        assertFailsWith<ConfigException> { create(LlmConfig(backend = LlmBackend.ANTHROPIC, apiKeyEnv = " "), mapOf(" " to "x")) }
    }
}
