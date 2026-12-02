package ie.stu.arbiter.project

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Tells whether a path lies inside a Neo library, where Arbiter must never write (finding F28, decisions 0006,
 * 0803). Used for the cache directory; front ends should use it before writing anything else (for example
 * `arbiter init` scaffolding files).
 *
 * A folder counts as Neo's when it is:
 * - a **library root**: it holds `library.json`, or at least one `book-…` folder with a `book.json`; or
 * - a **book folder**: its name starts with `book-` and it holds a `book.json`.
 *
 * Only reads directory listings; never creates, changes or locks anything.
 */
object NeoLibraryGuard {
    private const val LIBRARY_FILE = "library.json"
    private const val BOOK_FILE = "book.json"
    private const val BOOK_PREFIX = "book-"

    /**
     * The Neo library or book folder that contains [path] (or is [path]), or null when there is none.
     *
     * [path] and each of its ancestors that exists is checked against the rules above, and against [knownRoots]
     * (for example the configured `source.path` of a `neo` source, and that folder's parent when it is a book
     * folder), so a library is recognised even when its marker files cannot be read.
     *
     * @param path an absolute path; it need not exist.
     * @param knownRoots folders known to be (part of) a Neo library; absolute.
     */
    fun libraryContaining(path: Path, knownRoots: List<Path> = emptyList()): Path? {
        val target = path.toAbsolutePath().normalize()
        knownRoots.map { it.toAbsolutePath().normalize() }.firstOrNull { target.startsWith(it) }?.let { return it }
        var dir: Path? = target
        while (dir != null) {
            if (Files.isDirectory(dir) && (isBookFolder(dir) || isLibraryRoot(dir))) return dir
            dir = dir.parent
        }
        return null
    }

    /**
     * The folders a `neo` source with [libraryPath] protects: the configured path, and its parent when the path
     * is a book folder (the parent is then the library).
     */
    fun rootsFor(libraryPath: Path): List<Path> {
        val root = libraryPath.toAbsolutePath().normalize()
        val parent = root.parent
        return if (parent != null && isBookFolder(root)) listOf(root, parent) else listOf(root)
    }

    /** True when [dir] is a Neo book folder (`book-…` holding a `book.json`). */
    fun isBookFolder(dir: Path): Boolean =
        dir.fileName?.toString()?.startsWith(BOOK_PREFIX) == true && Files.isRegularFile(dir.resolve(BOOK_FILE))

    /** True when [dir] is a Neo library root (`library.json`, or a `book-…` folder holding a `book.json`). */
    fun isLibraryRoot(dir: Path): Boolean {
        if (Files.isRegularFile(dir.resolve(LIBRARY_FILE))) return true
        return try {
            Files.newDirectoryStream(dir) { it.fileName.toString().startsWith(BOOK_PREFIX) }.use { stream ->
                stream.any { Files.isDirectory(it) && Files.isRegularFile(it.resolve(BOOK_FILE)) }
            }
        } catch (e: IOException) {
            false
        } catch (e: SecurityException) {
            false
        }
    }
}
