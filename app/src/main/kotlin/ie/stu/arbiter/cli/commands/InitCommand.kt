package ie.stu.arbiter.cli.commands

import com.github.ajalt.clikt.parameters.groups.provideDelegate
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.choice
import com.github.ajalt.clikt.parameters.types.path
import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.cli.ArbiterCommand
import ie.stu.arbiter.cli.BackendOptions
import ie.stu.arbiter.cli.CliEnvironment
import ie.stu.arbiter.cli.ExitCodes
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.llm.AnthropicClient
import ie.stu.arbiter.llm.OpenAiCompatibleClient
import ie.stu.arbiter.project.LlmBackend
import ie.stu.arbiter.project.LlmConfig
import ie.stu.arbiter.project.NeoLibraryGuard
import ie.stu.arbiter.project.ProjectConfig
import ie.stu.arbiter.project.SourceConfig
import ie.stu.arbiter.project.SourceType
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile

/**
 * `arbiter init`: writes `arbiter.yaml` for a Neo book, a chapter-folder layout or a single manuscript file, and one
 * contract stub per chapter (plan §5, decision 0856).
 *
 * Nothing is written until the configuration has been tried: the manuscript must open and list its chapters. It
 * never overwrites a file, and refuses to write inside a Neo library (finding F28, decision 0803).
 */
class InitCommand(env: CliEnvironment) : ArbiterCommand("init", env) {

    override val seeAlso: List<String> = listOf("sources", "contracts", "book", "config")

    override val helpText: String =
        "Set up a project: write arbiter.yaml and a contract file for every chapter.\n\n" +
            "Run it in the folder where you want to keep your contracts (never inside the Neo library itself). " +
            "Choose exactly one of --neo, --folder or --file. Existing files are never overwritten."

    private val neo: Path? by option("--neo", metavar = "LIBRARY", help = "A Neo library folder (or one book's folder inside it)").path()
    private val book: String? by option("--book", metavar = "TITLE", help = "Neo: the book's title or its book-… folder name (needed when the library has several books)")
    private val folder: Path? by option("--folder", metavar = "DIR", help = "A folder of chapter folders (01/draft.md, 02/draft.md, …)").path()
    private val file: Path? by option("--file", metavar = "MANUSCRIPT", help = "One manuscript file: .md, .txt or .docx (split into chapters at its headings)").path()
    private val contractsFormat: String by option("--contracts-format", help = "Format of the contract stubs: md (Markdown checklist, default) or yaml")
        .choice("md", "yaml").default("md")
    private val backend by BackendOptions()

    override suspend fun execute(): Int {
        val chosen = listOfNotNull(neo?.let { "--neo" }, folder?.let { "--folder" }, file?.let { "--file" })
        if (chosen.size != 1) {
            usage(
                if (chosen.isEmpty()) "Choose the manuscript: --neo LIBRARY [--book TITLE], --folder DIR or --file MANUSCRIPT."
                else "Choose only one of ${chosen.joinToString(", ")}.",
            )
        }
        if (book != null && neo == null) usage("--book only applies with --neo.")

        val target = targetFile()
        val projectDir = target.parent
        val source = sourceConfig(projectDir)
        val sourcePath = projectDir.resolve(source.path).normalize()

        val knownRoots = if (source.type == SourceType.NEO) NeoLibraryGuard.rootsFor(sourcePath) else emptyList()
        NeoLibraryGuard.libraryContaining(projectDir, knownRoots)?.let { library ->
            console.error(
                "$projectDir is inside the Neo library $library. Arbiter never writes into a Neo library.",
                "Run 'arbiter init' in a folder outside the library (for example a folder next to it), and point --neo at the library.",
            )
            return ExitCodes.INPUT
        }
        if (Files.exists(target)) {
            console.error("$target already exists.", "Edit it, or move it away and run 'arbiter init' again.")
            return ExitCodes.INPUT
        }

        val llm = backend.applyTo(LlmConfig()).let { if (it.backend == LlmBackend.OLLAMA && it.model == null) it.copy(model = LlmConfig.DEFAULT_OLLAMA_MODEL) else it }
        var config = ProjectConfig(source = source, llm = llm)
        val project = env.projectLoader.fromConfig(config, projectDir)
        val arbiter = open(project)
        val chapters: List<ChapterRef>
        val description: String
        try {
            chapters = arbiter.chapters()
            description = arbiter.manuscript.description
        } finally {
            arbiter.close()
        }
        if (source.type == SourceType.NEO) neoBookFolder(description)?.let { config = config.copy(source = config.source.copy(book = it)) }

        Files.writeString(target, render(config, description), StandardOpenOption.CREATE_NEW)
        env.projectLoader.loadConfig(target) // the file just written must load; a failure here is a bug worth seeing

        val contractsDir = projectDir.resolve(config.contracts.dir)
        Files.createDirectories(contractsDir)
        var written = 0
        val kept = mutableListOf<String>()
        for (ref in chapters) {
            val name = stubName(ref)
            val stub = contractsDir.resolve(name)
            if (Files.exists(stub)) {
                kept += name
                continue
            }
            Files.writeString(stub, if (contractsFormat == "md") markdownStub(ref) else yamlStub(ref), StandardOpenOption.CREATE_NEW)
            written++
        }
        val bookName = if (contractsFormat == "md") "book.md" else "book.yaml"
        val bookFile = contractsDir.resolve(bookName)
        if (Files.exists(bookFile)) {
            kept += bookName
        } else if (chapters.isNotEmpty()) {
            Files.writeString(bookFile, if (contractsFormat == "md") markdownBook() else yamlBook(), StandardOpenOption.CREATE_NEW)
            written++
        }

        console.out(
            buildString {
                appendLine("Created $target")
                appendLine("Source: $description")
                appendLine("Chapters: ${chapters.size}")
                appendLine("Contract files: $written new in $contractsDir" + if (kept.isNotEmpty()) " (kept ${kept.size} that already existed)" else "")
                appendLine()
                appendLine("Next steps:")
                appendLine("  1. Write each chapter's requirements in its contract file, and the whole book's in $bookName.")
                appendLine("  2. Run 'arbiter contracts' to see what Arbiter read from them.")
                appendLine("  3. Run 'arbiter doctor' to check the setup and the model.")
                appendLine("  4. Run 'arbiter verify' (or 'arbiter watch' while you write).")
            },
        )
        if (chapters.isEmpty()) console.warn("No chapters were found, so no contract files were written. Check the source settings in arbiter.yaml.")
        return ExitCodes.OK
    }

