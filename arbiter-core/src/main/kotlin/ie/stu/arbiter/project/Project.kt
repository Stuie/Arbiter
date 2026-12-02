package ie.stu.arbiter.project

import java.nio.file.Path

/**
 * A loaded Arbiter project: the configuration plus everything resolved from where it was found. Build one with
 * [ProjectLoader]; open it with `Arbiter.open`.
 *
 * Every path in [config] is absolute (relative paths and a leading `~` were resolved by the loader), so the
 * config no longer depends on the working directory. Copying a project with a changed `llm` or `verify`
 * section (CLI overrides such as `--model` or `--strategy`) is fine; a changed `source`, `contracts` or `cache`
 * section must go through [ProjectLoader.fromConfig] again so its paths and [cacheDir] are re-resolved.
 *
 * @property dir the project directory: where `arbiter.yaml` lives, or the legacy working directory (the
 *   contracts file's folder in legacy single-file mode). Absolute and normalized.
 * @property config the configuration with absolute paths.
 * @property origin how the project was found.
 * @property cacheDir where results are cached (absolute), or null when `cache.enabled` is false. Never inside a
 *   Neo library (finding F28, decision 0803).
 * @property legacyContractsFile legacy single-file mode: the one contracts file that applies to the one chapter.
 * @property warnings things the author should know about how the project was resolved (for example a cache
 *   directory moved out of a Neo library). Shown by `doctor`; front ends may print them too.
 */
data class Project(
    val dir: Path,
    val config: ProjectConfig,
    val origin: ProjectOrigin,
    val cacheDir: Path?,
    val legacyContractsFile: Path? = (origin as? ProjectOrigin.LegacyPair)?.contracts,
    val warnings: List<String> = emptyList(),
) {
    /** True in legacy mode (no `arbiter.yaml`). */
    val isLegacy: Boolean get() = origin is ProjectOrigin.LegacyPair || origin is ProjectOrigin.LegacyFolder

    /** A one-line, human-readable description of where the project came from. */
    val description: String
        get() = when (origin) {
            is ProjectOrigin.ConfigFile -> "${origin.file}"
            is ProjectOrigin.LegacyPair -> "legacy mode: ${origin.draft.fileName} + ${origin.contracts.fileName} in $dir"
            is ProjectOrigin.LegacyFolder -> "legacy mode: chapter folders in ${origin.chaptersDir}"
            ProjectOrigin.InMemory -> "in-memory configuration for $dir"
        }
}

/** How a [Project] was found (plan §3). */
sealed interface ProjectOrigin {
    /** Loaded from an `arbiter.yaml` at [file]. */
    data class ConfigFile(val file: Path) : ProjectOrigin

    /** Legacy mode: one [draft] verified against one [contracts] file (no `arbiter.yaml`). */
    data class LegacyPair(val draft: Path, val contracts: Path) : ProjectOrigin

    /** Legacy mode: the `chapters/NN/draft.md` layout from CLAUDE.md under [chaptersDir] (no `arbiter.yaml`). */
    data class LegacyFolder(val chaptersDir: Path) : ProjectOrigin

    /** Built from a configuration held in memory (tests, `arbiter init`, a GUI). */
    data object InMemory : ProjectOrigin
}
