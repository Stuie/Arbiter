package ie.stu.arbiter.cli.commands

import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.book.BookContractSet
import ie.stu.arbiter.book.ChapterSelection
import ie.stu.arbiter.cli.ArbiterCommand
import ie.stu.arbiter.cli.CliEnvironment
import ie.stu.arbiter.cli.ExitCodes
import ie.stu.arbiter.cli.output.JsonOutput
import ie.stu.arbiter.cli.output.OutputFormat
import ie.stu.arbiter.cli.output.TextFormatter
import ie.stu.arbiter.cli.output.Words
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `arbiter contracts [CHAPTER...]`: lists each chapter's parsed contracts and every contract-file problem, without
 * calling a model (plan §5). Exits 2 when a contract file has errors.
 */
class ContractsCommand(env: CliEnvironment) : ArbiterCommand("contracts", env) {

    override val helpText: String =
        "List the contracts Arbiter reads for each chapter, and any problems in the contract files.\n\n" +
            "Use it after editing contract files to check that every requirement was read as you meant. Shows " +
            "errors and warnings; add --verbose for informational notes too. Needs no model. Exit status 2 when a " +
            "contract file has errors."

    private val chapters: List<String> by argument("CHAPTER", help = "Chapters to list (id, number or title); all when omitted").multiple()

    private val format: OutputFormat by formatOption()

    private class Entry(val ref: ChapterRef, val set: ContractSet?, val error: String?)

    override suspend fun execute(): Int {
        val project = loadProject()
        announce(project)
        val arbiter = open(project)
        try {
            val entries = arbiter.selectChapters(chapters).map { ref ->
                try {
                    Entry(ref, arbiter.contracts(arbiter.load(ref.id)), null)
                } catch (e: ArbiterException) {
                    Entry(ref, null, e.message.orEmpty().trim())
                }
            }
            val lint = arbiter.lint()
            val book = arbiter.bookContracts()
            val all = arbiter.chapters()
            when (format) {
                OutputFormat.JSON -> console.raw(json(entries, lint, book, all))
                OutputFormat.TEXT -> console.out(text(entries, lint, book.takeIf { chapters.isEmpty() }, all))
            }
            val errors = entries.any { it.error != null || it.set?.hasErrors == true } || lint.any { it.severity == Severity.ERROR }
            return if (errors) ExitCodes.INPUT else ExitCodes.OK
        } finally {
            arbiter.close()
        }
    }

    private fun shown(warnings: List<ContractWarning>) = warnings.filter { it.severity != Severity.INFO || console.verbose }

    private fun text(entries: List<Entry>, lint: List<ContractWarning>, book: BookContractSet?, all: List<ChapterRef>): String = buildString {
        if (entries.isEmpty()) appendLine("No chapters found.")
        entries.forEachIndexed { i, e ->
            if (i > 0) appendLine()
            appendLine("Chapter: ${Words.chapter(e.ref)}")
            if (e.error != null) {
                appendLine("  Cannot be read: ${e.error}")
                return@forEachIndexed
            }
            val set = e.set!!
            appendLine("  From: ${set.sources.joinToString(", ").ifEmpty { "(no contract files)" }}")
            val width = (set.contracts.maxOfOrNull { it.path.value.length } ?: 0).coerceAtMost(40)
            set.contracts.forEach { appendLine("  ${it.path.value.padEnd(width)}  ${describe(it)}") }
            appendLine("  ${Words.count(set.contracts.size, "contract")}")
            shown(set.warnings).forEach { appendLine("  ${it.render()}") }
        }
        if (book != null && !book.isEmpty) {
            appendLine()
            append(bookText(book, all))
        }
        val project = shown(lint)
        if (project.isNotEmpty()) {
            appendLine()
            appendLine("Contract files:")
            project.forEach { appendLine("  ${it.render()}") }
        }
    }

