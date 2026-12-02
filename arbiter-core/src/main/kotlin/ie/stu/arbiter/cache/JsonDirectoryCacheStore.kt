package ie.stu.arbiter.cache

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Duration
import java.time.Instant
import java.util.Locale

/**
 * A [CacheStore] that keeps one JSON file per chapter in [directory] (normally `.arbiter/cache/` in the project,
 * or beside `contracts.yaml` in legacy mode; decision 0008).
 *
 * - **File names** come from [CacheFileNames.fileName]: the chapter id, made safe for case-insensitive file
 *   systems and Windows device names.
 * - **Writes are atomic:** the JSON is written to a temporary file in the same directory, flushed to disk, then
 *   moved over the old file with `ATOMIC_MOVE`. A crash or a cancelled run leaves the old or the new file, never a
 *   partial one. The directory is created on the first save, so a store that never saves never touches the disk.
 * - **Reads are forgiving:** a corrupt file, a file with another [CACHE_SCHEMA_VERSION] or one that belongs to
 *   another chapter is ignored with a warning and overwritten by the next save.
 * - Nothing else is read: the prototype's `arbiter-cache.yaml` is never opened.
 *
 * All file I/O runs on [ioDispatcher]. Saves and pruning through one store instance are serialized; separate
 * processes writing the same chapter cannot corrupt a file (the last atomic move wins).
 */
