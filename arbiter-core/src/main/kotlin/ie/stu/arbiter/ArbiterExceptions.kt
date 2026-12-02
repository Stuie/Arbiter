package ie.stu.arbiter

/**
 * Base exception for all Arbiter errors.
 */
sealed class ArbiterException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

/**
 * Thrown when unable to connect to the LLM backend.
 */
class LlmConnectionException(
    message: String = "Failed to connect to LLM backend",
    cause: Throwable? = null
) : ArbiterException(message, cause)

/**
 * Thrown when the LLM response is invalid or cannot be parsed.
 */
class LlmResponseException(
    message: String = "Invalid response from LLM",
    cause: Throwable? = null
) : ArbiterException(message, cause)

/**
 * Thrown when the contracts YAML file cannot be parsed.
 */
class ContractParseException(
    message: String = "Failed to parse contracts YAML",
    cause: Throwable? = null
) : ArbiterException(message, cause)

/**
 * Thrown when a required file cannot be read.
 */
class FileReadException(
    path: String,
    cause: Throwable? = null
) : ArbiterException("Failed to read file: $path", cause)
