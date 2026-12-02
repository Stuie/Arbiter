package ie.stu.arbiter.llm

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.LlmAuthException
import ie.stu.arbiter.project.LlmBackend
import ie.stu.arbiter.project.LlmConfig
import io.ktor.client.engine.HttpClientEngine

/**
 * Factory for [LlmClient]s.
 */
object LlmClients {
    /**
     * Creates the client for [config], applying backend defaults for a null model/base URL/API-key variable and
     * using [LlmConfig.timeoutSeconds] as the request timeout. Creating a client does no network I/O; call
     * [LlmClient.health] to check the backend.
     *
     * Backends:
     * - `ollama`: [OllamaClient]; model defaults to [LlmConfig.DEFAULT_OLLAMA_MODEL], base URL to
     *   [LlmConfig.DEFAULT_OLLAMA_BASE_URL]. No key unless `api_key_env` is set (then it is sent as a bearer
     *   token, for servers behind an authenticating proxy).
     * - `openai-compatible`: [OpenAiCompatibleClient]; base URL defaults to
     *   [OpenAiCompatibleClient.DEFAULT_BASE_URL]; `model` is required. The key comes from `api_key_env`, or
     *   from `OPENAI_API_KEY` when the base URL is OpenAI's own; other servers get no key unless `api_key_env`
     *   names one (decision 0409).
     * - `anthropic`: [AnthropicClient]; model defaults to [AnthropicClient.DEFAULT_MODEL]. The key comes from
     *   `api_key_env`, or from `ANTHROPIC_API_KEY` when the base URL is Anthropic's own.
     *
     * Keys are read only from the environment (decision 0010) and are never logged or put in messages.
     *
     * @throws ConfigException if the configuration is unusable (bad URL, non-positive timeout, missing model).
     * @throws LlmAuthException if the API-key variable a backend needs is unset or empty.
     */
    fun create(config: LlmConfig): LlmClient = create(config, System::getenv, engine = null)

    /** [create] with an injectable environment and HTTP engine, for tests. */
    internal fun create(config: LlmConfig, env: (String) -> String?, engine: HttpClientEngine?): LlmClient {
        if (config.timeoutSeconds <= 0) throw ConfigException("llm.timeout_seconds must be a positive number of seconds")
        val timeoutMillis = config.timeoutSeconds.coerceAtMost(Long.MAX_VALUE / 1000) * 1000
        val model = config.model?.trim()?.takeIf { it.isNotEmpty() }
        return when (config.backend) {
            LlmBackend.OLLAMA -> OllamaClient(
                baseUrl = baseUrl(config, LlmConfig.DEFAULT_OLLAMA_BASE_URL),
                model = model ?: LlmConfig.DEFAULT_OLLAMA_MODEL,
                timeoutMillis = timeoutMillis,
                engine = engine,
                apiKey = config.apiKeyEnv?.let { requireKey(it, env, "ollama") },
            )
            LlmBackend.OPENAI_COMPATIBLE -> {
                val baseUrl = baseUrl(config, OpenAiCompatibleClient.DEFAULT_BASE_URL)
                val resolvedModel = model ?: throw ConfigException(
                    "llm.model is required for the openai-compatible backend (for example the model id your server lists at $baseUrl/models)",
                )
                val keyEnv = config.apiKeyEnv
                    ?: OpenAiCompatibleClient.DEFAULT_API_KEY_ENV.takeIf { hostOf(baseUrl) == OpenAiCompatibleClient.OPENAI_HOST }
                OpenAiCompatibleClient(
                    baseUrl = baseUrl,
                    model = resolvedModel,
                    apiKey = keyEnv?.let { requireKey(it, env, "openai-compatible") },
                    apiKeyEnv = keyEnv,
                    timeoutMillis = timeoutMillis,
                    engine = engine,
                )
            }
            LlmBackend.ANTHROPIC -> {
                val baseUrl = baseUrl(config, AnthropicClient.DEFAULT_BASE_URL)
                val keyEnv = config.apiKeyEnv
                    ?: AnthropicClient.DEFAULT_API_KEY_ENV.takeIf { hostOf(baseUrl) == AnthropicClient.ANTHROPIC_HOST }
                    ?: throw ConfigException(
                        "llm.api_key_env must name the variable holding the API key when llm.base_url is not " +
                            "${AnthropicClient.DEFAULT_BASE_URL}",
                    )
                AnthropicClient(
                    baseUrl = baseUrl,
                    model = model ?: AnthropicClient.DEFAULT_MODEL,
                    apiKey = requireKey(keyEnv, env, "anthropic"),
                    apiKeyEnv = keyEnv,
                    timeoutMillis = timeoutMillis,
                    engine = engine,
                )
            }
        }
    }

    private fun baseUrl(config: LlmConfig, default: String): String = try {
        normalizeBaseUrl(config.baseUrl ?: default)
    } catch (e: IllegalArgumentException) {
        throw ConfigException("llm.base_url ${e.message}")
    }

    /** The key in environment variable [name]; never echoed. */
    private fun requireKey(name: String, env: (String) -> String?, backend: String): String {
        if (name.isBlank()) throw ConfigException("llm.api_key_env must be the name of an environment variable")
        val value = env(name)
        if (value.isNullOrBlank()) {
            throw LlmAuthException(
                "The $backend backend needs an API key, but the environment variable $name is not set. " +
                    "Set it to your key (Arbiter reads keys only from the environment).",
            )
        }
        return value.trim()
    }
}