class JsonDirectoryCacheStore(
    val directory: Path,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : CacheStore {

    private val writeLock = Mutex()

    /** The file holding [chapterId]'s cache (it may not exist). */
    fun fileFor(chapterId: String): Path = directory.resolve(CacheFileNames.fileName(chapterId))

    override suspend fun load(chapterId: String): CacheLoadResult = withContext(ioDispatcher) {
        loadBlocking(chapterId)
    }

    override suspend fun save(cache: ChapterCache) {
        writeLock.withLock { withContext(ioDispatcher) { saveBlocking(cache) } }
    }

    override suspend fun retainChapters(chapterIds: Set<String>): Int =
        writeLock.withLock { withContext(ioDispatcher) { retainBlocking(chapterIds) } }

    private fun loadBlocking(chapterId: String): CacheLoadResult {
        val file = fileFor(chapterId)
        val empty = ChapterCache(chapterId = chapterId)
        if (!Files.isRegularFile(file)) return CacheLoadResult(empty)

        fun ignored(why: String) = CacheLoadResult(empty, listOf("Ignoring the verification cache file $file: $why; it will be rebuilt."))

        val text = try {
            Files.readString(file)
        } catch (e: IOException) {
            return ignored("it could not be read (${e.message ?: e::class.simpleName})")
        }
        val root = try {
            JSON.parseToJsonElement(text) as? JsonObject
        } catch (e: SerializationException) {
            null
        } ?: return ignored("it is not valid cache JSON")
        val version = (root["schemaVersion"] as? JsonPrimitive)?.intOrNull
        if (version != CACHE_SCHEMA_VERSION) {
            return ignored("it has cache schema version ${version ?: "unknown"}, but this Arbiter uses $CACHE_SCHEMA_VERSION")
        }
        val cache = try {
            JSON.decodeFromJsonElement(ChapterCache.serializer(), root)
        } catch (e: SerializationException) {
            return ignored("it is not valid cache JSON (${e.message?.lineSequence()?.firstOrNull()})")
        } catch (e: IllegalArgumentException) {
            return ignored("it is not valid cache JSON (${e.message?.lineSequence()?.firstOrNull()})")
        }
        if (cache.chapterId != chapterId) {
            return ignored("it belongs to chapter '${cache.chapterId}', not '$chapterId'")
        }
        return CacheLoadResult(cache)
    }

    private fun saveBlocking(cache: ChapterCache) {
        Files.createDirectories(directory)
        val target = fileFor(cache.chapterId)
        val bytes = JSON.encodeToString(ChapterCache.serializer(), cache).plus("\n").toByteArray(Charsets.UTF_8)
        val temp = Files.createTempFile(directory, ".${target.fileName}.", TEMP_SUFFIX)
        try {
            FileChannel.open(temp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) channel.write(buffer)
                channel.force(true)
            }
            moveIntoPlace(temp, target)
        } catch (e: Throwable) {
            runCatching { Files.deleteIfExists(temp) }
            throw e
        }
    }

    /**
     * Moves [temp] over [target] atomically. Windows briefly refuses replacing a file another process (a virus
     * scanner, an indexer, a concurrent reader) has open, so access-denied failures are retried a few times.
     */
    private fun moveIntoPlace(temp: Path, target: Path) {
        var attempt = 0
        while (true) {
            try {
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (e: AtomicMoveNotSupportedException) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
                }
                return
            } catch (e: AccessDeniedException) {
                if (++attempt >= MOVE_ATTEMPTS) throw e
                Thread.sleep(MOVE_RETRY_BASE_MILLIS * attempt)
            }
        }
    }

    private fun retainBlocking(chapterIds: Set<String>): Int {
        if (!Files.isDirectory(directory)) return 0
        val keep = chapterIds.map { CacheFileNames.fileName(it) }.toSet()
        var removed = 0
        val staleTempBefore = Instant.now().minus(STALE_TEMP_AGE)
        Files.newDirectoryStream(directory).use { entries ->
            for (file in entries) {
                val name = file.fileName.toString()
                when {
                    !Files.isRegularFile(file) -> Unit
                    name.endsWith(TEMP_SUFFIX) && name.startsWith(".") -> {
                        // Left behind by a crash between write and move; never read.
                        if (Files.getLastModifiedTime(file).toInstant().isBefore(staleTempBefore)) Files.deleteIfExists(file)
                    }
                    name.endsWith(".json") && name !in keep && isCacheFile(file) -> {
                        Files.deleteIfExists(file)
                        removed++
                    }
                }
            }
        }
        return removed
    }

    /** True for files this store wrote (any schema version), so pruning never deletes someone else's JSON. */
    private fun isCacheFile(file: Path): Boolean = try {
        val root = JSON.parseToJsonElement(Files.readString(file)) as? JsonObject
        root != null && "schemaVersion" in root && "chapterId" in root && "entries" in root
    } catch (e: IOException) {
        false
    } catch (e: SerializationException) {
        false
    }

    private companion object {
        val JSON = Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
        const val TEMP_SUFFIX = ".tmp"
        const val MOVE_ATTEMPTS = 5
        const val MOVE_RETRY_BASE_MILLIS = 20L
        val STALE_TEMP_AGE: Duration = Duration.ofHours(1)
    }
}

/**
 * Maps chapter ids to cache file names.
 *
 * Chapter ids are case-sensitive and match `ChapterRef.ID_PATTERN`, so they are already safe path components, but
 * two ids differing only in case would share a file on Windows and macOS, and ids such as `con` or `aux.1` are
 * Windows device names. A lower-case id that is not a device name is used as is (`ch-1` → `ch-1.json`); any other
 * id is lower-cased and given a `~` plus 8 hex digits of its SHA-256 (`Ch-1` → `ch-1~1a2b3c4d.json`). `~` cannot
 * occur in an id, so the two forms never collide. Very long ids are shortened the same way.
 */
object CacheFileNames {
    private const val MAX_STEM = 100
    private val RESERVED: Set<String> =
        setOf("con", "prn", "aux", "nul") + (0..9).flatMap { listOf("com$it", "lpt$it") }

    /** The cache file name for [chapterId]. */
    fun fileName(chapterId: String): String {
        val lower = chapterId.lowercase(Locale.ROOT)
        val deviceName = lower.substringBefore('.') in RESERVED
        val stem = if (lower == chapterId && !deviceName && lower.length <= MAX_STEM) {
            lower
        } else {
            lower.take(MAX_STEM - 9) + "~" + sha256Hex(chapterId).take(8)
        }
        return "$stem.json"
    }
}
