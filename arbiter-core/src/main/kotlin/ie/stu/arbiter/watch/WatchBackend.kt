package ie.stu.arbiter.watch

import java.io.Closeable
import java.nio.file.FileSystem
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchEvent
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.util.concurrent.TimeUnit
import kotlin.time.Duration

/**
 * The part of `java.nio.file.WatchService` that [NativeFileWatcher] uses, behind an interface so tests can drive
 * the watcher with scripted events (including `OVERFLOW`, which cannot be provoked reliably on a real system).
 */
internal interface WatchBackend : Closeable {
    /**
     * True when one registration can cover a whole directory tree (Windows' `FILE_TREE` modifier): then
     * recursive targets register only their root, and new subdirectories are covered automatically.
     */
    val supportsTree: Boolean

    /**
     * Registers [dir] for create, delete and modify events (its whole subtree when [tree]).
     *
     * @throws java.nio.file.NoSuchFileException if [dir] does not exist.
     * @throws java.nio.file.NotDirectoryException if [dir] is not a directory.
     * @throws java.io.IOException for other registration failures.
     */
    fun register(dir: Path, tree: Boolean): WatchKey

    /**
     * Waits up to [timeout] for a signalled key.
     *
     * @return the key, or null on timeout.
     * @throws java.nio.file.ClosedWatchServiceException once [close] has been called (also wakes a waiting call).
     */
    fun poll(timeout: Duration): WatchKey?
}

/**
 * The real backend: the platform `WatchService`, with `FILE_TREE` registrations on Windows.
 *
 * @param allowTree false forces per-directory registration everywhere (tests use it to exercise, on Windows, the
 *   mode other platforms use).
 */
internal class NioWatchBackend(
    fileSystem: FileSystem = FileSystems.getDefault(),
    allowTree: Boolean = true,
) : WatchBackend {
    private val service: WatchService = fileSystem.newWatchService()

    override val supportsTree: Boolean = allowTree && FILE_TREE != null && isWindows()

    override fun register(dir: Path, tree: Boolean): WatchKey {
        val modifiers = if (tree && supportsTree) arrayOf(FILE_TREE!!) else emptyArray()
        return dir.register(service, KINDS, *modifiers)
    }

    override fun poll(timeout: Duration): WatchKey? = service.poll(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)

    override fun close() = service.close()

    private companion object {
        val KINDS: Array<WatchEvent.Kind<*>> = arrayOf(
            StandardWatchEventKinds.ENTRY_CREATE,
            StandardWatchEventKinds.ENTRY_DELETE,
            StandardWatchEventKinds.ENTRY_MODIFY,
        )

        /**
         * `com.sun.nio.file.ExtendedWatchEventModifier.FILE_TREE` (module `jdk.unsupported`), looked up
         * reflectively so a runtime without it falls back to per-directory registration instead of failing.
         */
        val FILE_TREE: WatchEvent.Modifier? = try {
            val type = Class.forName("com.sun.nio.file.ExtendedWatchEventModifier")
            type.enumConstants.filterIsInstance<WatchEvent.Modifier>().firstOrNull { it.name() == "FILE_TREE" }
        } catch (e: ReflectiveOperationException) {
            null
        } catch (e: LinkageError) {
            null
        }

        fun isWindows(): Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
    }
}
