package ie.stu.arbiter.contracts

import com.charleskorn.kaml.EmptyYamlDocumentException
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlException
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlNull
import com.charleskorn.kaml.YamlScalar
import com.charleskorn.kaml.YamlTaggedNode
import ie.stu.arbiter.ContractParseException
import ie.stu.arbiter.book.BookSyntax
import ie.stu.arbiter.model.Comparison
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractFormat
import ie.stu.arbiter.model.ContractOrigin
import ie.stu.arbiter.model.ContractPath

/**
 * Parses YAML contract files (the `contracts.yaml` format from CLAUDE.md).
 *
 * Every non-empty leaf string under a category key is one contract. Paths (decision 0300):
 * - the category's canonical key, then one segment per map key (normalized by [ContractKeys.segment]) and
 *   `[index]` per list item, so `must_occur[1]`, `must_occur[1].beat`, `must_establish.protagonist[0].name`;
 * - every list item carries its index, so items of a list of maps can never share a path (finding F06).
 *
 * Top-level keys (decision 0301):
 * - category keys match case- and punctuation-insensitively (`must_not`, `Must Not`, `must-not`);
 * - `chapter` is the file's [ChapterDeclaration]; `title`, `meta` and `notes` are ignored;
 * - `book: true` makes the file a book file, read by [BookFileReader] (decision 1001); `book: false` is ignored;
 * - any other key is skipped with a [Severity.WARNING] and a did-you-mean suggestion (finding F11; there is no
 *   fallback category).
 *
 * Empty leaves (null or blank) are skipped with a WARNING; a category with no contracts at all gets an INFO.
 * Each contract's [ContractOrigin] records the file and the 1-based line of its value.
 */
object YamlContractParser {

    private val yaml = Yaml.default

    /**
     * Parses [yamlContent] and returns just the contracts, dropping warnings. Prefer [read], which never throws and
     * keeps the warnings.
     *
     * @param yamlContent the raw YAML.
     * @param file display path of the file, recorded in each contract's origin and in errors.
     * @return the contracts in document order (empty for a blank document).
     * @throws ContractParseException if the YAML is malformed or is not a map of categories.
     */
    fun parse(yamlContent: String, file: String? = null): List<Contract> {
        val where = if (file != null) " in $file" else ""
        val root = try {
            parseRoot(yamlContent)
        } catch (e: YamlException) {
            throw ContractParseException(
                "Failed to parse contracts YAML$where, line ${e.line}: ${e.message}", e, file, e.line,
            )
        } catch (e: Exception) {
            throw ContractParseException("Failed to parse contracts YAML$where: ${e.message}", e, file)
        }
        val content = interpret(root, file)
        if (!content.usable) {
            val error = content.errors.first()
            throw ContractParseException("${error.message}$where", null, file, error.line)
        }
        return content.contracts
    }

    /**
     * Reads a YAML contract file without throwing: malformed YAML becomes an unusable [ContractFileContent] with a
     * [Severity.ERROR] warning (and a best-effort [ContractFileContent.chapter] from a `chapter:` line).
     *
     * @param text the raw YAML.
     * @param file display path of the file, recorded in origins and warnings.
     */
    fun read(text: String, file: String? = null): ContractFileContent {
        val root = try {
            parseRoot(text)
        } catch (e: YamlException) {
            val warning = ContractWarning("Malformed YAML: ${e.message}", Severity.ERROR, file, e.line)
            return ContractFileContent.failure(warning, ContractFiles.sniffChapter(text, markdown = false), ContractFiles.sniffBook(text, markdown = false))
        } catch (e: Exception) {
            val warning = ContractWarning("Malformed YAML: ${e.message ?: e::class.simpleName}", Severity.ERROR, file)
            return ContractFileContent.failure(warning, ContractFiles.sniffChapter(text, markdown = false), ContractFiles.sniffBook(text, markdown = false))
        }
        return interpret(root, file)
    }

    /** The document's root node, or null for an empty document. */
    internal fun parseRoot(text: String): YamlNode? {
        if (text.isBlank()) return null
        return try {
            unwrap(yaml.parseToYamlNode(text.removePrefix("﻿")))
        } catch (e: EmptyYamlDocumentException) {
            null
        }
    }

    private fun interpret(root: YamlNode?, file: String?): ContractFileContent {
        if (root == null || root is YamlNull) return ContractFileContent.EMPTY
        if (root !is YamlMap) {
            val warning = ContractWarning(
                "A contracts file must be a map of categories (must_establish:, must_occur:, ...) but this one is " +
                    "${describe(root)}",
                Severity.ERROR,
                file,
                root.location.line,
            )
            return ContractFileContent.failure(warning)
        }
        val book = root.entries.entries.firstOrNull { BookFileReader.isBookKey(it.key.content) }
        if (book != null && BookFileReader.isTrue(book.value)) return BookFileReader.yaml(root, file)
        val builder = Builder(file)
        var chapter: ChapterDeclaration? = null
        for ((keyNode, value) in root.entries) {
            val key = keyNode.content
            val category = ContractKeys.category(key)
            when {
                BookFileReader.isBookKey(key) -> Unit
                category != null -> builder.category(category, key, keyNode.location.line, unwrap(value))
                ContractKeys.isChapterKey(key) -> chapter = builder.declaration(unwrap(value), keyNode.location.line)
                ContractKeys.isReserved(key) -> Unit
                else -> builder.warn(
                    ContractKeys.unknownNameMessage("top-level key", key), Severity.WARNING, keyNode.location.line,
                )
            }
        }
        val (contracts, duplicates) = ContractMerger.dedupe(builder.contracts)
        return ContractFileContent(chapter, contracts, builder.warnings + duplicates)
    }

