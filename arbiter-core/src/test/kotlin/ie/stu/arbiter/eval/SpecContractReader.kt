package ie.stu.arbiter.eval

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlScalar
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.contracts.ContractSource
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.ManuscriptSources
import ie.stu.arbiter.ingest.WatchTarget
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractFormat
import ie.stu.arbiter.model.ContractOrigin
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.project.SourceType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.name

/**
 * A test-only reading of the contract formats exactly as plan §4 CON specifies them, used to check that the
 * corpus's `expected.yaml` paths agree with its contract files before the CON workstream's parsers are merged
 * (decision 0706). After integration, `EvalCorpusIntegrationTest` checks the same thing with the real parsers.
 *
 * Paths:
 * - YAML: map keys join with `.`, list items take `[i]` (0-based), a list item that is a map takes `[i].key`
 *   (F06); reserved top-level keys `chapter`, `title`, `meta`, `notes` are not contracts.
 * - Markdown checklist: `## Heading` names the category (case- and punctuation-insensitive); each top-level
 *   bullet is item `[i]` of that category, or `[i].key` with an optional `key:` prefix; checkbox markers are
 *   stripped and nested bullets are detail of their parent.
 * - Neo outline cards: `outline.chapter` and `outline.<sectionId>`, skipping blank notes.
 */
internal object SpecContractReader {

    private val RESERVED = setOf("chapter", "title", "meta", "notes")
    private val KEY_PREFIX = Regex("^([A-Za-z_][A-Za-z0-9_-]*):\\s+(.+)$")
    private val CHECKBOX = Regex("^\\[[ xX]]\\s+")

    /** A parsed contract file: its `chapter:` declaration and its contracts. */
    data class ContractFile(val chapter: String?, val contracts: List<Contract>)

    /** Reads every contract file in [dir] (`*.yaml`, `*.yml`, `*.md`), sorted by name. */
    fun readDirectory(dir: Path): List<Pair<Path, ContractFile>> =
        Files.list(dir).use { s -> s.filter { it.extension in setOf("yaml", "yml", "md") }.sorted(compareBy { it.name }).toList() }
            .map { it to read(it) }

    /** Reads one contract file by extension. */
    fun read(file: Path): ContractFile {
        val text = Files.readString(file)
        return if (file.extension == "md") markdown(text, file.toString()) else yaml(text, file.toString())
    }

    /** All contracts of the files in [dir] as a set. */
    fun contractSet(dir: Path, extra: List<Contract> = emptyList()): ContractSet {
        val files = readDirectory(dir)
        return ContractSet(files.flatMap { it.second.contracts } + extra, emptyList(), files.map { it.first.toString() })
    }

    fun yaml(text: String, file: String): ContractFile {
        val root = Yaml.default.parseToYamlNode(text) as YamlMap
        var chapter: String? = null
        val contracts = mutableListOf<Contract>()
        for ((key, value) in root.entries) {
            val name = key.content
            if (name == "chapter") chapter = (value as YamlScalar).content
            if (name in RESERVED) continue
            val category = requireNotNull(ContractCategory.fromKey(name)) { "$file: unknown top-level key '$name'" }
            walk(value, name, category, file, contracts)
        }
        return ContractFile(chapter, contracts)
    }

    private fun walk(node: YamlNode, path: String, category: ContractCategory, file: String, out: MutableList<Contract>) {
        when (node) {
            is YamlScalar -> out += contract(path, node.content, category, ContractFormat.YAML, file)
            is YamlMap -> for ((k, v) in node.entries) walk(v, "$path.${k.content}", category, file, out)
            is YamlList -> node.items.forEachIndexed { i, item -> walk(item, "$path[$i]", category, file, out) }
            else -> error("$file: unexpected node at $path")
        }
    }

