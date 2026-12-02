package ie.stu.arbiter.contracts

import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.WatchTarget
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * Contracts from a project's contracts directory (`contracts.dir`, plan §3; finding F27; decision 0303).
 *
 * - Every `.yaml`, `.yml` and `.md` file directly in [directory] is a contract file, except hidden files,
 *   `README.md` and `arbiter.yaml`. Files are read in file-name order on every call.
 * - Each file names its chapter with `chapter:` (YAML key or Markdown front matter): a chapter id, order
 *   number or exact title; see [ChapterDeclaration].
 * - All files naming a chapter merge into its set, in file-name order. A path used by an earlier file wins; a
 *   later contract with the same path is dropped with a [Severity.ERROR].
 * - A file whose contracts cannot be attributed to a chapter (it declares none, or it is unreadable or malformed
 *   and has no recognizable `chapter:` line) puts its ERROR into **every** chapter's set, because any chapter
 *   may be missing contracts. A file that declares no chapter and has no contracts or errors is ignored.
 * - A missing directory means no contracts from it.
 *
 * [lint] reports unknown and ambiguous chapter references (with a did-you-mean), files that declare no chapter,
 * and unreadable or malformed files.
 *
 * Thread-safe. The only state is a record of what each file declared when its last change was routed (seeded by
 * the first read of each file), so [affectedChapters] can report the chapters a file applied to before an edit as
 * well as after it. Ordinary reads never overwrite it: a verification that re-reads an edited file before the edit
 * is routed must not erase the chapter the file used to apply to (decision 0901).
 *
 * @property directory the contracts directory.
 * @param projectDir files inside it are shown relative to it (with `/`); null shows absolute paths.
 * @param reportMissingDirectory whether [lint] mentions (as INFO) that [directory] does not exist.
 */