    /** The book files' targets, groups and contracts, each placement with the chapters it resolves to. */
    private fun bookText(book: BookContractSet, all: List<ChapterRef>): String = buildString {
        appendLine("Book")
        appendLine("  From: ${book.sources.joinToString(", ")}")
        val groups = book.groupMap
        fun chapters(selection: ChapterSelection): String {
            val resolved = selection.resolve(all, groups).chapters
            return if (resolved.isEmpty()) "no chapter" else resolved.joinToString(", ") { Words.numbered(it) }
        }
        if (book.targets.isNotEmpty()) {
            appendLine("  Targets:")
            book.targets.forEach { appendLine("    ${it.description}") }
        }
        if (book.groups.isNotEmpty()) {
            appendLine("  Groups:")
            book.groups.forEach { appendLine("    ${it.name}: ${it.selection.text} = ${chapters(it.selection)}") }
        }
        if (book.contracts.isNotEmpty()) {
            val width = book.contracts.maxOf { it.contract.path.value.length }.coerceAtMost(40)
            appendLine("  Contracts:")
            for (c in book.contracts) {
                appendLine("    ${c.contract.path.value.padEnd(width)}  ${TextFormatter.oneLine(c.contract.description)}")
                val where = if (c.placement.selection.isAll) c.placement.describe() else "${c.placement.describe()}: ${chapters(c.placement.selection)}"
                appendLine("    ${" ".repeat(width)}  $where")
            }
        }
        if (book.continuity) appendLine("  Continuity: each chapter's state_after carries into the next chapter")
        appendLine("  ${Words.count(book.contracts.size, "contract")}, ${Words.count(book.targets.size, "target")}")
    }

    private fun describe(c: Contract): String {
        val scope = (c.scope as? ContractScope.Section)?.let { " (section ${it.sectionId})" } ?: ""
        return TextFormatter.oneLine(c.description) + scope
    }

    private fun json(entries: List<Entry>, lint: List<ContractWarning>, book: BookContractSet, all: List<ChapterRef>): String = JsonOutput.pretty.encodeToString(
        JsonElement.serializer(),
        buildJsonObject {
            putJsonArray("chapters") {
                entries.forEach { e ->
                    add(
                        buildJsonObject {
                            put("chapter", JsonOutput.chapter(e.ref))
                            put("sources", JsonOutput.strings(e.set?.sources.orEmpty()))
                            putJsonArray("contracts") {
                                e.set?.contracts?.forEach { add(JsonOutput.pretty.encodeToJsonElement(Contract.serializer(), it)) }
                            }
                            putJsonArray("warnings") { e.set?.warnings?.forEach { add(JsonOutput.warning(it)) } }
                            put("error", e.error)
                        },
                    )
                }
            }
            putJsonArray("lint") { lint.forEach { add(JsonOutput.warning(it)) } }
            put("book", if (book.isEmpty) JsonNull else bookJson(book, all))
        },
    )

    private fun bookJson(book: BookContractSet, all: List<ChapterRef>) = buildJsonObject {
        val groups = book.groupMap
        fun ids(selection: ChapterSelection) = JsonOutput.strings(selection.resolve(all, groups).chapters.map { it.id })
        put("sources", JsonOutput.strings(book.sources))
        putJsonArray("targets") {
            book.targets.forEach { t ->
                add(
                    buildJsonObject {
                        put("path", t.path)
                        put("kind", t.kind.key)
                        put("phrase", t.phrase)
                        put("min", t.range.min)
                        put("max", t.range.max)
                        put("description", t.description)
                    },
                )
            }
        }
        putJsonArray("groups") {
            book.groups.forEach { g ->
                add(
                    buildJsonObject {
                        put("name", g.name)
                        put("selection", g.selection.text)
                        put("chapters", ids(g.selection))
                    },
                )
            }
        }
        putJsonArray("contracts") {
            book.contracts.forEach { c ->
                add(
                    buildJsonObject {
                        put("contract", JsonOutput.pretty.encodeToJsonElement(Contract.serializer(), c.contract))
                        put("placement", c.placement.describe())
                        put("chapters", ids(c.placement.selection))
                    },
                )
            }
        }
        put("continuity", book.continuity)
    }
}
