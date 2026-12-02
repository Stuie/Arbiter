package ie.stu.arbiter.contracts

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.project.ContractsConfig
import ie.stu.arbiter.project.SourceConfig
import ie.stu.arbiter.project.SourceType
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Factory for [ContractSource]s. The CON workstream owns this body; the signature is frozen.
 */
object ContractSources {
    /**
     * Creates the contract source for a project: a [CompositeContractSource] (paths unique across all parts, with
     * [ContractLinter] warnings added to every set) of, in this order:
     *
     * - **Legacy mode** ([legacyFile] set): a [SingleFileContractSource] for exactly that file (YAML or Markdown by
     *   extension) applied to the one chapter. [config]'s directory is not scanned.
     * - **Project mode** ([legacyFile] null):
     *   - for a `folder` [source], a [FolderContractSource] reading each chapter folder's own
     *     `contracts.yaml`/`contracts.yml`/`contracts.md`;
     *   - a [ContractDirectorySource] for [ContractsConfig.dir] resolved against [projectDir] (a missing directory
     *     is fine; `lint` mentions it as INFO unless the source is a `folder`, where per-folder files are usual).
     * - In both modes, an [OutlineCardContractSource] when [ContractsConfig.outlineCards] is true.
     *
     * The sources never throw for file problems (decision 0104): unreadable or malformed files become
     * [Severity.ERROR] warnings.
     *
     * @param config the `contracts:` section.
     * @param projectDir directory that relative paths in [config] (and [source]) are resolved against.
     * @param legacyFile legacy mode: the single contracts file (no `chapter:` key needed) that applies to the one
     *   chapter.
     * @param source the project's manuscript source config, so `folder` sources can find each chapter folder's
     *   own contracts file; null when unknown.
     * @throws ConfigException if `contracts.dir` is blank or a path is not valid on this system.
     */
    fun create(
        config: ContractsConfig,
        projectDir: Path,
        legacyFile: Path? = null,
        source: SourceConfig? = null,
    ): ContractSource {
        val parts = ArrayList<ContractSource>()
        try {
            if (legacyFile != null) {
                parts += SingleFileContractSource(legacyFile)
            } else {
                if (config.dir.isBlank()) throw ConfigException("contracts.dir must not be empty")
                val folderSource = source?.type == SourceType.FOLDER
                if (source != null && folderSource) {
                    parts += FolderContractSource(source.resolvePath(projectDir), projectDir)
                }
                parts += ContractDirectorySource(
                    config.resolveDir(projectDir),
                    projectDir,
                    reportMissingDirectory = !folderSource,
                )
            }
        } catch (e: InvalidPathException) {
            throw ConfigException("Invalid contracts path: ${e.message}", cause = e)
        }
        if (config.outlineCards) parts += OutlineCardContractSource()
        return CompositeContractSource(parts)
    }
}
