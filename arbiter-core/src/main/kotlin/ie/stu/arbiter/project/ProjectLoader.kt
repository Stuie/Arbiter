package ie.stu.arbiter.project

import ie.stu.arbiter.ConfigException
import java.io.File
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Locale

/**
 * Finds and loads Arbiter projects (plan §3, §4 INT; decisions 0802, 0803).
 *
 * - **Project mode:** an `arbiter.yaml` found in the start directory or the nearest parent is parsed with
 *   [ProjectConfigParser]; relative paths resolve against the folder holding it.
 * - **Legacy mode** (no `arbiter.yaml` anywhere above the start directory):
 *   1. a start directory holding a draft (`draft.md`, else `draft.txt`) and a contracts file (`contracts.yaml`,
 *      `contracts.yml` or `contracts.md`) is one chapter verified against one contracts file, with the cache
 *      beside the contracts file;
 *   2. otherwise a start directory holding a `chapters/` folder whose subfolders hold drafts (or contracts files)
 *      is a `folder` source over `chapters/`, each chapter folder supplying its own contracts.
 * - **Paths:** every path in the returned config is absolute. A leading `~` means the user's home folder.
 * - **Cache:** `cache.dir` is resolved against the project directory, unless it lies inside a Neo library, in
 *   which case the cache moves to a per-project folder under [fallbackCacheRoot] with a warning (F28).
 *
 * Loading reads only `arbiter.yaml` and directory listings; it never creates or changes files.
 *
 * @param fallbackCacheRoot where caches go when the configured one would be inside a Neo library (per user,
 *   outside any project); [defaultFallbackCacheRoot] by default.
 * @param userHome what a leading `~` in a configured path expands to.
 */