    /** Collects contracts and warnings while walking one document. */
    private class Builder(private val file: String?) {
        val contracts = ArrayList<Contract>()
        val warnings = ArrayList<ContractWarning>()

        fun warn(message: String, severity: Severity, line: Int?) {
            warnings += ContractWarning(message, severity, file, line)
        }

        fun category(category: ContractCategory, key: String, line: Int, value: YamlNode) {
            if (category == ContractCategory.ACROSS) {
                warn(ComparisonSyntax.ACROSS_IN_CHAPTER, Severity.WARNING, line)
                return
            }
            if (isEmpty(value)) {
                warn("'$key' has no contracts", Severity.INFO, line)
                return
            }
            extract(value, category.key, category)
        }

        fun declaration(value: YamlNode, line: Int): ChapterDeclaration? {
            if (value is YamlScalar && value.content.isNotBlank()) {
                return ChapterDeclaration(value.content.trim(), value.location.line)
            }
            val problem = if (isEmpty(value)) "is empty" else "must be a single chapter id, order number or title"
            warn("'chapter:' $problem; the file declares no chapter", Severity.WARNING, line)
            return null
        }

        private fun extract(node: YamlNode, path: String, category: ContractCategory) {
            when (node) {
                is YamlScalar -> leaf(node, path, category)
                is YamlNull -> warn("Empty contract '$path' ignored", Severity.WARNING, node.location.line)
                is YamlTaggedNode -> extract(unwrap(node), path, category)
                is YamlMap -> {
                    if (comparison(node, path, category)) return
                    if (node.entries.isEmpty()) warn("Empty map '$path' ignored", Severity.WARNING, node.location.line)
                    for ((key, value) in node.entries) {
                        extract(value, "$path.${ContractKeys.segment(key.content)}", category)
                    }
                }
                is YamlList -> {
                    if (node.items.isEmpty()) warn("Empty list '$path' ignored", Severity.WARNING, node.location.line)
                    node.items.forEachIndexed { index, item -> extract(item, "$path[$index]", category) }
                }
            }
        }

        /**
         * A contract compared with other chapters (decision 1010): a map with `text` and at least one of `see`, `ask`
         * and `decide`. Returns false, changing nothing, for any other map (its keys stay path segments).
         */
        private fun comparison(node: YamlMap, path: String, category: ContractCategory): Boolean {
            val keys = node.entries.keys.associateBy { it.content.trim().lowercase() }
            val text = keys["text"] ?: return false
            if (keys.keys.none { ComparisonSyntax.isKey(it) }) return false
            fun value(key: String): String? {
                val keyNode = keys[key] ?: return null
                return when (val v = unwrap(node.get<YamlNode>(keyNode.content)!!)) {
                    is YamlScalar -> v.content.trim()
                    is YamlList -> BookSyntax.joinList(v.items.mapNotNull { (unwrap(it) as? YamlScalar)?.content })
                    else -> null
                }?.takeIf { it.isNotEmpty() }
            }
            for ((key, keyNode) in keys) {
                if (key != "text" && !ComparisonSyntax.isKey(key)) {
                    warn("Unknown option '${keyNode.content}' of '$path' ignored; options are text, see, ask and decide", Severity.WARNING, keyNode.location.line)
                }
            }
            val see = value("see")
            val ask = value("ask")
            val decide = value("decide")
            if (see == null && (ask != null || decide != null)) warn(ComparisonSyntax.QUESTIONS_WITHOUT_SEE, Severity.WARNING, text.location.line)
            val textNode = unwrap(node.get<YamlNode>(text.content)!!)
            if (textNode !is YamlScalar) {
                warn("Contract '$path' has no 'text'; ignored", Severity.WARNING, node.location.line)
                return true
            }
            leaf(textNode, path, category, see?.let { ComparisonSyntax.of(it, ask, decide) })
            return true
        }

        private fun leaf(node: YamlScalar, path: String, category: ContractCategory, comparison: Comparison? = null) {
            val description = node.content.trim()
            if (description.isEmpty()) {
                warn("Empty contract '$path' ignored", Severity.WARNING, node.location.line)
                return
            }
            contracts += Contract(
                path = ContractPath(path),
                description = description,
                category = category,
                origin = ContractOrigin(ContractFormat.YAML, file, node.location.line),
                comparison = comparison,
            )
        }
    }

    private fun unwrap(node: YamlNode): YamlNode = if (node is YamlTaggedNode) unwrap(node.innerNode) else node

    private fun isEmpty(node: YamlNode): Boolean = when (val n = unwrap(node)) {
        is YamlNull -> true
        is YamlScalar -> n.content.isBlank()
        is YamlList -> n.items.isEmpty()
        is YamlMap -> n.entries.isEmpty()
        else -> false
    }

    private fun describe(node: YamlNode): String = when (node) {
        is YamlList -> "a list"
        is YamlScalar -> "a single value"
        else -> "not a map"
    }
}
