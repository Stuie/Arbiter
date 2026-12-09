package ie.stu.arbiter.eval

import com.charleskorn.kaml.EmptyYamlDocumentException
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlException
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlNull
import com.charleskorn.kaml.YamlScalar
import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationStatus

/**
 * Parses an eval case's `expected.yaml` (decision 0701). Pure: no file access.
 *
 * The file is a map from contract path to the acceptable verdicts, in one of three forms:
 * ```yaml
 * "must_occur[0]": satisfied                      # one status
 * "must_achieve[0]": [satisfied, partial]         # several; the first is preferred
 * "must_occur[4]":                                # a map with metadata
 *   expect: not_found                             #   required: a status or a list
 *   tags: [trap]                                  #   optional: a tag or a list
 *   why: The pool of tears is Chapter II.         #   optional
 *   quote: "…"                                    #   optional: a passage or a list (must be in the text)
 *   absent: [pool, swim]                          #   optional: a word or a list (must not be in the text)
 * ```
 * Statuses are `satisfied`, `partial`, `not_found`, `violated`, case-insensitively, with `-` or a space allowed
 * for `_`. `error` is never acceptable.
 *
 * In a book case (decision 0707) every key is scoped: `book/<path>` for a result of the Book section,
 * `<chapter>/<path>` for a result of a chapter (`3/must_occur[0]`, `3/book.canon[0]`). The scope is everything
 * before the first `/`.
 */
object ExpectedVerdictsParser {

    private val ENTRY_KEYS = setOf("expect", "tags", "why", "quote", "absent")

    /**
     * Parses [text]. An empty document yields an empty list.
     *
     * @param file display name of the file, used in error messages.
     * @param scoped true for a book case, whose keys are `scope/path`.
     * @throws ConfigException for malformed YAML, unknown statuses or keys, `error` as a status, duplicate paths,
     *   an entry without statuses, or (with [scoped]) a key without a scope. The message names the file and line.
     */
    fun parse(text: String, file: String = EvalCorpus.EXPECTED_FILE, scoped: Boolean = false): List<ExpectedVerdict> {
        val root = try {
            Yaml.default.parseToYamlNode(text)
        } catch (e: EmptyYamlDocumentException) {
            return emptyList()
        } catch (e: YamlException) {
            throw ConfigException("$file, line ${e.line}: ${e.message?.substringBefore('\n')}", file, e.line, e)
        }
        if (root is YamlNull) return emptyList()
        if (root !is YamlMap) {
            throw problem(file, root, "expected a map from contract path to expected status")
        }
        val seen = HashSet<String>()
        return root.entries.map { (key, value) ->
            val written = key.content.trim()
            if (written.isEmpty()) throw problem(file, key, "empty contract path")
            val (scope, path) = if (scoped) split(file, key, written) else null to written
            val normalized = if (scope == null) path else "$scope/$path"
            if (!seen.add(normalized)) throw problem(file, key, "contract path '$normalized' is listed twice")
            entry(file, path, key, value).copy(scope = scope)
        }
    }

    /** `3/must_occur[0]` → (`3`, `must_occur[0]`); `Book/canon[0]` → (`book`, `canon[0]`). */
    private fun split(file: String, node: YamlNode, key: String): Pair<String, String> {
        val slash = key.indexOf('/')
        val scope = if (slash < 0) "" else key.substring(0, slash).trim()
        val path = if (slash < 0) "" else key.substring(slash + 1).trim()
        if (scope.isEmpty() || path.isEmpty()) {
            throw problem(
                file, node,
                "'$key' needs a scope in a book case: 'book/<path>' for the Book section, or '<chapter>/<path>' " +
                    "for a chapter (its number, id or title)",
            )
        }
        return (if (scope.equals(ExpectedVerdict.BOOK_SCOPE, ignoreCase = true)) ExpectedVerdict.BOOK_SCOPE else scope) to path
    }

    /** Parses one status name (`satisfied`, `partial`, `not_found`, `violated`), or null if it is not one. */
    fun parseStatus(name: String): VerificationStatus? {
        val normalized = name.trim().uppercase().replace('-', '_').replace(' ', '_')
        return VerificationStatus.entries.firstOrNull { it.name == normalized }
    }

    private fun entry(file: String, path: String, key: YamlNode, value: YamlNode): ExpectedVerdict {
        val line = key.location.line
        return when (value) {
            is YamlScalar, is YamlList -> verdict(file, path, value, line)
            is YamlMap -> {
                for ((k, _) in value.entries) {
                    if (k.content !in ENTRY_KEYS) {
                        throw problem(
                            file, k,
                            "unknown key '${k.content}' for '$path'; valid keys: ${ENTRY_KEYS.sorted().joinToString(", ")}",
                        )
                    }
                }
                val expect = value.get<YamlNode>("expect")
                    ?: throw problem(file, value, "'$path' has no 'expect:' (the acceptable statuses)")
                verdict(file, path, expect, line).copy(
                    tags = strings(file, path, "tags", value.get<YamlNode>("tags")),
                    why = value.get<YamlNode>("why")?.let { single(file, path, "why", it) },
                    quotes = strings(file, path, "quote", value.get<YamlNode>("quote")),
                    absent = strings(file, path, "absent", value.get<YamlNode>("absent")),
                )
            }
            else -> throw problem(file, value, "'$path' needs a status, a list of statuses or a map with 'expect:'")
        }
    }

    private fun verdict(file: String, path: String, node: YamlNode, line: Int): ExpectedVerdict {
        val names = strings(file, path, "expect", node)
        if (names.isEmpty()) throw problem(file, node, "'$path' lists no acceptable status")
        val statuses = names.map { name ->
            val status = parseStatus(name)
                ?: throw problem(file, node, "'$path': unknown status '$name' (use satisfied, partial, not_found or violated)")
            if (status == VerificationStatus.ERROR || status == VerificationStatus.SKIPPED) {
                throw problem(file, node, "'$path': '${name.trim().lowercase()}' is never an acceptable verdict")
            }
            status
        }
        if (statuses.distinct().size != statuses.size) throw problem(file, node, "'$path' lists a status twice")
        return ExpectedVerdict(ContractPath(path), statuses, line = line)
    }

    private fun strings(file: String, path: String, key: String, node: YamlNode?): List<String> = when (node) {
        null, is YamlNull -> emptyList()
        is YamlScalar -> listOf(node.content)
        is YamlList -> node.items.map { single(file, path, key, it) }
        else -> throw problem(file, node, "'$path': '$key' must be a value or a list of values")
    }

    private fun single(file: String, path: String, key: String, node: YamlNode): String =
        (node as? YamlScalar)?.content ?: throw problem(file, node, "'$path': each '$key' must be a single value")

    private fun problem(file: String, node: YamlNode, message: String): ConfigException {
        val line = node.location.line
        return ConfigException("$file, line $line: $message", file, line)
    }
}