class ProjectLoader(
    private val fallbackCacheRoot: Path = defaultFallbackCacheRoot(),
    private val userHome: Path = Path.of(System.getProperty("user.home")),
) {

    /**
     * The `arbiter.yaml` in [start] or the nearest parent folder, or null when there is none. [start] may be a
     * file, in which case the search starts in its folder.
     */
    fun find(start: Path): Path? {
        var dir: Path? = startDir(start)
        while (dir != null) {
            val candidate = dir.resolve(ProjectConfig.FILE_NAME)
            if (Files.isRegularFile(candidate)) return candidate
            dir = dir.parent
        }
        return null
    }

    /**
     * Loads the project for [start] (normally the working directory): the nearest `arbiter.yaml`, else a legacy
     * project synthesized from [start]'s own contents (see the class description).
     *
     * @throws ConfigException when `arbiter.yaml` cannot be read or is invalid, or when there is no
     *   `arbiter.yaml` and [start] is not a legacy chapter folder either (the message says what to do).
     */
    fun load(start: Path): Project {
        find(start)?.let { return loadConfig(it) }
        val dir = startDir(start)
        legacyPairIn(dir)?.let { (draft, contracts) -> return legacy(draft, contracts) }
        if (hasChapterFolders(dir.resolve(CHAPTERS_DIR))) return legacyFolder(dir)
        throw ConfigException(
            "No ${ProjectConfig.FILE_NAME} found in $dir or any folder above it, and $dir holds neither " +
                "draft.md with contracts.yaml nor a chapters/ folder of chapter folders. Run 'arbiter init' to " +
                "create a project, or give --draft and --contracts.",
        )
    }

    /**
     * Loads the project configured by [configFile]: an `arbiter.yaml` file, or a folder holding one (the CLI's
     * `--config`).
     *
     * @throws ConfigException when the file does not exist, cannot be read as UTF-8, or is invalid.
     */
    fun loadConfig(configFile: Path): Project {
        val absolute = configFile.toAbsolutePath().normalize()
        val file = if (Files.isDirectory(absolute)) absolute.resolve(ProjectConfig.FILE_NAME) else absolute
        if (!Files.isRegularFile(file)) throw ConfigException("Config file not found: $file", file.toString())
        val text = try {
            Files.readString(file)
        } catch (e: CharacterCodingException) {
            throw ConfigException("$file is not valid UTF-8 text", file.toString(), cause = e)
        } catch (e: IOException) {
            throw ConfigException("Cannot read $file: ${e.message ?: e::class.simpleName}", file.toString(), cause = e)
        }
        val config = ProjectConfigParser.parse(text, file.toString())
        return fromConfig(config, file.parent, ProjectOrigin.ConfigFile(file))
    }

    /**
     * Legacy single-file mode (`--draft F --contracts F`, or `draft.md` + `contracts.yaml` in the working
     * directory): [draft] is the one chapter and [contracts] applies to it; the project directory, and so the
     * cache's parent, is the contracts file's folder (plan §3). The files are not opened here.
     */
    fun legacy(draft: Path, contracts: Path): Project {
        val draftPath = draft.toAbsolutePath().normalize()
        val contractsPath = contracts.toAbsolutePath().normalize()
        val dir = contractsPath.parent ?: draftPath.parent
        val config = ProjectConfig(source = SourceConfig(SourceType.FILE, draftPath.toString()))
        return fromConfig(config, dir, ProjectOrigin.LegacyPair(draftPath, contractsPath))
    }

    /**
     * Legacy folder mode: the CLAUDE.md layout `dir/chapters/NN/draft.md` (+ `contracts.yaml`) as a `folder`
     * source with default settings.
     */
    fun legacyFolder(dir: Path): Project {
        val projectDir = dir.toAbsolutePath().normalize()
        val chapters = projectDir.resolve(CHAPTERS_DIR)
        val config = ProjectConfig(source = SourceConfig(SourceType.FOLDER, chapters.toString()))
        return fromConfig(config, projectDir, ProjectOrigin.LegacyFolder(chapters))
    }

    /**
     * A project for [config] whose relative paths resolve against [dir]: paths are made absolute (`~` expanded)
     * and the cache directory is resolved (see the class description). Use this for configurations built in
     * memory, and after changing a loaded project's `source`, `contracts` or `cache` section.
     *
     * @throws ConfigException when a configured path is not a valid path on this system.
     */
    fun fromConfig(config: ProjectConfig, dir: Path, origin: ProjectOrigin = ProjectOrigin.InMemory): Project {
        val projectDir = dir.toAbsolutePath().normalize()
        val sourcePath = resolve(projectDir, config.source.path, "source.path")
        val contractsDir = resolve(projectDir, config.contracts.dir, "contracts.dir")
        val cacheDir = resolve(projectDir, config.cache.dir, "cache.dir")
        val resolved = config.copy(
            source = config.source.copy(path = sourcePath.toString()),
            contracts = config.contracts.copy(dir = contractsDir.toString()),
            cache = config.cache.copy(dir = cacheDir.toString()),
        )
        val warnings = mutableListOf<String>()
        val effectiveCache = if (resolved.cache.enabled) safeCacheDir(cacheDir, projectDir, resolved.source, warnings) else null
        return Project(
            dir = projectDir,
            config = resolved,
            origin = origin,
            cacheDir = effectiveCache,
            warnings = warnings,
        )
    }

    private fun safeCacheDir(wanted: Path, projectDir: Path, source: SourceConfig, warnings: MutableList<String>): Path? {
        val knownRoots = if (source.type == SourceType.NEO) NeoLibraryGuard.rootsFor(Path.of(source.path)) else emptyList()
        val library = NeoLibraryGuard.libraryContaining(wanted, knownRoots) ?: return wanted
        val fallback = fallbackCacheRoot.toAbsolutePath().normalize().resolve(projectKey(projectDir))
        if (NeoLibraryGuard.libraryContaining(fallback, knownRoots) != null) {
            warnings += "cache.dir $wanted is inside the Neo library $library, and so is the fallback $fallback; " +
                "Arbiter never writes into a Neo library, so caching is off. Set cache.dir to a folder outside it."
            return null
        }
        warnings += "cache.dir $wanted is inside the Neo library $library; Arbiter never writes into a Neo library, " +
            "so results are cached in $fallback instead. Set cache.dir to a folder outside the library to choose " +
            "the location yourself."
        return fallback
    }

    private fun resolve(projectDir: Path, value: String, key: String): Path = try {
        projectDir.resolve(expandHome(value.trim())).normalize()
    } catch (e: InvalidPathException) {
        throw ConfigException("$key '$value' is not a valid path: ${e.reason}", cause = e)
    }

    private fun expandHome(value: String): String = when {
        value == "~" -> userHome.toString()
        value.startsWith("~/") || value.startsWith("~\\") -> userHome.resolve(value.substring(2)).toString()
        else -> value
    }

    private fun startDir(start: Path): Path {
        val absolute = start.toAbsolutePath().normalize()
        return if (Files.isRegularFile(absolute)) absolute.parent else absolute
    }

    private fun legacyPairIn(dir: Path): Pair<Path, Path>? {
        val draft = DRAFT_FILES.map(dir::resolve).firstOrNull(Files::isRegularFile) ?: return null
        val contracts = CONTRACT_FILES.map(dir::resolve).firstOrNull(Files::isRegularFile) ?: return null
        return draft to contracts
    }

    private fun hasChapterFolders(chapters: Path): Boolean {
        if (!Files.isDirectory(chapters)) return false
        return try {
            Files.newDirectoryStream(chapters).use { stream ->
                stream.any { sub ->
                    Files.isDirectory(sub) && !sub.fileName.toString().startsWith(".") &&
                        (DRAFT_FILES + CONTRACT_FILES).any { Files.isRegularFile(sub.resolve(it)) }
                }
            }
        } catch (e: IOException) {
            false
        }
    }

    companion object {
        /** Draft file names recognised in legacy mode, in order of preference. */
        val DRAFT_FILES: List<String> = listOf("draft.md", "draft.txt")

        /** Contracts file names recognised in legacy mode, in order of preference. */
        val CONTRACT_FILES: List<String> = listOf("contracts.yaml", "contracts.yml", "contracts.md")

        /** The chapters folder of the legacy folder layout. */
        const val CHAPTERS_DIR: String = "chapters"

        /**
         * The per-user folder for caches that cannot live in their project: `%LOCALAPPDATA%\Arbiter\cache` on
         * Windows, `~/Library/Caches/Arbiter` on macOS, `$XDG_CACHE_HOME/arbiter` (or `~/.cache/arbiter`)
         * elsewhere. Computed from the environment only; nothing is created.
         */
        fun defaultFallbackCacheRoot(env: (String) -> String? = System::getenv): Path {
            val home = Path.of(System.getProperty("user.home"))
            val os = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
            return when {
                os.contains("win") ->
                    (env("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(Path::of) ?: home.resolve("AppData").resolve("Local"))
                        .resolve("Arbiter").resolve("cache")
                os.contains("mac") -> home.resolve("Library").resolve("Caches").resolve("Arbiter")
                else ->
                    (env("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }?.let(Path::of) ?: home.resolve(".cache"))
                        .resolve("arbiter")
            }
        }

        /**
         * A stable folder name for [projectDir] under the fallback cache root: the folder's name (made safe) plus
         * a hash of its full path (case-folded on Windows, whose paths are case-insensitive).
         */
        internal fun projectKey(projectDir: Path): String {
            val text = projectDir.toString().let { if (File.separatorChar == '\\') it.lowercase(Locale.ROOT) else it }
            val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            val hash = digest.take(6).joinToString("") { "%02x".format(it) }
            val name = projectDir.fileName?.toString().orEmpty()
                .replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-', '.').take(40).ifEmpty { "project" }
            return "$name-$hash"
        }
    }
}
