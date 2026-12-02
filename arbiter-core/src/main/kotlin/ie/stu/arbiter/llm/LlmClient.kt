package ie.stu.arbiter.llm

/**
 * Abstraction for LLM backends.
 *
 * This interface allows Arbiter to work with different LLM providers
 * (Ollama, Claude, OpenAI, etc.) without changing the verification logic.
 */
interface LlmClient {
    /**
     * Generate a completion for the given prompt.
     *
     * @param prompt The prompt to send to the LLM
     * @return The generated text response
     */
    suspend fun generate(prompt: String): String

    /**
     * Check if the LLM backend is available and responding.
     *
     * @return true if the backend is available, false otherwise
     */
    suspend fun isAvailable(): Boolean

    /**
     * Close any resources held by the client (HTTP connections, etc.)
     */
    suspend fun close()
}