class ContractDirectorySource(
    val directory: Path,
    projectDir: Path? = null,
    private val reportMissingDirectory: Boolean = true,
) : ContractSource {

    private val dir: Path = directory.toAbsolutePath().normalize()
    private val base: Path? = projectDir?.toAbsolutePath()?.normalize()
    /** What each file declared when its last change was routed; reads only seed missing entries. */
    private val lastSeen = ConcurrentHashMap<Path, Attribution>()

    /** Which chapters a file's contracts and warnings go to. */
    private sealed interface Attribution {
        /** The chapters [declaration] names. */
        data class Declared(val declaration: ChapterDeclaration) : Attribution

        /** Nowhere: the file declares no chapter and has nothing to apply or report. */
        data object Ignored : Attribution

        /** Every chapter gets [errors]: the file has contracts or errors but no known chapter. */
        data class Unattributed(val errors: List<ContractWarning>) : Attribution
    }

    private class LoadedFile(val display: String, val content: ContractFileContent, val attribution: Attribution)

    private class Scan(val files: List<LoadedFile>, val problem: ContractWarning?, val missing: Boolean)

    override fun contractsFor(chapter: ManuscriptChapter): ContractSet {
        val scan = scan()
        scan.problem?.let { return ContractSet(emptyList(), listOf(it), emptyList()) }
        val parts = scan.files.mapNotNull { file ->
            when (val attribution = file.attribution) {
                is Attribution.Declared ->
                    if (attribution.declaration.matches(chapter.ref)) {
                        ContractSet(file.content.contracts, file.content.warnings, listOf(file.display))
                    } else {
                        null
                    }
                Attribution.Ignored -> null
                is Attribution.Unattributed -> ContractSet(emptyList(), attribution.errors, emptyList())
            }
        }
        return ContractMerger.merge(parts)
    }

    override fun watchTargets(): List<WatchTarget> = listOf(
        WatchTarget(
            dir,
            recursive = false,
            include = listOf("*.yaml", "*.yml", "*.md", "*.YAML", "*.YML", "*.MD"),
            exclude = listOf(".*"),
        )
    )

    override fun lint(chapters: List<ChapterRef>): List<ContractWarning> {
        val scan = scan()
        if (scan.missing) {
            return if (reportMissingDirectory) {
                listOf(
                    ContractWarning(
                        "Contracts directory does not exist; no contract files are read from it",
                        Severity.INFO, display(dir),
                    )
                )
            } else {
                emptyList()
            }
        }
        scan.problem?.let { return listOf(it) }
        val out = ArrayList<ContractWarning>()
        for (file in scan.files) {
            when (val attribution = file.attribution) {
                is Attribution.Declared -> {
                    if (!file.content.usable) out += file.content.errors
                    out += resolutionProblems(attribution.declaration, chapters, file.display)
                }
                Attribution.Ignored -> out += ContractWarning(
                    "Declares no chapter and contains no contracts; ignored", Severity.WARNING, file.display,
                )
                is Attribution.Unattributed -> out += attribution.errors
            }
        }
        return out
    }

    /**
     * The chapters [changedFile] named before the change (as when its previous change was routed, or as first
     * read) and after it (read now); the "after" becomes the new "before". Null (= all chapters) when the file's
     * contracts or errors apply to every chapter, or when a deleted file was never read. Empty for files outside
     * the directory or not contract files.
     */
    override fun affectedChapters(changedFile: Path, chapters: List<ChapterRef>): Set<String>? {
        val file = changedFile.toAbsolutePath().normalize()
        if (file.parent != dir || !isCandidateName(file)) return emptySet()
        val before = lastSeen[file]
        val after: Attribution? = if (Files.isRegularFile(file)) {
            load(file).attribution.also { lastSeen[file] = it }
        } else {
            lastSeen.remove(file)
            null
        }
        if (before == null && after == null) return null
        val ids = LinkedHashSet<String>()
        for (attribution in listOfNotNull(before, after)) {
            when (attribution) {
                is Attribution.Declared -> attribution.declaration.resolve(chapters).mapTo(ids) { it.id }
                Attribution.Ignored -> Unit
                is Attribution.Unattributed -> return null
            }
        }
        return ids
    }

    private fun scan(): Scan {
        if (!Files.exists(dir)) return Scan(emptyList(), null, missing = true)
        if (!Files.isDirectory(dir)) {
            return Scan(emptyList(), ContractWarning("Contracts directory is not a directory", Severity.ERROR, display(dir)), false)
        }
        val paths = try {
            ContractFiles.list(dir) { Files.isRegularFile(it) && isCandidateName(it) }
        } catch (e: IOException) {
            val warning = ContractWarning(
                "Cannot list contracts directory: ${e.message ?: e::class.simpleName}", Severity.ERROR, display(dir),
            )
            return Scan(emptyList(), warning, false)
        }
        val files = paths
            .sortedWith(compareBy<Path>({ it.fileName.toString().lowercase() }, { it.fileName.toString() }))
            .map(::load)
        return Scan(files, null, false)
    }

    private fun load(path: Path): LoadedFile {
        val display = display(path)
        val content = ContractFiles.read(path, display)
        val attribution = attribute(content, display)
        lastSeen.putIfAbsent(path.toAbsolutePath().normalize(), attribution)
        return LoadedFile(display, content, attribution)
    }

    private fun attribute(content: ContractFileContent, display: String): Attribution {
        content.chapter?.let { return Attribution.Declared(it) }
        val errors = content.errors
        if (content.contracts.isEmpty() && errors.isEmpty()) return Attribution.Ignored
        val noChapter = if (content.contracts.isEmpty()) {
            emptyList()
        } else {
            val count = content.contracts.size
            listOf(
                ContractWarning(
                    "Declares no chapter, so its $count contract${if (count == 1) "" else "s"} apply to no chapter; " +
                        "add 'chapter: <chapter id, order number or title>'",
                    Severity.ERROR, display,
                )
            )
        }
        return Attribution.Unattributed(errors + noChapter)
    }

    private fun resolutionProblems(
        declaration: ChapterDeclaration,
        chapters: List<ChapterRef>,
        display: String,
    ): List<ContractWarning> {
        val matches = declaration.resolve(chapters)
        return when {
            matches.isEmpty() -> {
                val hint = declaration.suggestion(chapters)?.let { "; did you mean ${ChapterDeclaration.describe(it)}?" } ?: ""
                listOf(
                    ContractWarning(
                        "chapter: '${declaration.value}' matches no chapter in the manuscript, so its contracts are " +
                            "not used$hint",
                        Severity.WARNING, display, declaration.line,
                    )
                )
            }
            matches.size > 1 -> {
                val how = matches.joinToString(", ") { ref ->
                    "${ChapterDeclaration.describe(ref)} by ${declaration.matchKind(ref)?.name?.lowercase()}"
                }
                listOf(
                    ContractWarning(
                        "chapter: '${declaration.value}' matches ${matches.size} chapters ($how); its contracts " +
                            "apply to all of them. Use the chapter id to pick one",
                        Severity.WARNING, display, declaration.line,
                    )
                )
            }
            else -> emptyList()
        }
    }

    private fun isCandidateName(path: Path): Boolean {
        val name = path.fileName?.toString() ?: return false
        return ContractFiles.isContractFile(path) && !ContractFiles.isIgnoredName(name)
    }

    private fun display(path: Path): String = ContractFiles.display(path, base)
}
