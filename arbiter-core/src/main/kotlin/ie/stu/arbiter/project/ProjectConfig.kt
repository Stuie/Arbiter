package ie.stu.arbiter.project

import ie.stu.arbiter.llm.LlmOptions
import ie.stu.arbiter.llm.ReasoningEffort
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.verifier.VerificationStrategy
import ie.stu.arbiter.verifier.VerifyOptions
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.nio.file.Path

/**
 * The project configuration, parsed from `arbiter.yaml` (plan §3) by [ProjectConfigParser], or synthesized
 * in memory for legacy mode by the project loader.
 *
 * Relative paths in the config are relative to the directory containing `arbiter.yaml` (the *project
 * directory*); use the `resolve…` helpers. Every section except [source] is optional.
 *
 * @property source where the manuscript comes from (required).
 * @property ingest how source text is cleaned before verification.
 * @property contracts where contracts come from.
 * @property llm which model backend to use and how.
 * @property verify verification strategy and CLI failure threshold.
 * @property cache result cache settings.
 */
@Serializable
data class ProjectConfig(
    val source: SourceConfig,
    val ingest: IngestConfig = IngestConfig(),
    val contracts: ContractsConfig = ContractsConfig(),
    val llm: LlmConfig = LlmConfig(),
    val verify: VerifyConfig = VerifyConfig(),
    val cache: CacheConfig = CacheConfig(),
) {
    /**
     * The verifier options this config implies: strategy, batch size, cache switch, reasoning policy, and the
     * base [LlmOptions] (temperature, seed, context size) every request starts from (plan F13).
     */
    fun toVerifyOptions(): VerifyOptions = VerifyOptions(
        strategy = verify.strategy,
        maxBatchSize = verify.maxBatch,
        useCache = cache.enabled,
        reasoning = llm.reasoning.effort,
        reasoningOff = llm.reasoning == ReasoningSetting.OFF,
        llmOptions = LlmOptions(
            temperature = llm.temperature,
            seed = llm.seed,
            contextTokens = llm.contextTokens,
        ),
        recheck = verify.recheck,
    )

    companion object {
        /** The config file name looked for when walking up from the working directory. */
        const val FILE_NAME: String = "arbiter.yaml"
    }
}

/**
 * Where the manuscript comes from.
 *
 * @property type the kind of source; see [SourceType] for what [path] means for each.
 * @property path the source location, absolute or relative to the project directory.
 * @property book Neo only: the book's title (case-insensitive) or its folder id `book-xxxx`. When null and the
 *   library holds exactly one book, that book is used; otherwise the source errors listing the candidates.
 * @property split `markdown`/`docx` only: how the manuscript is split into chapters; null means
 *   [SplitMode.AUTO]. Not allowed for other source types (a `file` source is always exactly one chapter).
 * @property splitPattern regex matched (with `containsMatchIn`) against each line/paragraph to find chapter
 *   headings; required when [split] is [SplitMode.PATTERN] and not allowed otherwise.
 */
@Serializable
data class SourceConfig(
    val type: SourceType,
    val path: String,
    val book: String? = null,
    val split: SplitMode? = null,
    @SerialName("split_pattern") val splitPattern: String? = null,
) {
    /** [split] with its default applied: [SplitMode.AUTO] for markdown/docx, [SplitMode.NONE] otherwise. */
    val effectiveSplit: SplitMode
        get() = split ?: if (type == SourceType.MARKDOWN || type == SourceType.DOCX) SplitMode.AUTO else SplitMode.NONE

    /** [path] resolved against [projectDir] and normalized. */
    fun resolvePath(projectDir: Path): Path = projectDir.resolve(path).normalize()
}

/** Kinds of manuscript source (plan §3, decision 0013). */
@Serializable
enum class SourceType {
    /**
     * A Neo library (read-only). `path` is the library root: the folder that holds `library.json` and the
     * `book-<id>/` folders. `book` selects the book.
     */
    @SerialName("neo")
    NEO,

