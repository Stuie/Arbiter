package ie.stu.arbiter.contracts

import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlNull
import com.charleskorn.kaml.YamlScalar
import com.charleskorn.kaml.YamlTaggedNode
import ie.stu.arbiter.book.BookContract
import ie.stu.arbiter.book.BookGroup
import ie.stu.arbiter.book.BookSyntax
import ie.stu.arbiter.book.BookTarget
import ie.stu.arbiter.book.ChapterSelection
import ie.stu.arbiter.book.Placement
import ie.stu.arbiter.book.TargetKind
import ie.stu.arbiter.model.Comparison
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractFormat
import ie.stu.arbiter.model.ContractOrigin
import ie.stu.arbiter.model.ContractPath

/**
 * Reads book files (decision 1001): YAML documents, and the pieces of Markdown book files that
 * [MarkdownContractParser] hands over (targets, groups, continuity). Never throws; problems become warnings.
 *
 * A book file holds, besides `book: true`:
 * - `targets`: `words`, `chapters`, `chapter_words` and `phrases` (decision 1004);
 * - `groups`: named chapter selections (decision 1002);
 * - contract categories, whose items may carry a placement (decision 1003);
 * - `continuity: state_after` (decision 1008).
 */
internal object BookFileReader {

    /** The top-level YAML key that marks a book file. */
    const val BOOK_KEY: String = "book"

    /** Book-file sections besides the categories, for messages and suggestions. */
    val SECTION_KEYS: List<String> = listOf("targets", "groups", "continuity")

    /** True when [node] (the value of `book:`) says yes. */
    fun isTrue(node: YamlNode): Boolean {
        val n = unwrap(node)
        return n is YamlScalar && n.content.trim().lowercase() in setOf("true", "yes", "on", "y")
    }

    /** True when [key] is the `book` key (compared ignoring case and punctuation). */
    fun isBookKey(key: String): Boolean = ContractKeys.squash(key) == BOOK_KEY

    /** Reads a YAML book file whose root is [root]. */
    fun yaml(root: YamlMap, file: String?): ContractFileContent {
        val reader = YamlBook(file)
        for ((keyNode, value) in root.entries) {
            val key = keyNode.content
            val line = keyNode.location.line
            val category = ContractKeys.category(key)
            when {
                isBookKey(key) -> Unit
                category != null -> reader.category(category, key, line, unwrap(value))
                ContractKeys.isChapterKey(key) -> reader.warn(CHAPTER_IN_BOOK, Severity.ERROR, line)
                ContractKeys.squash(key) == "targets" -> reader.targets(unwrap(value), line)
                ContractKeys.squash(key) == "groups" -> reader.groups(unwrap(value), line)
                ContractKeys.squash(key) == "continuity" -> reader.continuity(unwrap(value), line)
                ContractKeys.isReserved(key) -> Unit
                else -> reader.warn(unknownKey(key), Severity.WARNING, line)
            }
        }
        return reader.content()
    }

    /** The message for a `chapter:` key in a book file. */
    const val CHAPTER_IN_BOOK: String =
        "A book file applies to the whole book, so 'chapter:' is ignored; remove it, or remove 'book: true' to make " +
            "this a chapter file"

    /** A message for an unknown top-level key or section [name] of a book file. */
    fun unknownKey(name: String): String {
        val candidates = ContractKeys.CATEGORY_KEYS.filter { it != ContractCategory.OUTLINE.key } + SECTION_KEYS + ContractKeys.RESERVED_KEYS
        val suggestion = ContractKeys.suggest(name, candidates)
        return if (suggestion != null) {
            "Unknown section '$name' ignored; did you mean '$suggestion'?"
        } else {
            "Unknown section '$name' ignored. A book file holds targets, groups, continuity and the contract " +
                "categories ${ContractKeys.CATEGORY_KEYS.filter { it != ContractCategory.OUTLINE.key }.joinToString(", ")}."
        }
    }

