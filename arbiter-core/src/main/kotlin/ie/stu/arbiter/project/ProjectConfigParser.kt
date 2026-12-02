package ie.stu.arbiter.project

import com.charleskorn.kaml.EmptyYamlDocumentException
import com.charleskorn.kaml.InvalidPropertyValueException
import com.charleskorn.kaml.PolymorphismStyle
import com.charleskorn.kaml.UnknownPropertyException
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import com.charleskorn.kaml.YamlException
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import ie.stu.arbiter.ConfigException
import kotlinx.serialization.SerializationException
import org.jsoup.select.Selector
import java.net.URI

/**
 * Parses and validates `arbiter.yaml` text (plan §3). Pure: no file or environment access.
 *
 * Parsing is strict: unknown keys are errors (typos would otherwise be silently ignored), enum values are
 * case-sensitive, and ingest rules are selected by their `type` key. After decoding, values are checked
 * (paths non-blank, regexes compile, CSS selectors parse, numbers in range, option combinations make sense);
 * all semantic problems are reported together in one [ConfigException].
 */
object ProjectConfigParser {

    private val yaml = Yaml(
        configuration = YamlConfiguration(
            strictMode = true,
            polymorphismStyle = PolymorphismStyle.Property,
            polymorphismPropertyName = "type",
        )
    )

    private val ENV_VAR_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

    /**
     * Parses [text] into a validated [ProjectConfig].
     *
     * @param text the YAML content; a leading byte-order mark is ignored (Windows editors write one).
     * @param file display name/path of the file, used in error messages (default `arbiter.yaml`).
     * @throws ConfigException for malformed YAML, unknown keys, missing `source`, wrong value types, or any
     *   failed semantic check. The message names the file and line where known (problems listed in file
     *   order), and the exception's [ConfigException.line] is set to the earliest problem's line.
     */
    fun parse(text: String, file: String = ProjectConfig.FILE_NAME): ProjectConfig {
        val root: YamlNode = try {
            yaml.parseToYamlNode(text.removePrefix(BOM))
        } catch (e: EmptyYamlDocumentException) {
            throw ConfigException("$file is empty: it needs at least a 'source:' section", file, null, e)
        } catch (e: YamlException) {
            throw wrap(e, file)
        }
        val config = try {
            yaml.decodeFromYamlNode(ProjectConfig.serializer(), root)
        } catch (e: YamlException) {
            throw wrap(e, file)
        } catch (e: SerializationException) {
            throw ConfigException("$file: ${e.message}", file, null, e)
        }
        val problems = validate(config, root).sortedBy { it.line ?: Int.MAX_VALUE }
        if (problems.isNotEmpty()) {
            val message = if (problems.size == 1) {
                "$file${problems[0].where()}: ${problems[0].message}"
            } else {
                "$file has ${problems.size} problems:\n" +
                    problems.joinToString("\n") { "  - line ${it.line ?: "?"}: ${it.message}" }
            }
            throw ConfigException(message, file, problems.firstNotNullOfOrNull { it.line })
        }
        return config
    }

    /**
     * The [ConfigException] for a kaml error. kaml reports an unknown key inside a section (`llm.api_key`) as an
     * [InvalidPropertyValueException] for the section, caused by the [UnknownPropertyException]; the cause chain
     * is searched so nested keys get the same messages as top-level ones (decision 0904).
     */
    private fun wrap(e: YamlException, file: String): ConfigException {
        val chain = generateSequence<Throwable>(e) { it.cause }.take(MAX_CAUSES).toList()
        val unknown = chain.filterIsInstance<UnknownPropertyException>().firstOrNull()
        val sections = chain.takeWhile { it !== unknown }.filterIsInstance<InvalidPropertyValueException>()
            .map { it.propertyName }
        val where = if (sections.isEmpty()) "" else " in '${sections.joinToString(".")}'"
        val detail = when {
            unknown != null && unknown.propertyName.lowercase().replace('-', '_') in API_KEY_NAMES ->
                "API keys are never read from $file. Put the key in an environment variable and set " +
                    "'api_key_env' to that variable's name."
            unknown != null ->
                "unknown key '${unknown.propertyName}'$where. Valid keys here: " +
                    unknown.validPropertyNames.sorted().joinToString(", ")
            else -> e.message?.substringBefore("\n") ?: e.toString()
        }
        val line = unknown?.line ?: e.line
        return ConfigException("$file, line $line: $detail", file, line, e)
    }

    private const val BOM = "\uFEFF"
    private const val MAX_CAUSES = 16

    private val API_KEY_NAMES = setOf("api_key", "apikey", "key", "token", "api_token", "secret")

    private data class Problem(val message: String, val line: Int?) {
        fun where(): String = if (line != null) ", line $line" else ""
    }

