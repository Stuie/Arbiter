package ie.stu.arbiter.steps

import ie.stu.arbiter.cache.CacheFileNames
import ie.stu.arbiter.model.Confidence
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** A cited note, by where its quote is, so a decision survives notes reworded at temperature 1.0. */
@Serializable
data class CitedNote(val chapterId: String, val start: Int, val end: Int)

/** A cached decision; [verdict] is the wire value. */
@Serializable
data class CachedDecision(val verdict: String, val confidence: Confidence, val explanation: String, val cited: List<CitedNote>)

/** A cached confirmation. */
@Serializable
data class CachedConfirmation(val upheld: Boolean, val reason: String)

/**
 * Where the comparison steps keep their answers (decision 1009). Keys are hashes made by [StepRunner]:
 * - notes per chapter, keyed by the chapter's normalized text, the question, the notes prompt version and the model,
 *   so an edit to one chapter re-notes only that chapter;
 * - decisions, keyed by the requirement and the located quotes of its notes (not their wording);
 * - confirmations, keyed by the requirement, the verdict and the passages.
 *
 * Implementations never throw for an unreadable store: a miss is the worst outcome.
 */
interface StepCache {
    suspend fun notes(chapterId: String, key: String): NoteSet?
    suspend fun putNotes(chapterId: String, entries: Map<String, NoteSet>)
    suspend fun decision(key: String): CachedDecision?
    suspend fun putDecision(key: String, decision: CachedDecision)
    suspend fun confirmation(key: String): CachedConfirmation?
    suspend fun putConfirmation(key: String, confirmation: CachedConfirmation)
}

/** A [StepCache] in memory, for tests and for a facade without a project. */
class InMemoryStepCache : StepCache {
    private val notes = HashMap<String, MutableMap<String, NoteSet>>()
    private val decisions = HashMap<String, CachedDecision>()
    private val confirmations = HashMap<String, CachedConfirmation>()
    private val lock = Mutex()

    override suspend fun notes(chapterId: String, key: String): NoteSet? = lock.withLock { notes[chapterId]?.get(key) }

    override suspend fun putNotes(chapterId: String, entries: Map<String, NoteSet>) =
        lock.withLock { notes.getOrPut(chapterId) { HashMap() }.putAll(entries) }

    override suspend fun decision(key: String): CachedDecision? = lock.withLock { decisions[key] }

    override suspend fun putDecision(key: String, decision: CachedDecision) = lock.withLock { decisions[key] = decision }

    override suspend fun confirmation(key: String): CachedConfirmation? = lock.withLock { confirmations[key] }

    override suspend fun putConfirmation(key: String, confirmation: CachedConfirmation) =
        lock.withLock { confirmations[key] = confirmation }
}

/**
 * A [StepCache] of JSON files in [directory] (`.arbiter/cache/steps`): `notes-<chapter>.json` per chapter,
 * `decisions.json` and `confirmations.json`. Each file keeps its latest [maxEntries] entries. Files are written
 * atomically; one that cannot be read is treated as empty and rewritten.
 */
class JsonStepCache(
    private val directory: Path,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxEntries: Int = 2000,
) : StepCache {
    private val files = HashMap<String, LinkedHashMap<String, Any>>()
    private val lock = Mutex()

    @Serializable
    private data class StepFile<T>(val version: Int = VERSION, val entries: Map<String, T> = emptyMap())

    private fun notesFile(chapterId: String) = "notes-" + CacheFileNames.fileName(chapterId)

    override suspend fun notes(chapterId: String, key: String): NoteSet? =
        get(notesFile(chapterId), NoteSet.serializer(), key)

    override suspend fun putNotes(chapterId: String, entries: Map<String, NoteSet>) =
        put(notesFile(chapterId), NoteSet.serializer(), entries)

    override suspend fun decision(key: String): CachedDecision? = get(DECISIONS, CachedDecision.serializer(), key)

    override suspend fun putDecision(key: String, decision: CachedDecision) =
        put(DECISIONS, CachedDecision.serializer(), mapOf(key to decision))

    override suspend fun confirmation(key: String): CachedConfirmation? = get(CONFIRMATIONS, CachedConfirmation.serializer(), key)

    override suspend fun putConfirmation(key: String, confirmation: CachedConfirmation) =
        put(CONFIRMATIONS, CachedConfirmation.serializer(), mapOf(key to confirmation))

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> get(name: String, serializer: KSerializer<T>, key: String): T? =
        lock.withLock { load(name, serializer)[key] as T? }

    private suspend fun <T : Any> put(name: String, serializer: KSerializer<T>, entries: Map<String, T>) {
        if (entries.isEmpty()) return
        lock.withLock {
            val map = load(name, serializer)
            for ((k, v) in entries) {
                map.remove(k)
                map[k] = v
            }
            while (map.size > maxEntries) map.remove(map.keys.first())
            @Suppress("UNCHECKED_CAST")
            val typed = map as Map<String, T>
            try {
                withContext(ioDispatcher) { write(name, JSON.encodeToString(StepFile.serializer(serializer), StepFile(VERSION, typed))) }
            } catch (e: IOException) {
                // A cache that cannot be written only costs a model call next time.
            }
        }
    }

    private suspend fun <T : Any> load(name: String, serializer: KSerializer<T>): LinkedHashMap<String, Any> {
        files[name]?.let { return it }
        val loaded = withContext(ioDispatcher) {
            val file = directory.resolve(name)
            try {
                if (!Files.isRegularFile(file)) return@withContext emptyMap()
                val parsed = JSON.decodeFromString(StepFile.serializer(serializer), Files.readString(file))
                if (parsed.version == VERSION) parsed.entries else emptyMap()
            } catch (e: IOException) {
                emptyMap()
            } catch (e: SerializationException) {
                emptyMap()
            } catch (e: IllegalArgumentException) {
                emptyMap()
            }
        }
        return LinkedHashMap<String, Any>(loaded).also { files[name] = it }
    }

    private fun write(name: String, json: String) {
        Files.createDirectories(directory)
        val target = directory.resolve(name)
        val temp = Files.createTempFile(directory, ".$name.", ".tmp")
        try {
            Files.writeString(temp, json + "\n")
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
                    if (++attempt >= 5) throw e
                    Thread.sleep(20L * attempt)
                }
            }
        } catch (e: Throwable) {
            runCatching { Files.deleteIfExists(temp) }
            throw e
        }
    }

    private companion object {
        const val VERSION = 1
        const val DECISIONS = "decisions.json"
        const val CONFIRMATIONS = "confirmations.json"
        val JSON = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