    /** Why `see`, `ask` and `decide` are ignored on a book contract that is not under `across`. */
    const val ACROSS_ONLY: String =
        "in a book file, 'see', 'ask' and 'decide' apply only to 'across' comparisons; a placed contract is checked in each chapter on its own"

    /** Why an `across` item with a placement other than `in` is ignored. */
    const val ACROSS_SCOPE: String =
        "an 'across' comparison takes only 'in' (the chapters it compares, such as 'in: 4..24'), not a placement"

    /** The message for outline contracts in a book file. */
    const val OUTLINE_IN_BOOK: String =
        "Outline contracts belong to one chapter (they come from its outline cards), so they are ignored in a book file; " +
            "use must_occur or must_establish with a placement instead"

    /**
     * A target from a Markdown item (`words: 80,000 to 95,000`, `"suddenly": at most 10`), or a message saying
     * what is wrong.
     */
    fun markdownTarget(item: String, origin: ContractOrigin): BookSyntax.Parsed<BookTarget> {
        val text = item.trim()
        val phrase = leadingQuoted(text)
        if (phrase != null) {
            val rest = text.substring(phrase.second).trimStart()
            if (!rest.startsWith(":")) return BookSyntax.Parsed.Bad("Write a phrase limit as '\"${phrase.first}\": at most 10'")
            return phraseTarget(phrase.first, rest.substring(1), origin)
        }
        val colon = text.indexOf(':')
        if (colon <= 0) return BookSyntax.Parsed.Bad("Write a target as 'name: count', for example 'words: 80,000 to 95,000'")
        return target(text.substring(0, colon), text.substring(colon + 1), origin)
    }

    /** A target named [key] with count [value]. */
    fun target(key: String, value: String, origin: ContractOrigin): BookSyntax.Parsed<BookTarget> {
        val kind = BookSyntax.targetKind(key)
            ?: return BookSyntax.Parsed.Bad(
                "Unknown target '${key.trim()}'; targets are ${BookSyntax.TARGET_NAMES}" +
                    (ContractKeys.suggest(key, listOf("words", "chapters", "chapter words"))?.let { " (did you mean '$it'?)" } ?: "")
            )
        return when (val range = BookSyntax.range(value)) {
            is BookSyntax.Parsed.Ok -> BookSyntax.Parsed.Ok(BookTarget(kind, range.value, origin = origin))
            is BookSyntax.Parsed.Bad -> range
        }
    }

    /** A phrase limit for [phrase] with count [value]. */
    fun phraseTarget(phrase: String, value: String, origin: ContractOrigin): BookSyntax.Parsed<BookTarget> {
        if (phrase.isBlank()) return BookSyntax.Parsed.Bad("A phrase limit needs a phrase")
        if (phrase.none { it.isLetterOrDigit() }) return BookSyntax.Parsed.Bad("The phrase '$phrase' has no letters or digits to count")
        return when (val range = BookSyntax.range(value)) {
            is BookSyntax.Parsed.Ok -> BookSyntax.Parsed.Ok(BookTarget(TargetKind.PHRASE, range.value, phrase.trim(), origin))
            is BookSyntax.Parsed.Bad -> range
        }
    }

    /** A group from a Markdown item (`act 1: 1 to 8`), or a message saying what is wrong. */
    fun markdownGroup(item: String, origin: ContractOrigin): BookSyntax.Parsed<BookGroup> {
        val colon = item.indexOf(':')
        if (colon <= 0 || item.substring(colon + 1).isBlank()) {
            return BookSyntax.Parsed.Bad("Write a group as 'name: chapters', for example 'act 1: 1 to 8'")
        }
        return group(item.substring(0, colon), item.substring(colon + 1), origin)
    }