    fun markdown(text: String, file: String): ContractFile {
        val lines = text.replace("\r\n", "\n").split("\n")
        var chapter: String? = null
        var start = 0
        if (lines.firstOrNull()?.trim() == "---") {
            val end = (1 until lines.size).first { lines[it].trim() == "---" }
            for (line in lines.subList(1, end)) {
                val m = Regex("^chapter:\\s*(.*?)\\s*(#.*)?$").find(line.trim()) ?: continue
                chapter = m.groupValues[1].trim('"', '\'')
            }
            start = end + 1
        }
        val contracts = mutableListOf<Contract>()
        var category: ContractCategory? = null
        var index = -1
        for (raw in lines.drop(start)) {
            when {
                raw.startsWith("## ") -> {
                    val key = raw.removePrefix("## ").lowercase().replace(Regex("[^a-z ]+"), " ").trim()
                        .replace(Regex("\\s+"), "_")
                    category = requireNotNull(ContractCategory.fromKey(key)) { "$file: unknown heading '$raw'" }
                    index = -1
                }
                raw.startsWith("- ") -> {
                    val cat = requireNotNull(category) { "$file: bullet before any heading: '$raw'" }
                    index++
                    val item = raw.removePrefix("- ").trim().replace(CHECKBOX, "")
                    val keyed = KEY_PREFIX.find(item)
                    val path = if (keyed != null) "${cat.key}[$index].${keyed.groupValues[1]}" else "${cat.key}[$index]"
                    val description = keyed?.groupValues?.get(2) ?: item
                    contracts += contract(path, description, cat, ContractFormat.MARKDOWN, file)
                }
                raw.trimStart().startsWith("- ") && raw.startsWith(" ") -> {
                    val parent = contracts.removeAt(contracts.lastIndex)
                    contracts += parent.copy(description = parent.description + " (" + raw.trim().removePrefix("- ") + ")")
                }
                raw.isBlank() -> Unit
                else -> error("$file: unexpected line '$raw'")
            }
        }
        return ContractFile(chapter, contracts)
    }

    /** The outline-card contracts of [chapterId] in a Neo `book.json`. */
    fun outlineCards(bookJson: String, chapterId: String): List<Contract> {
        val book = Json.parseToJsonElement(bookJson).jsonObject
        val out = mutableListOf<Contract>()
        book["chapterNotes"]?.jsonObject?.get(chapterId)?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let {
            out += contract("outline.chapter", it, ContractCategory.OUTLINE, ContractFormat.OUTLINE_CARD, "book.json")
        }
        book["sectionNotes"]?.jsonObject?.get(chapterId)?.jsonArray?.forEach { note ->
            val id = note.jsonObject.getValue("id").jsonPrimitive.content
            val text = note.jsonObject.getValue("text").jsonPrimitive.content
            if (text.isNotBlank()) {
                out += contract("outline.$id", text, ContractCategory.OUTLINE, ContractFormat.OUTLINE_CARD, "book.json")
                    .copy(scope = ContractScope.Section(id))
            }
        }
        return out
    }

    /** A case's contracts as the spec defines them: its contract directory, plus outline cards for Neo cases. */
    fun contractsOf(case: EvalCase): ContractSet {
        val outline = if (case.config.source.type == SourceType.NEO && case.config.contracts.outlineCards) {
            val book = case.config.source.resolvePath(case.dir).resolve(case.config.source.book!!).resolve("book.json")
            outlineCards(Files.readString(book), case.manifest.chapter!!)
        } else {
            emptyList()
        }
        return contractSet(case.config.contracts.resolveDir(case.dir), extra = outline)
    }

    /**
     * Case sources that read the manuscript with the project's [ManuscriptSources] (FILE sources work on every
     * branch) and the contracts with this reader.
     */
    val SOURCES: CaseSourceFactory = CaseSourceFactory { case ->
        CaseSources(
            manuscript = ManuscriptSources.create(case.config.source, case.config.ingest, case.dir),
            contracts = object : ContractSource {
                override fun contractsFor(chapter: ManuscriptChapter) = contractsOf(case)
                override fun watchTargets() = emptyList<WatchTarget>()
                override fun lint(chapters: List<ChapterRef>) = emptyList<ContractWarning>()
            },
        )
    }

    private fun contract(path: String, description: String, category: ContractCategory, format: ContractFormat, file: String) =
        Contract(ContractPath(path), description.trim(), category, ContractScope.Chapter, ContractOrigin(format, file))
}
