package ie.stu.arbiter.ingest.neo

import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.ChapterKind
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.SourceFiles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.nio.file.Path

/** An outline-card note for one section of a chapter (`book.json` `sectionNotes`). */
internal data class NeoSectionNote(val id: String, val text: String)

/** A story chapter of a Neo book: Neo's own id plus the [ChapterRef] Arbiter shows. */
internal data class NeoChapter(val neoId: String, val ref: ChapterRef)

/**
 * The parts of a Neo `book.json` that Arbiter reads (decision 0200, confirmed against Neo's source).
 *
 * Neo's chapter kinds are `copyright`, `dedication`, `epigraph`, `contents`, `prologue`, `part`, `chapter`,
 * `unnumbered`, `epilogue`, `acknowledgments` and `about`; a chapter without an entry in `chapterKinds` is a
 * `chapter`. Only the story kinds (`chapter`, `unnumbered`, `prologue`, `epilogue`) are chapters for Arbiter.
 * NEO 1.0 books kept a prologue/epilogue as `book.prologue`/`book.epilogue` naming the first/last chapter; that is
 * honoured as Neo does.
 */
internal class NeoBook(
    val dir: Path,
    val id: String,
    val title: String,
    val format: String?,
    val chapterOrder: List<String>,
    val chapterTitles: Map<String, String>,
    val chapterKinds: Map<String, String>,
    val chapterNotes: Map<String, String>,
    val sectionNotes: Map<String, List<NeoSectionNote>>,
    private val legacyPrologue: String?,
    private val legacyEpilogue: String?,
    private val restartNumbering: Boolean,
) {
    /** True for Neo screenplays (`"format": "screenplay"`), which Arbiter does not read. */
    val isScreenplay: Boolean get() = format == SCREENPLAY

    /** Neo's kind for chapter [chId] (Neo `chapterKind`). */
    fun kindOf(chId: String): String {
        val k = chapterKinds[chId]
        if (k != null && k in KINDS) return k
        if (chapterOrder.size >= 2) {
            if (legacyPrologue == chId && chapterOrder.first() == chId) return "prologue"
            if (legacyEpilogue == chId && chapterOrder.last() == chId) return "epilogue"
        }
        return "chapter"
    }

    /**
     * The story chapters in reading order. Titles: the writer's title when set (Neo treats an empty title or
     * `Untitled` as none); otherwise `Chapter N` for numbered chapters (Neo's numbering: chapters only, restarting
     * after each part when the book says so), `Untitled` for unnumbered chapters, and null for a prologue or
     * epilogue (shown as "Prologue"/"Epilogue").
     */
    val chapters: List<NeoChapter> by lazy {
        val seen = HashSet<String>()
        val usedIds = HashSet<String>()
        val result = ArrayList<NeoChapter>()
        var number = 0
        for (chId in chapterOrder) {
            if (!seen.add(chId)) continue
            val kind = kindOf(chId)
            if (kind == "chapter") number++ else if (kind == "part" && restartNumbering) number = 0
            if (kind !in STORY_KINDS) continue
            val written = chapterTitles[chId]?.trim()?.takeUnless { it.isEmpty() || it == UNTITLED }
            val title = written ?: when (kind) {
                "chapter" -> "Chapter $number"
                "unnumbered" -> UNTITLED
                else -> null
            }
            val base = chId.takeIf { ChapterRef.ID_PATTERN.matches(it) } ?: ChapterRef.slugify(chId)
            var id = base
            var k = 2
            while (!usedIds.add(id)) id = "$base-${k++}"
            val chapterKind = when (kind) {
                "prologue" -> ChapterKind.PROLOGUE
                "epilogue" -> ChapterKind.EPILOGUE
                else -> ChapterKind.CHAPTER
            }
            result += NeoChapter(chId, ChapterRef(id = id, title = title, order = result.size + 1, kind = chapterKind))
        }
        result
    }

    /** The chapter file for Neo chapter id [neoId]. */
    fun chapterFile(neoId: String): Path = dir.resolve(CHAPTERS_DIR).resolve("$neoId.html")

    companion object {
        const val BOOK_FILE: String = "book.json"
        const val STICKIES_FILE: String = "stickies.json"
        const val CHAPTERS_DIR: String = "chapters"
        const val SCREENPLAY: String = "screenplay"
        const val UNTITLED: String = "Untitled"

        val KINDS: Set<String> = setOf(
            "copyright", "dedication", "epigraph", "contents", "prologue", "part", "chapter", "unnumbered",
            "epilogue", "acknowledgments", "about",
        )
        val STORY_KINDS: Set<String> = setOf("chapter", "unnumbered", "prologue", "epilogue")

        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Reads `book.json` in [dir].
         *
         * @throws ie.stu.arbiter.FileReadException if it is missing or unreadable.
         * @throws SourceException if it is not a Neo book description.
         */
        fun read(dir: Path): NeoBook = parse(dir, SourceFiles.readText(dir.resolve(BOOK_FILE)))

        /** Parses the text of a `book.json` belonging to book folder [dir]. */
        fun parse(dir: Path, text: String): NeoBook {
            val root = try {
                json.parseToJsonElement(text)
            } catch (e: IllegalArgumentException) {
                throw SourceException("${dir.resolve(BOOK_FILE)} is not valid JSON: ${e.message?.lineSequence()?.firstOrNull()}", e)
            }
            if (root !is JsonObject) throw SourceException("${dir.resolve(BOOK_FILE)} is not a Neo book description")
            val order = (root["chapterOrder"] as? JsonArray)?.mapNotNull { it.string() } ?: emptyList()
            return NeoBook(
                dir = dir,
                id = root["id"].string() ?: dir.fileName.toString(),
                title = root["title"].string()?.trim()?.ifEmpty { null } ?: UNTITLED,
                format = root["format"].string(),
                chapterOrder = order,
                chapterTitles = root["chapterTitles"].stringMap(),
                chapterKinds = root["chapterKinds"].stringMap(),
                chapterNotes = root["chapterNotes"].stringMap(),
                sectionNotes = (root["sectionNotes"] as? JsonObject)?.mapValues { (_, list) ->
                    (list as? JsonArray)?.mapNotNull { item ->
                        val obj = item as? JsonObject ?: return@mapNotNull null
                        val id = obj["id"].string() ?: return@mapNotNull null
                        NeoSectionNote(id, obj["text"].string() ?: "")
                    } ?: emptyList()
                } ?: emptyMap(),
                legacyPrologue = root["prologue"].string(),
                legacyEpilogue = root["epilogue"].string(),
                restartNumbering = (root["restartNumbering"] as? JsonPrimitive)?.booleanOrNull ?: false,
            )
        }

        private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

        private fun JsonElement?.stringMap(): Map<String, String> =
            (this as? JsonObject)?.mapNotNull { (k, v) -> v.string()?.let { k to it } }?.toMap() ?: emptyMap()
    }
}