    private fun validate(config: ProjectConfig, root: YamlNode): List<Problem> {
        val problems = mutableListOf<Problem>()
        fun problem(message: String, vararg path: Any) {
            problems += Problem(message, lineOf(root, *path))
        }

        // source
        val source = config.source
        if (source.path.isBlank()) problem("source.path must not be empty", "source", "path")
        if (source.book != null && source.type != SourceType.NEO) {
            problem("source.book is only used with 'type: neo'", "source", "book")
        }
        if (source.book != null && source.book.isBlank()) problem("source.book must not be empty", "source", "book")
        val splitAllowed = source.type == SourceType.MARKDOWN || source.type == SourceType.DOCX
        if (source.split != null && !splitAllowed) {
            problem(
                "source.split is only used with 'type: markdown' or 'type: docx'" +
                    if (source.type == SourceType.FILE) " (a 'file' source is always one chapter; use " +
                        "'type: markdown' to split a file into chapters)" else "",
                "source", "split",
            )
        }
        if (source.split == SplitMode.PATTERN) {
            if (source.splitPattern.isNullOrBlank()) {
                problem("source.split_pattern is required when 'split: pattern'", "source", "split")
            }
        } else if (source.splitPattern != null) {
            problem("source.split_pattern is only used with 'split: pattern'", "source", "split_pattern")
        }
        source.splitPattern?.takeIf { it.isNotBlank() }?.let { pattern ->
            regexProblem(pattern)?.let { problem("source.split_pattern is not a valid regex: $it", "source", "split_pattern") }
        }

        // ingest
        config.ingest.rules.forEachIndexed { i, rule ->
            val at = arrayOf<Any>("ingest", "rules", i)
            val label = "ingest.rules[$i] (${ruleType(rule)})"
            when (rule) {
                is IngestRule.DropElements -> {
                    if (rule.selector.isBlank()) {
                        problem("$label: selector must not be empty", *at)
                    } else {
                        selectorProblem(rule.selector)?.let { problem("$label: invalid CSS selector: $it", *at) }
                    }
                }
                is IngestRule.DropBlocksMatching -> patternProblems(rule.pattern, label)?.let { problem(it, *at) }
                is IngestRule.Replace -> {
                    val patternProblem = patternProblems(rule.pattern, label)
                    if (patternProblem != null) {
                        problem(patternProblem, *at)
                    } else {
                        rule.replacementProblem()?.let { problem("$label: invalid 'with' replacement: $it", *at) }
                    }
                }
                is IngestRule.DropBetween -> {
                    if (rule.start.isEmpty()) problem("$label: start marker must not be empty", *at)
                    if (rule.end.isEmpty()) problem("$label: end marker must not be empty", *at)
                }
            }
        }

        // contracts
        if (config.contracts.dir.isBlank()) problem("contracts.dir must not be empty", "contracts", "dir")

        // llm
        val llm = config.llm
        if (llm.model != null && llm.model.isBlank()) problem("llm.model must not be empty", "llm", "model")
        llm.baseUrl?.let { url ->
            val ok = runCatching { URI(url) }.getOrNull()
                ?.let { (it.scheme == "http" || it.scheme == "https") && !it.host.isNullOrEmpty() } ?: false
            if (!ok) problem("llm.base_url must be an http:// or https:// URL but was '$url'", "llm", "base_url")
        }
        llm.apiKeyEnv?.let { name ->
            if (!ENV_VAR_NAME.matches(name)) {
                problem(
                    "llm.api_key_env must be the NAME of an environment variable (letters, digits, _), not a key",
                    "llm", "api_key_env",
                )
            }
        }
        llm.temperature?.let { t ->
            if (t.isNaN() || t < 0.0 || t > 2.0) problem("llm.temperature must be between 0 and 2 but was $t", "llm", "temperature")
        }
        llm.contextTokens?.let { n ->
            if (n < 1024) problem("llm.context_tokens must be 'auto' or at least 1024 but was $n", "llm", "context_tokens")
        }
        if (llm.timeoutSeconds !in 1..86_400) {
            problem("llm.timeout_seconds must be between 1 and 86400 but was ${llm.timeoutSeconds}", "llm", "timeout_seconds")
        }

        // verify
        if (config.verify.maxBatch !in 1..100) {
            problem("verify.max_batch must be between 1 and 100 but was ${config.verify.maxBatch}", "verify", "max_batch")
        }

        // cache
        if (config.cache.dir.isBlank()) problem("cache.dir must not be empty", "cache", "dir")

        return problems
    }

    private fun ruleType(rule: IngestRule): String = when (rule) {
        is IngestRule.DropElements -> "drop-elements"
        is IngestRule.DropBlocksMatching -> "drop-blocks-matching"
        is IngestRule.DropBetween -> "drop-between"
        is IngestRule.Replace -> "replace"
    }

    private fun patternProblems(pattern: String, label: String): String? = when {
        pattern.isEmpty() -> "$label: pattern must not be empty"
        else -> regexProblem(pattern)?.let { "$label: invalid regex: $it" }
    }

    private fun regexProblem(pattern: String): String? = try {
        Regex(pattern)
        null
    } catch (e: IllegalArgumentException) {
        e.message?.lineSequence()?.firstOrNull() ?: "invalid pattern"
    }

    private fun selectorProblem(selector: String): String? = try {
        Selector.evaluatorOf(selector)
        null
    } catch (e: RuntimeException) {
        e.message ?: "cannot parse '$selector'"
    }

    /** Line of the node at [path] (map keys as String, list indices as Int); falls back to the deepest parent found. */
    private fun lineOf(root: YamlNode, vararg path: Any): Int? {
        var node: YamlNode = root
        for (segment in path) {
            val next: YamlNode? = when {
                segment is String && node is YamlMap -> node.get<YamlNode>(segment)
                segment is Int && node is YamlList -> node.items.getOrNull(segment)
                else -> null
            }
            node = next ?: break
        }
        return if (node === root) null else node.location.line
    }
}