    /** A group named [name] holding [selection]. */
    fun group(name: String, selection: String, origin: ContractOrigin): BookSyntax.Parsed<BookGroup> {
        val trimmed = name.trim().trim('*', '_').trim()
        if (ChapterSelection.squash(trimmed).isEmpty()) return BookSyntax.Parsed.Bad("A group needs a name with letters or digits")
        if (selection.isBlank()) return BookSyntax.Parsed.Bad("Group '$trimmed' names no chapters")
        return BookSyntax.Parsed.Ok(BookGroup(trimmed, ChapterSelection(selection.trim()), origin))
    }

    /** Whether a continuity setting [value] asks for continuity, or null when it is not understood. */
    fun continuity(value: String): Boolean? = when (ContractKeys.squash(value)) {
        "stateafter", "true", "yes", "on", "y" -> true
        "false", "no", "off", "n", "none" -> false
        else -> null
    }

    /** The message for a continuity setting that is not understood. */
    const val CONTINUITY_FORMS: String = "Continuity takes 'state_after' (carry each chapter's state_after into the next) or 'off'"

    /**
     * Book contracts and their placements from [contracts] and [placements] (by path), keeping paths unique; the
     * duplicates' ERRORs are returned too.
     */
    fun bookContracts(contracts: List<Contract>, placements: Map<ContractPath, Placement>): Pair<List<BookContract>, List<ContractWarning>> {
        val (kept, duplicates) = ContractMerger.dedupe(contracts)
        return kept.map { BookContract(it, placements[it.path] ?: Placement.EVERYWHERE) } to duplicates
    }

    /** `("suddenly", end index)` when [text] starts with a quoted phrase. */
    private fun leadingQuoted(text: String): Pair<String, Int>? {
        if (text.isEmpty()) return null
        val close = when (text[0]) {
            '"' -> '"'
            '“' -> '”'
            '\'' -> '\''
            '‘' -> '’'
            else -> return null
        }
        val end = text.indexOf(close, 1)
        if (end < 0) return null
        return text.substring(1, end) to end + 1
    }

    private fun unwrap(node: YamlNode): YamlNode = if (node is YamlTaggedNode) unwrap(node.innerNode) else node

    /** Walks one YAML book document. */
    private class YamlBook(private val file: String?) {
        val warnings = ArrayList<ContractWarning>()
        private val contracts = ArrayList<Contract>()
        private val placements = HashMap<ContractPath, Placement>()
        private val targets = ArrayList<BookTarget>()
        private val groups = ArrayList<BookGroup>()
        private var continuity = false

        fun warn(message: String, severity: Severity, line: Int?) {
            warnings += ContractWarning(message, severity, file, line)
        }

        private fun origin(line: Int) = ContractOrigin(ContractFormat.YAML, file, line)

        fun content(): ContractFileContent {
            val (book, duplicates) = bookContracts(contracts, placements)
            val distinctTargets = uniqueTargets(targets, file, warnings)
            return ContractFileContent(
                chapter = null,
                contracts = emptyList(),
                warnings = warnings + duplicates,
                book = BookFileContent(book, distinctTargets, groups, continuity),
            )
        }

        fun category(category: ContractCategory, key: String, line: Int, value: YamlNode) {
            if (category == ContractCategory.OUTLINE) {
                warn(OUTLINE_IN_BOOK, Severity.WARNING, line)
                return
            }
            if (isEmpty(value)) {
                warn("'$key' has no contracts", Severity.INFO, line)
                return
            }
            items(value, category.key, category)
        }

        private fun items(node: YamlNode, path: String, category: ContractCategory) {
            when (val n = unwrap(node)) {
                is YamlScalar -> leaf(n.content, n.location.line, path, category, Placement.EVERYWHERE)
                is YamlNull -> warn("Empty contract '$path' ignored", Severity.WARNING, n.location.line)
                is YamlList -> {
                    if (n.items.isEmpty()) warn("Empty list '$path' ignored", Severity.WARNING, n.location.line)
                    n.items.forEachIndexed { index, item -> items(item, "$path[$index]", category) }
                }
                is YamlMap -> {
                    val text = n.entries.entries.firstOrNull { ContractKeys.squash(it.key.content) == "text" }
                    if (text != null) {
                        option(n, text.value, path, category)
                    } else {
                        if (n.entries.isEmpty()) warn("Empty map '$path' ignored", Severity.WARNING, n.location.line)
                        for ((key, value) in n.entries) items(value, "$path.${ContractKeys.segment(key.content)}", category)
                    }
                }
                else -> warn("Contract '$path' is not text; ignored", Severity.WARNING, n.location.line)
            }
        }

