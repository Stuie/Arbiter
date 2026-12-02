package ie.stu.arbiter.ingest.neo

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.FileReadException
import ie.stu.arbiter.SourceException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/**
 * Finds books in a Neo library folder (decision 0200). A book is a `book-…` folder holding a `book.json`; the
 * library's own `library.json`, `_catalog.txt` and `Backups/` are not needed.
 */
internal object NeoLibrary {

    /** The readable books in [root], sorted by title. Folders whose `book.json` cannot be read are skipped. */
    fun books(root: Path): List<NeoBook> = bookDirs(root).mapNotNull { dir ->
        try {
            NeoBook.read(dir)
        } catch (e: ArbiterException) {
            null
        }
    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })

    private fun bookDirs(root: Path): List<Path> {
        if (!root.isDirectory()) throw SourceException("Neo library not found: $root")
        return try {
            Files.list(root).use { s ->
                s.filter { it.isDirectory() && it.name.startsWith("book-") && it.resolve(NeoBook.BOOK_FILE).isRegularFile() }
                    .toList()
            }
        } catch (e: IOException) {
            throw FileReadException(root.toString(), e)
        }
    }

    /**
     * The book [selector] names in [root]: a book folder name (`book-…`) or `book.json` id, or a title compared
     * case-insensitively. [root] may also be a book folder itself (it holds a `book.json`); a selector must then
     * name that book. With no selector the library must hold exactly one prose book. Screenplays are never
     * chosen automatically, and naming one is an error (Arbiter reads prose only).
     *
     * @throws SourceException when the library is missing, the choice is ambiguous or matches nothing (the message
     *   lists the candidates), or the book is a screenplay.
     */
    fun select(root: Path, selector: String?): NeoBook {
        val wanted = selector?.trim()?.takeIf { it.isNotEmpty() }
        if (root.resolve(NeoBook.BOOK_FILE).isRegularFile()) {
            // The path is a book folder itself.
            val book = NeoBook.read(root)
            if (wanted != null && !matches(book, wanted)) {
                throw SourceException("${root.name} is the book '${book.title}', not '$wanted'")
            }
            return checkProse(book)
        }
        if (wanted != null) {
            // A folder named exactly: read it even if it would be skipped, so its own error surfaces.
            val direct = root.resolve(wanted)
            if (wanted.startsWith("book-") && !wanted.contains('/') && !wanted.contains('\\') &&
                direct.resolve(NeoBook.BOOK_FILE).isRegularFile()
            ) {
                return checkProse(NeoBook.read(direct))
            }
        }
        val books = books(root)
        if (wanted == null) {
            val prose = books.filterNot { it.isScreenplay }
            return when (prose.size) {
                1 -> prose.single()
                0 -> throw SourceException("No prose books found in the Neo library $root")
                else -> throw SourceException(
                    "The Neo library $root holds ${prose.size} books; set source.book to one of: ${list(prose)}",
                )
            }
        }
        val byId = books.filter { it.dir.name.equals(wanted, ignoreCase = true) || it.id.equals(wanted, ignoreCase = true) }
        if (byId.size == 1) return checkProse(byId.single())
        val byTitle = books.filter { it.title.trim().equals(wanted, ignoreCase = true) }
        return when (byTitle.size) {
            1 -> checkProse(byTitle.single())
            0 -> throw SourceException(
                "No book '$wanted' in the Neo library $root" +
                    if (books.isEmpty()) "" else "; books: ${list(books)}",
            )
            else -> throw SourceException(
                "The book title '$wanted' is ambiguous in the Neo library $root; it matches ${list(byTitle)}. " +
                    "Set source.book to the folder id instead",
            )
        }
    }

    private fun matches(book: NeoBook, wanted: String): Boolean =
        book.dir.name.equals(wanted, ignoreCase = true) || book.id.equals(wanted, ignoreCase = true) ||
            book.title.trim().equals(wanted, ignoreCase = true)

    private fun checkProse(book: NeoBook): NeoBook {
        if (book.isScreenplay) {
            throw SourceException(
                "'${book.title}' (${book.dir.name}) is a screenplay; Arbiter verifies prose books only",
            )
        }
        return book
    }

    private fun list(books: List<NeoBook>): String = books.joinToString(", ") { "'${it.title}' (${it.dir.name})" }
}
