package ie.stu.arbiter.ingest

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.ingest.pipeline.IngestPipeline
import ie.stu.arbiter.project.IngestConfig
import ie.stu.arbiter.project.SourceConfig
import ie.stu.arbiter.project.SourceType
import ie.stu.arbiter.project.SplitMode
import java.nio.file.Path
import java.util.regex.PatternSyntaxException

/**
 * Factory for [ManuscriptSource]s (plan F21). The signature is frozen; the ING workstream owns this body.
 */
object ManuscriptSources {
    /**
     * Creates the manuscript source described by [config], cleaning text with [ingest] (preset resolved with
     * `IngestPreset.resolveFor(config)`, then the configured rules).
     *
     * | type | source | path |
     * |---|---|---|
     * | `file` | [SingleFileSource] | the `.md`/`.txt` chapter |
     * | `markdown` | [MarkdownManuscriptSource] | the manuscript, split by `split` |
     * | `docx` | [DocxManuscriptSource] | the `.docx` manuscript, split by `split` |
     * | `folder` | [FolderSource] | the chapters folder (`chapters/NN/draft.md`) |
     * | `neo` | [NeoLibrarySource] | the Neo library folder; `book` picks the book |
     *
     * Creating a source does no I/O; problems with the files surface from `chapters()`/`load()` as
     * `SourceException`/`FileReadException`.
     *
     * @param config the `source:` section; relative paths resolve against [projectDir].
     * @param ingest the `ingest:` section.
     * @param projectDir the project directory (where `arbiter.yaml` lives, or the legacy working directory).
     * @throws ConfigException if the configuration is unusable: an empty path, a `.docx` file given as type
     *   `file`, a missing or invalid `split_pattern`, or an invalid ingest rule.
     */
    fun create(config: SourceConfig, ingest: IngestConfig, projectDir: Path): ManuscriptSource {
        if (config.path.isBlank()) throw ConfigException("source.path must not be empty")
        val path = config.resolvePath(projectDir)
        return when (config.type) {
            SourceType.FILE -> {
                if (path.fileName?.toString()?.endsWith(".docx", ignoreCase = true) == true) {
                    throw ConfigException("source.path '${config.path}' is a Word file; use 'type: docx' for .docx manuscripts")
                }
                SingleFileSource(path, ingest = IngestConfig(ingest.preset.resolveFor(config), ingest.rules))
            }
            SourceType.MARKDOWN ->
                MarkdownManuscriptSource(path, config.effectiveSplit, splitPattern(config), IngestPipeline.create(ingest, config))
            SourceType.DOCX ->
                DocxManuscriptSource(path, config.effectiveSplit, splitPattern(config), IngestPipeline.create(ingest, config))
            SourceType.FOLDER -> FolderSource(path, ingest)
            SourceType.NEO -> NeoLibrarySource(path, config.book, IngestPipeline.create(ingest, config))
        }
    }

    private fun splitPattern(config: SourceConfig): Regex? {
        if (config.effectiveSplit != SplitMode.PATTERN) return null
        val pattern = config.splitPattern?.takeIf { it.isNotBlank() }
            ?: throw ConfigException("source.split_pattern is required when 'split: pattern'")
        return try {
            Regex(pattern)
        } catch (e: PatternSyntaxException) {
            throw ConfigException("source.split_pattern is not a valid regex: ${e.description}", cause = e)
        }
    }
}