        /** An option map: `{text: …, in: [2, 4]}`. */
        private fun option(map: YamlMap, textNode: YamlNode, path: String, category: ContractCategory) {
            val text = unwrap(textNode)
            if (text !is YamlScalar || text.content.isBlank()) {
                warn("Contract '$path' has an empty 'text'; ignored", Severity.WARNING, map.location.line)
                return
            }
            val options = LinkedHashMap<String, String>()
            val compare = LinkedHashMap<String, String>()
            for ((keyNode, value) in map.entries) {
                val key = keyNode.content.trim().lowercase().replace('-', '_').replace(' ', '_')
                if (key == "text") continue
                if (ComparisonSyntax.isKey(key)) {
                    val v = scalarOrList(value)
                    when {
                        category != ContractCategory.ACROSS ->
                            warn("'$key' of '$path' ignored: ${ACROSS_ONLY}", Severity.WARNING, keyNode.location.line)
                        v.isNullOrBlank() -> warn("Option '$key' of '$path' is empty; ignored", Severity.WARNING, keyNode.location.line)
                        else -> compare[key] = v
                    }
                    continue
                }
                if (key !in BookSyntax.PLACEMENT_KEYS) {
                    val suggestion = ContractKeys.suggest(key, BookSyntax.PLACEMENT_KEYS)
                    warn(
                        "Unknown option '${keyNode.content}' of '$path' ignored" +
                            (suggestion?.let { "; did you mean '$it'?" } ?: "; options are ${BookSyntax.PLACEMENT_KEYS.joinToString(", ")}"),
                        Severity.WARNING, keyNode.location.line,
                    )
                    continue
                }
                val joined = scalarOrList(value)
                if (joined.isNullOrBlank()) {
                    warn("Option '$key' of '$path' is empty; ignored", Severity.WARNING, keyNode.location.line)
                } else {
                    options[key] = joined
                }
            }
            val comparison = ComparisonSyntax.of(compare["see"], compare["ask"], compare["decide"])
            when (val placement = BookSyntax.placementKeys(options)) {
                is BookSyntax.Parsed.Ok -> {
                    if (category == ContractCategory.ACROSS && placement.value !is Placement.Each) {
                        warn("Contract '$path' ignored: $ACROSS_SCOPE", Severity.WARNING, map.location.line)
                    } else {
                        leaf(text.content, text.location.line, path, category, placement.value, comparison)
                    }
                }
                is BookSyntax.Parsed.Bad -> warn("Contract '$path' ignored: ${placement.message}", Severity.WARNING, map.location.line)
            }
        }

        private fun scalarOrList(value: YamlNode): String? = when (val v = unwrap(value)) {
            is YamlScalar -> v.content.trim()
            is YamlList -> BookSyntax.joinList(v.items.mapNotNull { (unwrap(it) as? YamlScalar)?.content })
            else -> null
        }

        private fun leaf(
            content: String,
            line: Int,
            path: String,
            category: ContractCategory,
            placement: Placement,
            comparison: Comparison? = null,
        ) {
            val description = content.trim()
            if (description.isEmpty()) {
                warn("Empty contract '$path' ignored", Severity.WARNING, line)
                return
            }
            val contract = Contract(ContractPath(path), description, category, origin = origin(line), comparison = comparison)
            contracts += contract
            placements.putIfAbsent(contract.path, placement)
        }

