package ie.stu.arbiter.ingest

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.project.IngestConfig
import ie.stu.arbiter.project.SourceConfig
import ie.stu.arbiter.project.SourceType
import java.nio.file.Path

/**
 * Factory for [ManuscriptSource]s. The ING workstream owns this body; the signature is frozen.
 */
object ManuscriptSources {
    /**
     * Creates the manuscript source described by [config], cleaning text with [ingest] (preset resolved with
     * `IngestPreset.resolveFor(config)`, then the configured rules).
     *
     * @param config the `source:` section; relative paths resolve against [projectDir].
     * @param ingest the `ingest:` section.
     * @param projectDir the project directory (where `arbiter.yaml` lives, or the legacy working directory).
     * @throws ConfigException if the source type is not supported or the configuration is unusable.
     *
     * Phase 1 stand-in: supports only [SourceType.FILE], and ignores [ingest].
     */
    fun create(config: SourceConfig, ingest: IngestConfig, projectDir: Path): ManuscriptSource = when (config.type) {
        SourceType.FILE -> SingleFileSource(config.resolvePath(projectDir))
        else -> throw ConfigException("Source type '${config.type.name.lowercase()}' is not supported yet")
    }
}
