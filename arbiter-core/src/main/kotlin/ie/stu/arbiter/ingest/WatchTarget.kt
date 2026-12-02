package ie.stu.arbiter.ingest

import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.PathMatcher

/**
 * A directory to watch for changes, with glob filters.
 *
 * Globs use `java.nio.file.FileSystem.getPathMatcher("glob:…")` syntax and are matched against the changed
 * file's path **relative to [directory]**. Always write them with `/` separators; they work on Windows too.
 * Note that a single star does not cross directory boundaries and a double star does: the glob `*.bak` matches
 * only files directly in [directory], while a double star, a slash and `*.bak` matches only files in
 * subdirectories, so list both to cover every level.
 * Matching is case-insensitive on Windows (platform behaviour).
 *
 * @property directory the directory to watch (absolute, or relative to the working directory).
 * @property recursive whether files in subdirectories are watched too.
 * @property include a changed file is relevant only if it matches at least one of these globs.
 * @property exclude a changed file is ignored if it matches any of these globs (applied after [include]).
 */
data class WatchTarget(
    val directory: Path,
    val recursive: Boolean,
    val include: List<String> = listOf("**"),
    val exclude: List<String> = emptyList(),
) {
    private val includeMatchers: List<PathMatcher> by lazy { include.map(::matcher) }
    private val excludeMatchers: List<PathMatcher> by lazy { exclude.map(::matcher) }

    /**
     * True when [file] is covered by this target: it lies under [directory] (directly, unless [recursive]),
     * matches an [include] glob and no [exclude] glob. Paths are compared after `toAbsolutePath().normalize()`;
     * the file does not need to exist (deletions are changes too).
     */
    fun matches(file: Path): Boolean {
        val dir = directory.toAbsolutePath().normalize()
        val target = file.toAbsolutePath().normalize()
        if (!target.startsWith(dir) || target == dir) return false
        val relative = dir.relativize(target)
        if (!recursive && relative.nameCount != 1) return false
        return includeMatchers.any { it.matches(relative) } && excludeMatchers.none { it.matches(relative) }
    }

    companion object {
        /** A non-recursive target covering exactly one file. Glob metacharacters in the name are escaped. */
        fun forFile(file: Path): WatchTarget {
            val absolute = file.toAbsolutePath().normalize()
            val parent = absolute.parent ?: absolute.root
            return WatchTarget(parent, recursive = false, include = listOf(escapeGlob(absolute.fileName.toString())))
        }

        /** Escapes the glob metacharacters `\ * ? [ ] { } ,` in a literal file or directory name. */
        fun escapeGlob(literal: String): String = buildString {
            for (c in literal) {
                if (c in "\\*?[]{},") append('\\')
                append(c)
            }
        }

        private fun matcher(glob: String): PathMatcher = FileSystems.getDefault().getPathMatcher("glob:$glob")
    }
}