        fun targets(value: YamlNode, line: Int) {
            if (value !is YamlMap) {
                if (!isEmpty(value)) warn("'targets' must be a map, such as 'words: 80000..95000'", Severity.WARNING, line)
                return
            }
            for ((keyNode, v) in value.entries) {
                val key = keyNode.content
                val node = unwrap(v)
                if (ContractKeys.squash(key) == "phrases") {
                    phrases(node, keyNode.location.line)
                    continue
                }
                val text = (node as? YamlScalar)?.content
                if (text == null) {
                    warn("Target '$key' must be a count, such as '80000..95000'", Severity.WARNING, keyNode.location.line)
                    continue
                }
                when (val t = target(key, text, origin(keyNode.location.line))) {
                    is BookSyntax.Parsed.Ok -> targets += t.value
                    is BookSyntax.Parsed.Bad -> warn(t.message + "; ignored", Severity.WARNING, keyNode.location.line)
                }
            }
        }

        private fun phrases(node: YamlNode, line: Int) {
            if (node !is YamlMap) {
                if (!isEmpty(node)) warn("'phrases' must be a map of phrase to count, such as 'suddenly: ..10'", Severity.WARNING, line)
                return
            }
            for ((keyNode, v) in node.entries) {
                val text = (unwrap(v) as? YamlScalar)?.content
                if (text == null) {
                    warn("The limit for '${keyNode.content}' must be a count, such as '..10'", Severity.WARNING, keyNode.location.line)
                    continue
                }
                when (val t = phraseTarget(keyNode.content, text, origin(keyNode.location.line))) {
                    is BookSyntax.Parsed.Ok -> targets += t.value
                    is BookSyntax.Parsed.Bad -> warn(t.message + "; ignored", Severity.WARNING, keyNode.location.line)
                }
            }
        }

        fun groups(value: YamlNode, line: Int) {
            if (value !is YamlMap) {
                if (!isEmpty(value)) warn("'groups' must be a map of name to chapters, such as 'act1: 1..8'", Severity.WARNING, line)
                return
            }
            for ((keyNode, v) in value.entries) {
                val selection = when (val n = unwrap(v)) {
                    is YamlScalar -> n.content
                    is YamlList -> BookSyntax.joinList(n.items.mapNotNull { (unwrap(it) as? YamlScalar)?.content })
                    else -> ""
                }
                when (val g = group(keyNode.content, selection, origin(keyNode.location.line))) {
                    is BookSyntax.Parsed.Ok -> groups += g.value
                    is BookSyntax.Parsed.Bad -> warn(g.message + "; ignored", Severity.WARNING, keyNode.location.line)
                }
            }
        }

        fun continuity(value: YamlNode, line: Int) {
            val text = (value as? YamlScalar)?.content
            val on = text?.let { continuity(it) }
            if (on == null) warn(CONTINUITY_FORMS, Severity.WARNING, line) else continuity = on
        }

        private fun isEmpty(node: YamlNode): Boolean = when (val n = unwrap(node)) {
            is YamlNull -> true
            is YamlScalar -> n.content.isBlank()
            is YamlList -> n.items.isEmpty()
            is YamlMap -> n.entries.isEmpty()
            else -> false
        }
    }

    /**
     * [targets] with later repeats of the same kind (or the same phrase) dropped, each with a WARNING added to
     * [warnings].
     */
    fun uniqueTargets(targets: List<BookTarget>, file: String?, warnings: MutableList<ContractWarning>): List<BookTarget> {
        val seen = HashMap<String, BookTarget>()
        val kept = ArrayList<BookTarget>()
        for (t in targets) {
            val key = if (t.kind == TargetKind.PHRASE) "phrase:" + ChapterSelection.squash(t.phrase!!) else t.kind.key
            val first = seen.putIfAbsent(key, t)
            if (first == null) {
                kept += t
            } else {
                warnings += ContractWarning(
                    "${t.description.substringBefore(':')} is already set at ${ContractMerger.where(first.origin)}; this one is ignored",
                    Severity.WARNING, t.origin?.file ?: file, t.origin?.line,
                )
            }
        }
        return kept
    }
}
