package ie.stu.arbiter.watch

import ie.stu.arbiter.ingest.WatchTarget
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.FileVisitResult
import java.nio.file.FileVisitor
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Path
import java.nio.file.PathMatcher
import java.nio.file.attribute.BasicFileAttributes

/**
 * A [WatchTarget] with its directory made absolute and normalized (the form [WatchTarget.matches] compares in),
 * plus the walking and pruning logic both watchers share.
 */
internal class ResolvedTarget(val target: WatchTarget) {
    /** [WatchTarget.directory], absolute and normalized. Paths reported by the watchers are built from this. */
    val dir: Path = target.directory.toAbsolutePath().normalize()

    val recursive: Boolean get() = target.recursive

    /**
     * Exclude globs that end in a slash and a double star, minus that suffix. When one of these prefixes matches
     * a directory's relative path, every file below that directory is excluded, so the directory need not be
     * walked or registered at all (Neo's `snapshots` folder is the motivating case).
     */
    private val prunePrefixes: List<PathMatcher> = target.exclude
        .filter { it.endsWith(PRUNE_SUFFIX) && it.length > PRUNE_SUFFIX.length }
        .map { FileSystems.getDefault().getPathMatcher("glob:" + it.removeSuffix(PRUNE_SUFFIX)) }

    /** See [WatchTarget.matches]. */
    fun matches(file: Path): Boolean = target.matches(file)

    /**
     * True when files directly inside [directory] can match this target: [directory] is [dir] itself, or a
     * subdirectory of it (recursive targets only) that is not pruned by an exclude glob at any level.
     */
    fun covers(directory: Path): Boolean {
        if (directory == dir) return true
        if (!recursive || !directory.startsWith(dir)) return false
        val relative = dir.relativize(directory)
        return (1..relative.nameCount).none { prunes(relative.subpath(0, it)) }
    }

    /** True when an exclude glob rules out every file under the directory at [relative] (relative to [dir]). */
    fun prunes(relative: Path): Boolean = prunePrefixes.any { it.matches(relative) }

    /**
     * Walks [start] (this target's [dir] or a directory it [covers]) without following links.
     *
     * @param onDirectory called for every directory whose files can match, [start] included, before its entries
     *   are visited (so a watcher can register it before reading it).
     * @param onFile called for every non-directory entry this target [matches].
     * @return how the walk went; [WalkOutcome.MISSING] and [WalkOutcome.UNREADABLE] describe [start] itself.
     *   Entries that vanish or cannot be read during the walk are skipped silently.
     */
    fun walk(
        start: Path = dir,
        onDirectory: (Path) -> Unit = {},
        onFile: (Path, BasicFileAttributes) -> Unit,
    ): WalkOutcome {
        val rootAttributes = try {
            Files.readAttributes(start, BasicFileAttributes::class.java) // a link at the start itself is followed
        } catch (e: NoSuchFileException) {
            return WalkOutcome.MISSING
        } catch (e: IOException) {
            return WalkOutcome.UNREADABLE
        }
        if (!rootAttributes.isDirectory) return WalkOutcome.MISSING
        // walkFileTree never descends into a start that is a symbolic link, so walk the link's target and report
        // paths under [start], the form the sources and the event-driven paths use. Links inside are not followed.
        val walkRoot = if (Files.isSymbolicLink(start)) {
            try {
                start.toRealPath()
            } catch (e: IOException) {
                return WalkOutcome.UNREADABLE
            }
        } else {
            start
        }

        fun visible(path: Path): Path =
            if (walkRoot === start) path else start.resolve(walkRoot.relativize(path).toString())

        // A non-recursive target only ever sees the direct children of its own directory.
        val maxDepth = if (recursive) Int.MAX_VALUE else 1
        var outcome = WalkOutcome.OK
        Files.walkFileTree(walkRoot, emptySet(), maxDepth, object : FileVisitor<Path> {
            override fun preVisitDirectory(directory: Path, attrs: BasicFileAttributes): FileVisitResult {
                val path = visible(directory)
                if (path != start && !covers(path)) return FileVisitResult.SKIP_SUBTREE
                onDirectory(path)
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                // At maxDepth, directories are reported as files: skip them.
                if (attrs.isDirectory) return FileVisitResult.CONTINUE
                val path = visible(file)
                if (matches(path)) onFile(path, attrs)
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                if (file == walkRoot) {
                    outcome = if (exc is NoSuchFileException || exc is NotDirectoryException) {
                        WalkOutcome.MISSING
                    } else {
                        WalkOutcome.UNREADABLE
                    }
                }
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(directory: Path, exc: IOException?): FileVisitResult =
                FileVisitResult.CONTINUE
        })
        return outcome
    }

    private companion object {
        const val PRUNE_SUFFIX = "/**"
    }
}

/** Result of [ResolvedTarget.walk] for the starting directory. */
internal enum class WalkOutcome {
    /** The directory was walked (entries that failed individually were skipped). */
    OK,

    /** The directory does not exist (or is not a directory). */
    MISSING,

    /** The directory exists but could not be read (permissions, a disconnected network drive, ...). */
    UNREADABLE,
}
