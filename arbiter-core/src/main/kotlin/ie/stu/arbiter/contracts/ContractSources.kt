package ie.stu.arbiter.contracts

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.project.ContractsConfig
import ie.stu.arbiter.project.SourceConfig
import java.nio.file.Path

/**
 * Factory for [ContractSource]s. The CON workstream owns this body; the signature is frozen.
 */
object ContractSources {
    /**
     * Creates the contract source for a project.
     *
     * Target behaviour (CON): a composite of the contracts directory ([ContractsConfig.dir]), Neo outline cards
     * (when [ContractsConfig.outlineCards]) and, for `folder` sources, each chapter folder's own contracts file;
     * or exactly [legacyFile] in legacy mode.
     *
     * @param config the `contracts:` section.
     * @param projectDir directory that relative paths in [config] are resolved against.
     * @param legacyFile legacy mode: the single contracts file (no `chapter:` key) that applies to the one
     *   chapter. When set, [config]'s directory is not scanned (outline cards still apply if enabled).
     * @param source the project's manuscript source config, so `folder` sources can find each chapter folder's
     *   own contracts file; null when unknown.
     * @throws ConfigException if the configuration cannot be supported.
     *
     * Phase 1 stand-in: supports only [legacyFile] (a single YAML file).
     */
    fun create(
        config: ContractsConfig,
        projectDir: Path,
        legacyFile: Path? = null,
        source: SourceConfig? = null,
    ): ContractSource {
        if (legacyFile != null) return YamlFileContractSource(legacyFile)
        val sourceNote = if (source != null) " (source type ${source.type})" else ""
        throw ConfigException(
            "Contract directories are not supported yet: contracts.dir '${config.dir}' in $projectDir$sourceNote"
        )
    }
}
