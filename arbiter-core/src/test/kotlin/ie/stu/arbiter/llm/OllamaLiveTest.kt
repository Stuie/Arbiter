package ie.stu.arbiter.llm

import ie.stu.arbiter.project.LlmConfig
import ie.stu.arbiter.testing.TestChapters
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Live check against the local Ollama server and gpt-oss:20b (plan §2.10). Runs only with
 * `./gradlew test -Parbiter.liveLlm=true`; makes one health check and one short structured request.
 */
@EnabledIfSystemProperty(named = "arbiter.liveLlm", matches = "true")
class OllamaLiveTest {

    @Test
    fun `gpt-oss answers a structured request with reasoning and an auto-sized window`() = runBlocking {
        val llm = LlmClients.create(LlmConfig())
        try {
            val health = llm.health()
            assertTrue(health.isReady, "Ollama with ${LlmConfig.DEFAULT_OLLAMA_MODEL} must be available: ${health.message}")
            assertEquals(true, health.supportsReasoning)
            assertTrue((health.modelContextLength ?: 0) >= 8192)

            val schema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("status") {
                        put("type", "string")
                        putJsonArray("enum") { listOf("satisfied", "not_found").forEach { add(JsonPrimitive(it)) } }
                    }
                    putJsonObject("evidence") { put("type", "string") }
                }
                putJsonArray("required") {
                    add(JsonPrimitive("status"))
                    add(JsonPrimitive("evidence"))
                }
            }
            val request = LlmRequest(
                system = "You check whether a passage satisfies a requirement. Answer only with JSON.",
                user = "Passage:\n${TestChapters.SAMPLE_TEXT}\n\nRequirement: the protagonist's name is introduced.\n" +
                    "Give status and a short verbatim evidence quote.",
                options = LlmOptions(maxOutputTokens = 2048, reasoning = ReasoningEffort.LOW),
                responseSchema = schema,
            )
            val response = llm.complete(request)

            val answer = Json.parseToJsonElement(response.text).jsonObject
            assertTrue(answer["status"]!!.jsonPrimitive.content in setOf("satisfied", "not_found"))
            assertEquals(LlmResponse.FINISH_STOP, response.finishReason)
            assertEquals(emptyList(), response.warnings)
            val promptTokens = response.promptTokens!!
            assertTrue(promptTokens > 0)
            assertTrue(
                ConservativeTokenEstimator.estimatePrompt(request) >= promptTokens,
                "the estimate must not undercount the real prompt ($promptTokens tokens)",
            )
        } finally {
            llm.close()
        }
    }
}