    /**
     * The per-chapter folder layout from CLAUDE.md: `path` is the chapters root, whose subfolders (`01/`,
     * `02/`, ...) each hold a `draft.md`. Chapter ids are the subfolder names (slugified if needed), ordered by
     * name. Each chapter folder may also hold its own `contracts.yaml`/`contracts.yml`/`contracts.md`.
     */
    @SerialName("folder")
    FOLDER,

    /** One `.md` or `.txt` file that is exactly one chapter (also what legacy mode uses for `draft.md`). */
    @SerialName("file")
    FILE,

    /** One Markdown or text manuscript split into chapters according to `split`. */
    @SerialName("markdown")
    MARKDOWN,

    /** One Word `.docx` manuscript split into chapters according to `split` (heading styles). */
    @SerialName("docx")
    DOCX,
}

/** How a single-file manuscript is split into chapters. */
@Serializable
enum class SplitMode {
    /** The source chooses (ING documents the rule in a decision record). */
    @SerialName("auto")
    AUTO,

    /** Each level-1 heading (`# …` / Word Heading 1) starts a chapter. */
    @SerialName("heading1")
    HEADING1,

    /** Each level-2 heading (`## …` / Word Heading 2) starts a chapter. */
    @SerialName("heading2")
    HEADING2,

    /** Each line/paragraph matching `split_pattern` starts a chapter. */
    @SerialName("pattern")
    PATTERN,

    /** The whole file is one chapter. */
    @SerialName("none")
    NONE,
}

/**
 * Where contracts come from.
 *
 * - Every `*.yaml`, `*.yml` and `*.md` file in [dir] (non-recursive) is a contract file that declares the
 *   chapter it applies to with a `chapter:` key (chapter id, order number or exact title). A missing [dir] is
 *   not an error (there are simply no contracts from it; `lint` may mention it).
 * - For `folder` sources, each chapter folder's own `contracts.yaml`/`contracts.yml`/`contracts.md` also
 *   applies to that chapter without a `chapter:` key (see `ContractSources.create`'s `source` parameter).
 * - In legacy mode a single contracts file without `chapter:` applies to the one chapter.
 *
 * @property dir contracts directory, absolute or relative to the project directory.
 * @property outlineCards whether Neo outline-card notes become [ie.stu.arbiter.model.ContractCategory.OUTLINE]
 *   contracts (decision 0006).
 */
@Serializable
data class ContractsConfig(
    val dir: String = "contracts",
    @SerialName("outline_cards") val outlineCards: Boolean = true,
) {
    /** [dir] resolved against [projectDir] and normalized. */
    fun resolveDir(projectDir: Path): Path = projectDir.resolve(dir).normalize()
}

/**
 * LLM backend settings (decision 0004). API keys are never stored here (decision 0010).
 *
 * @property backend which backend client to use.
 * @property model model name; null means the backend default (Ollama: [DEFAULT_OLLAMA_MODEL]; cloud backends:
 *   chosen by the LLM workstream and recorded in its decisions).
 * @property baseUrl backend base URL; null means the backend default (Ollama: [DEFAULT_OLLAMA_BASE_URL]).
 * @property apiKeyEnv NAME of the environment variable holding the API key; null means the backend default
 *   (`OPENAI_API_KEY` for openai-compatible, `ANTHROPIC_API_KEY` for anthropic, none for Ollama).
 * @property temperature sampling temperature; null means "do not send" (backend default). Default 1.0: at 0,
 *   reasoning models such as gpt-oss can repeat one line of reasoning until the output budget runs out, and the
 *   seed keeps runs reproducible anyway (decision 0909).
 * @property seed sampling seed; null means "do not send".
 * @property contextTokens context window to request; null (`auto` in YAML) lets the client size it per request.
 * @property timeoutSeconds per-request timeout in seconds (plan F13: must reach the HTTP client).
 * @property reasoning reasoning-effort policy; see [ReasoningSetting].
 */
