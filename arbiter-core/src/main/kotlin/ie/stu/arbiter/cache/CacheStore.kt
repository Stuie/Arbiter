package ie.stu.arbiter.cache

import java.util.concurrent.ConcurrentHashMap

/**
 * Persists verification results per chapter (cache v2, decision 0008).
 *
 * A store only loads and saves whole [ChapterCache]s; what may be reused is decided by [CachePolicy], and when to
 * save by the verifier (after every completed result, finding F07). Implementations must be safe to call from
 * several coroutines and must not block the caller's thread.
 */
interface CacheStore {
    /**
     * The cached results for [chapterId]: an empty cache when there are none. Never throws for missing, corrupt,
     * foreign or other-version data; such data is treated as empty and described in
     * [CacheLoadResult.warnings].
     */
    suspend fun load(chapterId: String): CacheLoadResult

    /**
     * Replaces the cached results for `cache.chapterId` with [cache], atomically: a concurrent or later [load]
     * sees either the old or the new content, never a mix.
     *
     * @throws java.io.IOException if the cache cannot be written. The verifier reports this as a warning and
     *   carries on without saving.
     */
    suspend fun save(cache: ChapterCache)

    /**
     * Deletes the cached results of every chapter not in [chapterIds] (chapters that no longer exist), and returns
     * how many chapters were removed.
     *
     * @throws java.io.IOException if the store cannot be listed or a file cannot be deleted.
     */
    suspend fun retainChapters(chapterIds: Set<String>): Int
}

/**
 * The result of [CacheStore.load].
 *
 * @property cache the loaded cache (empty when nothing usable was found).
 * @property warnings author-facing explanations of data that was ignored (corrupt file, other schema version).
 */
data class CacheLoadResult(
    val cache: ChapterCache,
    val warnings: List<String> = emptyList(),
)

/**
 * A [CacheStore] held in memory: for tests, and for a GUI session that does not want files.
 */
class InMemoryCacheStore : CacheStore {
    private val chapters = ConcurrentHashMap<String, ChapterCache>()

    @Volatile
    private var saveCount = 0

    /** Number of [save] calls so far. */
    val saves: Int get() = saveCount

    /** The stored cache for [chapterId], or null. */
    fun snapshot(chapterId: String): ChapterCache? = chapters[chapterId]

    /** Stores [cache] directly (test setup). */
    fun put(cache: ChapterCache) {
        chapters[cache.chapterId] = cache
    }

    override suspend fun load(chapterId: String): CacheLoadResult =
        CacheLoadResult(chapters[chapterId] ?: ChapterCache(chapterId = chapterId))

    override suspend fun save(cache: ChapterCache) {
        synchronized(this) { saveCount++ }
        chapters[cache.chapterId] = cache
    }

    override suspend fun retainChapters(chapterIds: Set<String>): Int {
        val stale = chapters.keys.filter { it !in chapterIds }
        stale.forEach { chapters.remove(it) }
        return stale.size
    }
}