    private fun targetFile(): Path {
        val configured = global.config?.let(::resolve) ?: return env.workingDir.resolve(ProjectConfig.FILE_NAME)
        return if (configured.isDirectory() || configured.extension.lowercase() !in setOf("yaml", "yml")) configured.resolve(ProjectConfig.FILE_NAME) else configured
    }

    private fun sourceConfig(projectDir: Path): SourceConfig {
        neo?.let { return SourceConfig(SourceType.NEO, display(projectDir, resolve(it)), book = book) }
        folder?.let {
            val dir = resolve(it)
            if (!dir.isDirectory()) throw ConfigException("$dir is not a folder")
            return SourceConfig(SourceType.FOLDER, display(projectDir, dir))
        }
        val manuscript = resolve(file!!)
        if (!manuscript.isRegularFile()) throw ConfigException("$manuscript is not a file")
        val type = when (manuscript.extension.lowercase()) {
            "docx" -> SourceType.DOCX
            "md", "markdown", "txt", "text" -> SourceType.MARKDOWN
            else -> throw ConfigException("Arbiter reads .md, .txt and .docx manuscripts, not .${manuscript.extension}")
        }
        return SourceConfig(type, display(projectDir, manuscript))
    }

    /** [path] relative to [projectDir] when it lies inside it, else absolute; always with forward slashes. */
    private fun display(projectDir: Path, path: Path): String =
        (if (path.startsWith(projectDir)) projectDir.relativize(path).toString().ifEmpty { "." } else path.toString()).replace('\\', '/')

    /** The `book-…` folder named in a Neo source description (`neo: Title (…/book-abc)`), if any. */
    private fun neoBookFolder(description: String): String? =
        Regex("\\(([^()]*)\\)$").find(description.trim())?.groupValues?.get(1)
            ?.let { runCatching { Path.of(it).fileName?.toString() }.getOrNull() }
            ?.takeIf { it.startsWith("book-") }

    private fun stubName(ref: ChapterRef): String {
        val slug = ChapterRef.slugify(ref.displayName).take(48).trim('-').ifEmpty { ref.id }
        return "%02d-%s.%s".format(ref.order, slug, if (contractsFormat == "md") "md" else "yaml")
    }

    private fun markdownStub(ref: ChapterRef): String = """
        |---
        |chapter: ${quote(ref.id)}
        |---
        |<!-- Contracts for ${ref.displayName} (chapter ${ref.order}). Write one requirement per bullet, for example:
        |       - Renick finds the forged letter in the harbour office
        |       - trait: Renick is stubborn, but fair to his crew
        |     Remove the headings you do not need. 'arbiter help contracts' explains the format, and
        |     'arbiter help writing' how to write contracts that check well. -->
        |
        |## Must establish
        |
        |## Must occur
        |
        |## Must achieve
        |
        |## Must not
        |
        |## State after
        |""".trimMargin()

    /** A book file whose examples are all commented out, so it declares nothing until the author edits it. */
    private fun markdownBook(): String = """
        |---
        |book: true
        |---
        |# The whole book
        |
        |<!-- Requirements for the whole book. Uncomment what you need and make it yours; 'arbiter help book'
        |     explains it all. Numbers are positions in reading order (as 'arbiter chapters' lists them); titles
        |     in quotes stay right when chapters move.
        |
        |## Targets
        |- words: 80,000 to 95,000
        |- chapters: 20 to 24
        |- chapter words: at most 6,000
        |- "suddenly": at most 10
        |
        |## Groups
        |- act 1: 1 to 8
        |- act 2: 9 to 18
        |
        |## Must occur
        |### In 2 and 4
        |- Ilse mentions her brother's debt
        |### Somewhere in act 2
        |- Ilse learns who forged the manifest
        |### First in "The Reckoning"
        |- The forger is named
        |
        |## Must not
        |- A character uses a mobile phone
        |
        |## Canon
        |- Ilse's eyes are grey
        |-->
        |""".trimMargin()

