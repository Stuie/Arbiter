package ie.stu.arbiter.llm

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.project.LlmBackend
import ie.stu.arbiter.project.LlmConfig

/**
 * Factory for [LlmClient]s. The LLM workstream owns this body; the signature is frozen.
 */
object LlmClients {
    /**
     * Creates the client for [config], applying backend defaults for a null model/base URL/API-key variable and
     * using [LlmConfig.timeoutSeconds] as the request timeout. Creating a client does no network I/O; call
     * [LlmClient.health] to check the backend.
     *
     * @throws ConfigException if the backend is unsupported or the configuration is unusable.
     * @throws ie.stu.arbiter.LlmAuthException if a cloud backend's API-key variable is unset or empty.
     *
     * Phase 1 stand-in: supports only [LlmBackend.OLLAMA], via the v1-derived `/api/generate` [OllamaClient].
     */
    fun create(config: LlmConfig): LlmClient = when (config.backend) {
        LlmBackend.OLLAMA -> OllamaClient(
            baseUrl = (config.baseUrl ?: LlmConfig.DEFAULT_OLLAMA_BASE_URL).trimEnd('/'),
            model = config.model ?: LlmConfig.DEFAULT_OLLAMA_MODEL,
            timeoutMillis = config.timeoutSeconds * 1000,
        )
        else -> throw ConfigException("The '${config.backend.key}' LLM backend is not supported yet")
    }
}
