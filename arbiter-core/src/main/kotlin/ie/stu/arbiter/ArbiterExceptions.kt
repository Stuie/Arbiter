package ie.stu.arbiter

/**
 * Base exception for all Arbiter errors.
 *
 * The hierarchy is sealed so front ends can map every failure exhaustively (the CLI maps them to exit codes,
 * see plan §5). Messages are written for the author: complete sentences, no stack-trace jargon, safe to print.
 * Messages must never contain API keys or other secrets.
 *
 * Error-handling policy shared by all workstreams:
 * - **Backend unavailable** ([isBackendUnavailable]: [LlmConnectionException], [LlmAuthException],
 *   [ModelNotFoundException]) ends a verification run: the verifier emits
 *   `VerificationEvent.Failed` with a partial report. CLI exit code 3.
 * - **Per-request problems** ([LlmResponseException] including [LlmOutputTruncatedException], and
 *   [ContextWindowExceededException]) become `VerificationStatus.ERROR` results for the affected contracts;
 *   the run continues.
 * - **Input problems** ([ConfigException], [SourceException], [FileReadException], [ContractParseException])
 *   are raised before verification starts. CLI exit code 2.
 */
sealed class ArbiterException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

/**
 * Thrown when the LLM backend cannot be reached: connection refused, DNS failure, timeout, or a 5xx/429
 * response that persisted after the client's retries.
 */
class LlmConnectionException(
    message: String = "Failed to connect to LLM backend",
    cause: Throwable? = null
) : ArbiterException(message, cause)

/**
 * Thrown when the LLM returned something unusable: a non-success status that is not a connection problem,
 * a body that cannot be decoded, or (in the verifier) a reply that does not match the requested schema.
 *
 * Open so that [LlmOutputTruncatedException] can refine it; catching this type also catches truncation.
 */
open class LlmResponseException(
    message: String = "Invalid response from LLM",
    cause: Throwable? = null
) : ArbiterException(message, cause)

/**
 * Thrown by an [ie.stu.arbiter.llm.LlmClient] when the model stopped because it hit the output-token limit
 * (Ollama `done_reason == "length"`, OpenAI `finish_reason == "length"`, Anthropic `stop_reason == "max_tokens"`).
 *
 * Clients throw this instead of returning a truncated reply, so a verifier can never mistake partial JSON for
 * an answer. The verifier may retry once with a larger `LlmOptions.maxOutputTokens`.
 *
 * @property partialText the text produced before the limit, if any (for diagnostics only).
 * @property outputTokens tokens generated before stopping, if the backend reported it.
 * @property promptTokens prompt tokens the backend reported for the call, if any (so the run's token totals
 *   include truncated calls).
 */
class LlmOutputTruncatedException(
    message: String = "The model ran out of output tokens before finishing its answer",
    val partialText: String? = null,
    val outputTokens: Int? = null,
    cause: Throwable? = null,
    val promptTokens: Int? = null,
) : LlmResponseException(message, cause)

/**
 * Thrown when the configured model is not available on the backend (Ollama: not pulled; cloud: unknown id).
 *
 * @property model the model name that was requested.
 * @property backend the backend name, e.g. `ollama`.
 */
class ModelNotFoundException(
    val model: String,
    val backend: String,
    message: String = "Model '$model' is not available on the $backend backend",
    cause: Throwable? = null
) : ArbiterException(message, cause)

/**
 * Thrown when a cloud backend rejects the credentials (HTTP 401/403), or when the environment variable that
 * should hold the API key is unset or empty. The message names the variable, never its value.
 */
class LlmAuthException(
    message: String = "The LLM backend rejected the API key",
    cause: Throwable? = null
) : ArbiterException(message, cause)

/**
 * Thrown when a prompt (plus its output budget) cannot fit in the model's context window, so sending it would
 * silently truncate the chapter (plan finding F01).
 *
 * @property requiredTokens estimated tokens needed (prompt + output budget).
 * @property availableTokens the largest context the model/backend allows.
 */
class ContextWindowExceededException(
    val requiredTokens: Int,
    val availableTokens: Int,
    message: String = "The prompt needs about $requiredTokens tokens but the model's context window holds " +
        "$availableTokens",
    cause: Throwable? = null
) : ArbiterException(message, cause)

/**
 * Thrown when a contracts file cannot be parsed at all.
 *
 * Note: `ContractSource` implementations report per-file problems as `ContractWarning`s with
 * `Severity.ERROR` rather than throwing (see `ContractSource`). Parsers called directly may throw this.
 *
 * @property file the contracts file, if known.
 * @property line 1-based line of the problem, if known.
 */
class ContractParseException(
    message: String = "Failed to parse contracts YAML",
    cause: Throwable? = null,
    val file: String? = null,
    val line: Int? = null
) : ArbiterException(message, cause)

/**
 * Thrown when a required file cannot be read (missing, permission denied, I/O error, invalid encoding).
 *
 * @property path the file that could not be read, as given by the caller.
 */
class FileReadException(
    val path: String,
    cause: Throwable? = null
) : ArbiterException("Failed to read file: $path", cause)

/**
 * Thrown for invalid configuration: a malformed or semantically invalid `arbiter.yaml`, an unsupported
 * source type or backend, or conflicting CLI overrides.
 *
 * @property file the configuration file, if the problem is in one.
 * @property line 1-based line of the problem, if known.
 */
class ConfigException(
    message: String,
    val file: String? = null,
    val line: Int? = null,
    cause: Throwable? = null
) : ArbiterException(message, cause)

/**
 * Thrown when a manuscript source cannot provide what was asked: an unknown chapter id, an ambiguous or
 * missing Neo book, a library or manuscript whose structure cannot be understood. Plain I/O failures on a
 * single file use [FileReadException] instead.
 */
class SourceException(
    message: String,
    cause: Throwable? = null
) : ArbiterException(message, cause)

/**
 * True for failures that make the LLM backend unusable for the rest of a run (CLI exit code 3):
 * [LlmConnectionException], [LlmAuthException] and [ModelNotFoundException].
 *
 * A verifier that catches one of these stops the run and emits `VerificationEvent.Failed`; any other
 * [ArbiterException] raised by an LLM call becomes an `ERROR` result for the affected contracts.
 */
val ArbiterException.isBackendUnavailable: Boolean
    get() = this is LlmConnectionException || this is LlmAuthException || this is ModelNotFoundException