    /** The YAML form of [markdownBook]. */
    private fun yamlBook(): String = """
        |# Requirements for the whole book. Uncomment what you need and make it yours; 'arbiter help book'
        |# explains it all. Numbers are positions in reading order (as 'arbiter chapters' lists them); titles
        |# stay right when chapters move.
        |book: true
        |# targets:
        |#   words: 80000..95000
        |#   chapters: 20..24
        |#   chapter_words: ..6000
        |#   phrases:
        |#     suddenly: ..10
        |# groups:
        |#   act1: 1..8
        |#   act2: 9..18
        |# must_occur:
        |#   - text: Ilse mentions her brother's debt
        |#     in: [2, 4]
        |#   - text: Ilse learns who forged the manifest
        |#     somewhere_in: act2
        |#   - text: The forger is named
        |#     first_in: The Reckoning
        |# must_not:
        |#   - A character uses a mobile phone
        |# canon:
        |#   - Ilse's eyes are grey
        |""".trimMargin()

    private fun yamlStub(ref: ChapterRef): String = """
        |# Contracts for ${ref.displayName} (chapter ${ref.order}). One requirement per list item, for example:
        |#   must_occur:
        |#     - "Renick finds the forged letter"
        |# Remove the categories you do not need. 'arbiter help contracts' explains the format, and
        |# 'arbiter help writing' how to write contracts that check well.
        |chapter: ${quote(ref.id)}
        |must_establish:
        |must_occur:
        |must_achieve:
        |must_not:
        |state_after:
        |""".trimMargin()

    private fun render(config: ProjectConfig, sourceDescription: String): String {
        val s = config.source
        val llm = config.llm
        return buildString {
            // [setting], then its comment aligned at COMMENT_COLUMN (one space at least).
            fun line(setting: String, comment: String) {
                appendLine((if (setting.length < COMMENT_COLUMN) setting.padEnd(COMMENT_COLUMN) else "$setting ") + "# $comment")
            }
            appendLine("# Arbiter project, created by 'arbiter init'. Every setting is explained by 'arbiter help config'.")
            appendLine("# Manuscript: $sourceDescription")
            appendLine("source:")
            appendLine("  type: ${s.type.name.lowercase()}")
            appendLine("  path: ${quote(s.path)}")
            s.book?.let { appendLine("  book: ${quote(it)}") }
            if (s.type == SourceType.MARKDOWN || s.type == SourceType.DOCX) {
                line("  split: auto", "auto | heading1 | heading2 | pattern (with split_pattern) | none")
            }
            appendLine()
            appendLine("ingest:")
            line("  preset: auto", "auto | neo | markdown | plain | docx | none")
            line("  # rules:", "extra cleaning rules, applied after the preset's, for example:")
            appendLine("  #   - type: drop-blocks-matching")
            appendLine("  #     pattern: \"^TK\\\\b\"")
            appendLine()
            appendLine("contracts:")
            line("  dir: ${quote(config.contracts.dir)}", "one file per chapter; each names its chapter")
            if (s.type == SourceType.NEO) line("  outline_cards: true", "Neo outline cards become contracts too")
            appendLine()
            appendLine("llm:")
            line("  backend: ${llm.backend.key}", "ollama | openai-compatible | anthropic")
            if (llm.model != null) {
                appendLine("  model: ${quote(llm.model!!)}")
            } else if (llm.backend == LlmBackend.OPENAI_COMPATIBLE) {
                line("  # model: \"\"", "required: the model id the server offers")
            }
            if (llm.baseUrl != null) {
                appendLine("  base_url: ${quote(llm.baseUrl!!)}")
            } else {
                line("  # base_url: \"${defaultBaseUrl(llm.backend)}\"", "the ${llm.backend.key} default")
            }
            line("  reasoning: ${llm.reasoning.name.lowercase()}", "auto | low | medium | high | off")
            appendLine()
            appendLine("verify:")
            line("  fail_on: problems", "never | violated | problems: which results make 'verify' exit 1")
            appendLine()
            appendLine("cache:")
            appendLine("  enabled: true")
            appendLine("  dir: .arbiter/cache")
        }
    }

    /** The base URL [backend] uses when `llm.base_url` is not set. */
    private fun defaultBaseUrl(backend: LlmBackend): String = when (backend) {
        LlmBackend.OLLAMA -> LlmConfig.DEFAULT_OLLAMA_BASE_URL
        LlmBackend.OPENAI_COMPATIBLE -> OpenAiCompatibleClient.DEFAULT_BASE_URL
        LlmBackend.ANTHROPIC -> AnthropicClient.DEFAULT_BASE_URL
    }

    private fun quote(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private companion object {
        /** The column (0-based) where the comments in the written arbiter.yaml start. */
        const val COMMENT_COLUMN = 27
    }
}
