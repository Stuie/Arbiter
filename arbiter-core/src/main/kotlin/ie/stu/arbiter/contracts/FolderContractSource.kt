package ie.stu.arbiter.contracts

import ie.stu.arbiter.FileReadException
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.FolderSource
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.WatchTarget
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Contracts that live inside each chapter folder of a `folder` manuscript source (the CLAUDE.md layout
 * `chapters/NN/draft.md` + `chapters/NN/contracts.yaml`; decision 0304).
 *
 * - The chapters folder is the one the `folder` manuscript source uses: [root], or its `chapters` subfolder when
 *   [root] has no chapter folders but holds a `chapters` folder ([FolderSource.chaptersRoot]; decision 0900).
 * - A chapter's folder is the folder directly under the chapters folder that holds one of the chapter's source
 *   files; failing that, the folder whose name, or slugified name, equals the chapter id.
 * - The folder's `contracts.yaml`, `contracts.yml` and `contracts.md` (any that exist, in that order) apply to
 *   that chapter without a `chapter:` key. Several files merge; a repeated path is an ERROR and the later
 *   contract is dropped.
 * - A file whose `chapter:` names a different chapter still applies to its folder's chapter, with a WARNING.
 *
 * [lint] reports contract files in folders that are not chapters, and unreadable or malformed files.
 *
 * @property root the `folder` source's configured path (the chapters folder, or the novel folder holding it).
 * @param projectDir files inside it are shown relative to it (with `/`); null shows absolute paths.
 */
class FolderContractSource(
    val root: Path,
    projectDir: Path? = null,
) : ContractSource {

    private val configuredRoot: Path = root.toAbsolutePath().normalize()
    private val base: Path? = projectDir?.toAbsolutePath()?.normalize()

    /** The effective chapters folder, worked out on every call like the manuscript source does. */
    private val rootDir: Path
        get() = try {
            FolderSource.chaptersRoot(configuredRoot)
        } catch (e: FileReadException) {
            configuredRoot
        }

    override fun contractsFor(chapter: ManuscriptChapter): ContractSet {
        val folder = folderFor(chapter) ?: return ContractSet.EMPTY
        val parts = contractFilesIn(folder).map { file ->
            val display = ContractFiles.display(file, base)
            val content = ContractFiles.read(file, display)
            val declaration = content.chapter
            val mismatch = if (content.usable && declaration != null && !declaration.matches(chapter.ref)) {
                ContractWarning(
                    "chapter: '${declaration.value}' does not name this folder's chapter " +
                        "${ChapterDeclaration.describe(chapter.ref)}; the file applies to the folder's chapter",
                    Severity.WARNING, display, declaration.line,
                )
            } else {
                null
            }
            ContractSet(content.contracts, content.warnings + listOfNotNull(mismatch), listOf(display))
        }
        return ContractMerger.merge(parts)
    }

    override fun watchTargets(): List<WatchTarget> = listOf(
        WatchTarget(rootDir, recursive = true, include = FILE_NAMES.map { "*/$it" })
    )

    override fun lint(chapters: List<ChapterRef>): List<ContractWarning> {
        val rootDir = rootDir
        if (!Files.isDirectory(rootDir)) return emptyList()
        val folders = try {
            ContractFiles.list(rootDir) { Files.isDirectory(it) }
        } catch (e: IOException) {
            return listOf(
                ContractWarning(
                    "Cannot list chapter folders: ${e.message ?: e::class.simpleName}",
                    Severity.ERROR, ContractFiles.display(rootDir, base),
                )
            )
        }
        val out = ArrayList<ContractWarning>()
        for (folder in folders.sortedBy { it.fileName.toString() }) {
            val files = contractFilesIn(folder)
            if (files.isEmpty()) continue
            val name = folder.fileName.toString()
            val isChapter = chapters.any { it.id == name || it.id == ChapterRef.slugify(name) }
            for (file in files) {
                val display = ContractFiles.display(file, base)
                if (!isChapter) {
                    out += ContractWarning(
                        "Contracts file is in folder '$name', which is not a chapter of the manuscript; ignored",
                        Severity.WARNING, display,
                    )
                }
                val content = ContractFiles.read(file, display)
                if (!content.usable) out += content.errors
            }
        }
        return out
    }

    /**
     * The chapter whose folder holds [changedFile], if it is one of the per-folder contract files; null (= all)
     * when no chapter matches the folder name; empty for any other file.
     */
    override fun affectedChapters(changedFile: Path, chapters: List<ChapterRef>): Set<String>? {
        if (watchTargets().none { it.matches(changedFile) }) return emptySet()
        val name = changedFile.toAbsolutePath().normalize().parent?.fileName?.toString() ?: return null
        val ids = chapters.filter { it.id == name || it.id == ChapterRef.slugify(name) }.map { it.id }.toSet()
        return ids.ifEmpty { null }
    }

    private fun folderFor(chapter: ManuscriptChapter): Path? {
        val rootDir = rootDir
        chapter.sourceFiles
            .map { it.toAbsolutePath().normalize() }
            .firstOrNull { it.parent?.parent == rootDir }
            ?.let { return it.parent }
        val folders = try {
            if (!Files.isDirectory(rootDir)) return null
            ContractFiles.list(rootDir) { Files.isDirectory(it) }
        } catch (e: IOException) {
            return null
        }
        val id = chapter.ref.id
        return folders.firstOrNull { it.fileName.toString() == id }
            ?: folders.sortedBy { it.fileName.toString() }.firstOrNull { ChapterRef.slugify(it.fileName.toString()) == id }
    }

    private fun contractFilesIn(folder: Path): List<Path> =
        FILE_NAMES.map { folder.resolve(it) }.filter { Files.isRegularFile(it) }

    companion object {
        /** The contract file names looked for in each chapter folder, in merge order. */
        val FILE_NAMES: List<String> = listOf("contracts.yaml", "contracts.yml", "contracts.md")
    }
}
