package ie.stu.arbiter.cache

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.VerificationStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class JsonDirectoryCacheStoreTest {

    @TempDir
    lateinit var tmp: Path

    private val dir: Path get() = tmp.resolve(".arbiter").resolve("cache")

    private fun entry(status: VerificationStatus = VerificationStatus.SATISFIED, quote: String = "He sat down heavily.") = CacheEntry(
        fingerprint = CacheFingerprint("c", "fake/fake-model", "v2.0"),
        textHash = "h",
        status = status,
        confidence = Confidence.HIGH,
        evidence = listOf(CachedQuote(quote, true)),
        note = "“Curly” — note…",
        verifiedAt = "2026-12-01T00:00:00Z",
    )

    @Test
    fun `round trip, one file per chapter, schema version recorded`() = runTest {
        val store = JsonDirectoryCacheStore(dir)
        val cache = ChapterCache(chapterId = "ch-1", entries = mapOf("must_occur[0]" to entry(), "must_not[0]" to entry(VerificationStatus.VIOLATED)))

        store.save(cache)
        store.save(ChapterCache(chapterId = "ch-2"))

        assertEquals(CacheLoadResult(cache), JsonDirectoryCacheStore(dir).load("ch-1"))
        assertEquals(setOf("ch-1.json", "ch-2.json"), dir.listDirectoryEntries().map { it.name }.toSet())
        val json = dir.resolve("ch-1.json").readText()
        assertTrue("\"schemaVersion\": 2" in json)
        assertTrue("“Curly” — note…" in json, "stored as UTF-8 text")
    }

    @Test
    fun `nothing is created until the first save, and a missing file loads as empty`() = runTest {
        val store = JsonDirectoryCacheStore(dir)
        assertEquals(CacheLoadResult(ChapterCache(chapterId = "ch-1")), store.load("ch-1"))
        assertFalse(dir.exists())
    }

    @Test
    fun `saves replace the whole file and leave no temporary files behind`() = runTest {
        val store = JsonDirectoryCacheStore(dir)
        store.save(ChapterCache(chapterId = "ch-1", entries = mapOf("a" to entry())))
        store.save(ChapterCache(chapterId = "ch-1", entries = mapOf("b" to entry())))

        assertEquals(setOf("b"), store.load("ch-1").cache.entries.keys)
        assertEquals(listOf("ch-1.json"), dir.listDirectoryEntries().map { it.name })
    }

    @Test
    fun `concurrent saves never leave a partial file`() = runBlocking {
        val store = JsonDirectoryCacheStore(dir)
        (1..20).map { n ->
            async { store.save(ChapterCache(chapterId = "ch-1", entries = (1..n).associate { "must_occur[$it]" to entry() })) }
        }.awaitAll()

        val loaded = store.load("ch-1")
        assertTrue(loaded.warnings.isEmpty())
        assertTrue(loaded.cache.entries.isNotEmpty())
        assertEquals(listOf("ch-1.json"), dir.listDirectoryEntries().map { it.name })
    }

    @Test
    fun `corrupt, foreign-version and mismatched files are ignored with a warning`() = runTest {
        val store = JsonDirectoryCacheStore(dir)
        Files.createDirectories(dir)

        dir.resolve("ch-1.json").writeText("{ not json")
        val corrupt = store.load("ch-1")
        assertEquals(ChapterCache(chapterId = "ch-1"), corrupt.cache)
        assertTrue(corrupt.warnings.single().contains("not valid cache JSON"))

        dir.resolve("ch-1.json").writeText("""{"schemaVersion": 3, "chapterId": "ch-1", "entries": {}}""")
        assertTrue(store.load("ch-1").warnings.single().contains("schema version 3"))

        dir.resolve("ch-1.json").writeText("""{"schemaVersion": 2, "chapterId": "ch-9", "entries": {}}""")
        assertTrue(store.load("ch-1").warnings.single().contains("belongs to chapter 'ch-9'"))

        dir.resolve("ch-1.json").writeText("""{"schemaVersion": 2, "chapterId": "ch-1", "entries": {"x": {"status": "MAYBE"}}}""")
        assertTrue(store.load("ch-1").warnings.single().contains("not valid cache JSON"))

        Files.write(dir.resolve("ch-1.json"), byteArrayOf(0xC3.toByte(), 0x28))
        assertTrue(store.load("ch-1").warnings.single().contains("could not be read"))

        // The next save simply replaces the bad file.
        store.save(ChapterCache(chapterId = "ch-1", entries = mapOf("a" to entry())))
        assertEquals(CacheLoadResult(ChapterCache(chapterId = "ch-1", entries = mapOf("a" to entry()))), store.load("ch-1"))
    }

    @Test
    fun `the prototype's arbiter-cache yaml is never read`() = runTest {
        Files.createDirectories(dir)
        dir.resolve("arbiter-cache.yaml").writeText("version: 1\nverifications: {}\n")
        tmp.resolve("arbiter-cache.yaml").writeText("version: 1\nverifications: {}\n")

        assertEquals(CacheLoadResult(ChapterCache(chapterId = "arbiter-cache")), JsonDirectoryCacheStore(dir).load("arbiter-cache"))
    }

    @Test
    fun `retainChapters deletes only other chapters' cache files`() = runTest {
        val store = JsonDirectoryCacheStore(dir)
        listOf("ch-1", "ch-2", "Ch-3").forEach { store.save(ChapterCache(chapterId = it, entries = mapOf("a" to entry()))) }
        dir.resolve("notes.json").writeText("""{"mine": true}""")

        assertEquals(2, store.retainChapters(setOf("ch-1")))

        assertEquals(setOf("ch-1.json", "notes.json"), dir.listDirectoryEntries().map { it.name }.toSet())
        assertEquals(0, JsonDirectoryCacheStore(tmp.resolve("absent")).retainChapters(emptySet()))
    }

    @Test
    fun `file names are safe on case-insensitive file systems and avoid Windows device names`() {
        assertEquals("ch-1.json", CacheFileNames.fileName("ch-1"))
        assertEquals("01.json", CacheFileNames.fileName("01"))
        val upper = CacheFileNames.fileName("Ch-1")
        assertTrue(upper.startsWith("ch-1~") && upper.endsWith(".json"))
        assertNotEquals(upper, CacheFileNames.fileName("CH-1"))
        assertNotEquals("ch-1.json", upper)
        assertTrue(CacheFileNames.fileName("con").startsWith("con~"))
        assertTrue(CacheFileNames.fileName("aux.notes").startsWith("aux.notes~"))
        assertTrue(CacheFileNames.fileName("x".repeat(300)).length <= 105)
        assertEquals("chapter-é.json", CacheFileNames.fileName("chapter-é"))
    }

    @Test
    fun `chapters whose ids differ only in case keep separate caches`() = runTest {
        val store = JsonDirectoryCacheStore(dir)
        store.save(ChapterCache(chapterId = "ch-a", entries = mapOf("lower" to entry())))
        store.save(ChapterCache(chapterId = "Ch-A", entries = mapOf("upper" to entry())))

        assertEquals(setOf("lower"), store.load("ch-a").cache.entries.keys)
        assertEquals(setOf("upper"), store.load("Ch-A").cache.entries.keys)
    }

    @Test
    fun `in-memory store behaves like a store`() = runTest {
        val store = InMemoryCacheStore()
        store.save(ChapterCache(chapterId = "ch-1", entries = mapOf("a" to entry())))
        store.save(ChapterCache(chapterId = "ch-2"))

        assertEquals(setOf("a"), store.load("ch-1").cache.entries.keys)
        assertEquals(1, store.retainChapters(setOf("ch-1")))
        assertEquals(ChapterCache(chapterId = "ch-2"), store.load("ch-2").cache)
        assertEquals(2, store.saves)
    }
}