@Serializable
data class LlmConfig(
    val backend: LlmBackend = LlmBackend.OLLAMA,
    val model: String? = null,
    @SerialName("base_url") val baseUrl: String? = null,
    @SerialName("api_key_env") val apiKeyEnv: String? = null,
    val temperature: Double? = 1.0,
    val seed: Int? = 42,
    @Serializable(with = AutoIntSerializer::class)
    @SerialName("context_tokens") val contextTokens: Int? = null,
    @SerialName("timeout_seconds") val timeoutSeconds: Long = 300,
    val reasoning: ReasoningSetting = ReasoningSetting.AUTO,
) {
    companion object {
        /** Default Ollama base URL. */
        const val DEFAULT_OLLAMA_BASE_URL: String = "http://127.0.0.1:11434"

        /** Default Ollama model. */
        const val DEFAULT_OLLAMA_MODEL: String = "gpt-oss:20b"
    }
}

/** LLM backends (plan §4 LLM). */
@Serializable
enum class LlmBackend(val key: String) {
    /** Local Ollama server (`/api/chat`). */
    @SerialName("ollama")
    OLLAMA("ollama"),

    /** Any OpenAI-compatible `/v1/chat/completions` server (OpenAI, OpenRouter, LM Studio, llama.cpp, vLLM). */
    @SerialName("openai-compatible")
    OPENAI_COMPATIBLE("openai-compatible"),

    /** Anthropic Messages API. */
    @SerialName("anthropic")
    ANTHROPIC("anthropic"),
}

/**
 * Reasoning-effort policy (`llm.reasoning`).
 *
 * @property effort the fixed effort for [LOW]/[MEDIUM]/[HIGH]; null for [AUTO] and [OFF].
 */
@Serializable
enum class ReasoningSetting(val effort: ReasoningEffort?) {
    /** The verifier picks per category tier (decision 0004): low for factual categories, medium for craft. */
    @SerialName("auto")
    AUTO(null),

    @SerialName("low")
    LOW(ReasoningEffort.LOW),

    @SerialName("medium")
    MEDIUM(ReasoningEffort.MEDIUM),

    @SerialName("high")
    HIGH(ReasoningEffort.HIGH),

    /** Never send a reasoning parameter; the model's own default applies. */
    @SerialName("off")
    OFF(null),
}

/**
 * Verification settings.
 *
 * @property strategy batched (default) or one contract per call.
 * @property maxBatch most contracts per LLM call in batched mode (1..100).
 * @property failOn CLI exit-code threshold; see [FailOn].
 * @property recheck read PARTIAL and VIOLATED verdicts again at the next seed, and a third time when the first two readings
 *   disagree (decision 0504).
 */
@Serializable
data class VerifyConfig(
    val strategy: VerificationStrategy = VerificationStrategy.BATCHED,
    @SerialName("max_batch") val maxBatch: Int = 12,
    @SerialName("fail_on") val failOn: FailOn = FailOn.PROBLEMS,
    val recheck: Boolean = true,
)

/** Which results make the CLI exit with code 1 (decision 0009). */
@Serializable
enum class FailOn {
    /** Never fail because of results. */
    @SerialName("never")
    NEVER,

    /** Fail on VIOLATED or ERROR. */
    @SerialName("violated")
    VIOLATED,

    /** Fail on anything not SATISFIED, including ERROR (default); SKIPPED never fails. */
    @SerialName("problems")
    PROBLEMS;

    /** True when a result with [status] reaches this threshold. */
    fun isTriggeredBy(status: VerificationStatus): Boolean = when (this) {
        NEVER -> false
        VIOLATED -> status.severity >= VerificationStatus.VIOLATED.severity
        PROBLEMS -> status.isProblem
    }
}

/**
 * Result cache settings (decision 0008).
 *
 * @property enabled whether cached results may be reused and new ones saved.
 * @property dir cache directory, absolute or relative to the project directory.
 */
@Serializable
data class CacheConfig(
    val enabled: Boolean = true,
    val dir: String = ".arbiter/cache",
) {
    /** [dir] resolved against [projectDir] and normalized. */
    fun resolveDir(projectDir: Path): Path = projectDir.resolve(dir).normalize()
}
