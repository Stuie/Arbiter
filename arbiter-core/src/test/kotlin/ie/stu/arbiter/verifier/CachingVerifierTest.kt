package ie.stu.arbiter.verifier

import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.cache.CacheEntry
import ie.stu.arbiter.cache.CacheFingerprint
import ie.stu.arbiter.cache.CacheKeys
import ie.stu.arbiter.cache.CacheLoadResult
import ie.stu.arbiter.cache.CacheStore
import ie.stu.arbiter.cache.ChapterCache
import ie.stu.arbiter.cache.InMemoryCacheStore
import ie.stu.arbiter.cache.JsonDirectoryCacheStore
import ie.stu.arbiter.cache.TextHasher
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.llm.LlmDescriptor
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.testing.TestChapters
import ie.stu.arbiter.testing.TestContracts
import ie.stu.arbiter.text.TypographicNormalizer
import ie.stu.arbiter.verifier.Replies.answer
import ie.stu.arbiter.verifier.Replies.item
import ie.stu.arbiter.verifier.Replies.results
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** [DefaultChapterVerifier] with a cache (plan §4 VER items 1 and 4, findings F03-F05, F07). */
@OptIn(ExperimentalCoroutinesApi::class)
class CachingVerifierTest {

    @TempDir
    lateinit var tmp: Path

    private val quote = "the forged letter folded inside his coat"
    private val chapter = TestChapters.chapter()
    private val clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC)

    /** One contract of every category, as in the acceptance criterion. */
    private val everyCategory: ContractSet = TestContracts.set(
        TestContracts.contract("must_establish.name", "Renick is named"),
        TestContracts.contract("must_occur[0]", "Renick leaves with the letter"),
        TestContracts.contract("must_achieve[0]", "Tension in the dialogue"),
        TestContracts.contract("must_not[0]", "No exposition dump"),
        TestContracts.contract("state_after.renick.location", "On the north road"),
        TestContracts.contract("outline.chapter", "Renick misses the caravan"),
    )

    /** A model that is satisfied with everything, quoting [quote]. */
    private fun satisfiedModel(descriptor: LlmDescriptor = LlmDescriptor("fake", "fake-model", null)) =
        FakeLlmClient(descriptor).respondWith(
            Replies.answering { path -> if (path.startsWith("must_not")) answer("absent") else answer("fully_met", quote) }
        )

    private fun verifier(llm: FakeLlmClient, store: CacheStore) = DefaultChapterVerifier(llm, store, clock = clock)

    private suspend fun runOnce(
        llm: FakeLlmClient,
        store: CacheStore,
        ch: ManuscriptChapter = chapter,
        contracts: ContractSet = everyCategory,
        options: VerifyOptions = VerifyOptions(),
    ): List<VerificationEvent> = verifier(llm, store).verify(ch, contracts, options).toList()

    private fun completed(events: List<VerificationEvent>) = assertIs<VerificationEvent.Completed>(events.last()).report

    private fun statusesFromCache(events: List<VerificationEvent>): Map<String, Boolean> =
        completed(events).results.associate { it.contract.path.value to it.fromCache }

    @Test
    fun `an unwritten chapter caches nothing, and its contracts are checked once it has text`() = runTest {
        val store = JsonDirectoryCacheStore(tmp)
        val idle = satisfiedModel()
        val skipped = completed(runOnce(idle, store, ch = TestChapters.chapter(text = "")))
        assertEquals(0, idle.requestCount)
        assertTrue(skipped.results.all { it.status == VerificationStatus.SKIPPED && !it.fromCache })

        val llm = satisfiedModel()
        val written = completed(runOnce(llm, store))
        assertTrue(llm.requestCount > 0)
        assertTrue(written.results.none { it.fromCache || it.status == VerificationStatus.SKIPPED })
    }

    @Test
    fun `an unchanged chapter is answered entirely from the cache, before any call`() = runTest {
        val store = JsonDirectoryCacheStore(tmp)
        runOnce(satisfiedModel(), store)

        val llm = satisfiedModel()
        val events = runOnce(llm, store)

        assertEquals(0, llm.requestCount)
        assertEquals(listOf("Started") + List(6) { "ContractVerified" } + "Completed", events.map { it::class.simpleName })
        val report = completed(events)
        assertTrue(report.results.all { it.fromCache && it.durationMs == null })
        assertEquals(6, report.stats.cacheHits)
        assertEquals(0, report.stats.cacheMisses)
        assertEquals(0, report.stats.llmCalls)
        assertEquals(
            TestChapters.spanOf(chapter, quote),
            report.results.first().evidence.single().span,
            "evidence spans are re-located",
        )
    }

    @Test
    fun `after an edit only satisfied must_establish and must_occur with surviving quotes are reused`() = runTest {
        val store = InMemoryCacheStore()
        runOnce(satisfiedModel(), store)

        val edited = TestChapters.chapter(TestChapters.SAMPLE_TEXT + "\n\nA new closing paragraph.")
        val llm = satisfiedModel()
        val events = runOnce(llm, store, edited)

        assertEquals(
            mapOf(
                "must_establish.name" to true,
                "must_occur[0]" to true,
                "must_achieve[0]" to false,
                "must_not[0]" to false,
                "state_after.renick.location" to false,
                "outline.chapter" to false,
            ),
            statusesFromCache(events),
        )
        assertEquals(
            listOf("must_achieve[0]", "must_not[0]", "state_after.renick.location", "outline.chapter").sorted(),
            llm.requests.flatMap(Replies::pathsIn).sorted(),
        )
        val firstCall = events.indexOfFirst { it is VerificationEvent.BatchStarted }
        val hits = events.filterIsInstance<VerificationEvent.ContractVerified>().filter { it.result.fromCache }
        assertTrue(hits.all { events.indexOf(it) < firstCall }, "hits are emitted before any LLM call")
        assertEquals(listOf(1, 2), hits.map { it.index })
    }

    @Test
    fun `an edit that removes the quoted evidence re-verifies must_occur too`() = runTest {
        val store = InMemoryCacheStore()
        runOnce(satisfiedModel(), store)

        val edited = TestChapters.chapter(TestChapters.SAMPLE_TEXT.replace(quote, "nothing at all in his pockets"))
        val llm = satisfiedModel()
        val events = runOnce(llm, store, edited)

        assertTrue(statusesFromCache(events).values.none { it })
    }

    @Test
    fun `typography-only edits keep every verdict and spans follow the new text`() = runTest {
        val store = InMemoryCacheStore()
        runOnce(satisfiedModel(), store)

        val straight = TestChapters.chapter(TestChapters.SAMPLE_TEXT.replace('“', '"').replace('”', '"').replace('’', '\''))
        val llm = satisfiedModel()
        val events = runOnce(llm, store, straight)

        assertEquals(0, llm.requestCount)
        assertEquals(TestChapters.spanOf(straight, quote), completed(events).results.first().evidence.single().span)
    }

    @Test
    fun `section-scoped verdicts depend only on their section's text`() = runTest {
        val before = TestChapters.sectioned(listOf("sec-a" to "Alpha scene text here.", "sec-b" to "Beta $quote here."))
        val contracts = TestContracts.set(
            TestContracts.contract("outline.sec-b", "Beta happens", ContractCategory.OUTLINE, ContractScope.Section("sec-b")),
            TestContracts.contract("outline.chapter", "Something happens", ContractCategory.OUTLINE),
        )
        val store = InMemoryCacheStore()
        runOnce(satisfiedModel(), store, before, contracts)

        val after = TestChapters.sectioned(listOf("sec-a" to "Alpha scene, rewritten.", "sec-b" to "Beta $quote here."))
        val llm = satisfiedModel()
        val events = runOnce(llm, store, after, contracts)

        assertEquals(mapOf("outline.sec-b" to true, "outline.chapter" to false), statusesFromCache(events))
    }

    // ------------------------------------------------------------------ fingerprints

    @Test
    fun `a different model, prompt version or contract text is a miss`() = runTest {
        val store = InMemoryCacheStore()
        runOnce(satisfiedModel(), store)

        val otherModel = satisfiedModel(LlmDescriptor("fake", "other-model", null))
        assertTrue(statusesFromCache(runOnce(otherModel, store)).values.none { it }, "model change")
        assertEquals(2, otherModel.requestCount)

        // Entries now carry other-model; tamper the prompt version of one of them.
        val cached = store.snapshot("ch-1")!!
        val tampered = cached.entries.mapValues { (path, e) ->
            if (path == "must_occur[0]") e.copy(fingerprint = e.fingerprint.copy(prompt = "v1-legacy")) else e
        }
        store.put(cached.copy(entries = tampered))
        val again = satisfiedModel(LlmDescriptor("fake", "other-model", null))
        val fromCache = statusesFromCache(runOnce(again, store))
        assertEquals(false, fromCache["must_occur[0]"], "prompt change")
        assertEquals(5, fromCache.values.count { it })

        val reworded = TestContracts.set(
            *everyCategory.contracts.map { if (it.path.value == "must_not[0]") it.copy(description = "No info-dumps") else it }.toTypedArray()
        )
        val third = satisfiedModel(LlmDescriptor("fake", "other-model", null))
        assertEquals(false, statusesFromCache(runOnce(third, store, contracts = reworded))["must_not[0]"], "contract change")
        assertEquals(listOf("must_not[0]"), third.requests.flatMap(Replies::pathsIn))
    }

    @Test
    fun `cache entries record fingerprints, the scoped text hash and the evidence`() = runTest {
        val store = InMemoryCacheStore()
        val llm = satisfiedModel()
        runOnce(llm, store)

        val entry = store.snapshot("ch-1")!!.entries.getValue("must_occur[0]")
        val contract = everyCategory.contracts[1]
        assertEquals(CacheKeys.fingerprint(contract, llm.descriptor, PromptBuilder.PROMPT_VERSION), entry.fingerprint)
        assertEquals(CacheFingerprint(entry.fingerprint.contract, "fake/fake-model", PromptBuilder.PROMPT_VERSION), entry.fingerprint)
        assertEquals(TextHasher(TypographicNormalizer()).hash(chapter.text), entry.textHash)
        assertEquals(VerificationStatus.SATISFIED, entry.status)
        assertEquals(listOf(quote), entry.evidence.map { it.quote })
        assertTrue(entry.evidence.all { it.verified })
        assertEquals("2026-12-01T10:00:00Z", entry.verifiedAt)
    }

    // ------------------------------------------------------------------ incremental saves (F07)

    @Test
    fun `a backend failure mid-run leaves every earlier result in the cache on disk`() = runTest {
        val store = JsonDirectoryCacheStore(tmp)
        val llm = FakeLlmClient()
            .enqueueText(
                results(
                    item("c1", "fully_met", quote), item("c2", "fully_met", quote),
                    item("c3", "fully_met", quote), item("c4", "fully_met", quote),
                )
            )
            .enqueueError(LlmConnectionException("Ollama went away"))

        val events = runOnce(llm, store)

        val failed = assertIs<VerificationEvent.Failed>(events.last())
        assertEquals(4, failed.partialReport!!.results.size)
        val onDisk = JsonDirectoryCacheStore(tmp).load("ch-1").cache.entries.keys
        assertEquals(setOf("must_establish.name", "must_occur[0]", "state_after.renick.location", "outline.chapter"), onDisk)

        // The next run only asks about what is missing.
        val next = satisfiedModel()
        val report = completed(runOnce(next, store))
        assertEquals(listOf("must_achieve[0]", "must_not[0]"), next.requests.flatMap(Replies::pathsIn))
        assertEquals(4, report.stats.cacheHits)
    }

    @Test
    fun `a crash (non-Arbiter exception) mid-run also keeps earlier results`() = runTest {
        val store = JsonDirectoryCacheStore(tmp)
        val llm = FakeLlmClient()
            .enqueueText(results(item("c1", "fully_met", quote)))
            .enqueueError(IllegalStateException("bug"))
        val contracts = TestContracts.set(everyCategory.contracts[1], everyCategory.contracts[3])

        assertFailsWith<IllegalStateException> { runOnce(llm, store, contracts = contracts) }

        assertEquals(setOf("must_occur[0]"), JsonDirectoryCacheStore(tmp).load("ch-1").cache.entries.keys)
    }

    @Test
    fun `results are saved after every result, before they are emitted`() = runTest {
        val store = InMemoryCacheStore()
        val llm = satisfiedModel()
        val contracts = TestContracts.set(everyCategory.contracts[1], everyCategory.contracts[3])

        verifier(llm, store).verify(chapter, contracts).take(3).toList()

        assertEquals(setOf("must_occur[0]"), store.snapshot("ch-1")!!.entries.keys)
        assertEquals(1, store.saves)
    }

    @Test
    fun `cancelling a run keeps completed results cached`() = runTest {
        val store = InMemoryCacheStore()
        val llm = satisfiedModel().also { it.latency = 10.seconds }
        val contracts = TestContracts.set(everyCategory.contracts[1], everyCategory.contracts[3])

        val job = launch { verifier(llm, store).verify(chapter, contracts).collect {} }
        advanceTimeBy(15.seconds)
        runCurrent()
        job.cancel()
        job.join()

        assertEquals(setOf("must_occur[0]"), store.snapshot("ch-1")!!.entries.keys)
    }

    // ------------------------------------------------------------------ pruning and errors

    @Test
    fun `entries for removed contracts are pruned`() = runTest {
        val store = InMemoryCacheStore()
        runOnce(satisfiedModel(), store)

        val fewer = TestContracts.set(*everyCategory.contracts.take(2).toTypedArray())
        runOnce(satisfiedModel(), store, contracts = fewer)

        assertEquals(setOf("must_establish.name", "must_occur[0]"), store.snapshot("ch-1")!!.entries.keys)
    }

    @Test
    fun `nothing is pruned while a contract file is broken`() = runTest {
        val store = InMemoryCacheStore()
        runOnce(satisfiedModel(), store)

        val broken = ContractSet(
            everyCategory.contracts.take(2),
            listOf(ContractWarning("Could not parse contracts.yaml", Severity.ERROR, "contracts.yaml")),
            listOf("test"),
        )
        val llm = satisfiedModel()
        runOnce(llm, store, contracts = broken)

        assertEquals(6, store.snapshot("ch-1")!!.entries.size)
        assertEquals(0, llm.requestCount)
    }

    @Test
    fun `ERROR results are never cached and replace stale entries`() = runTest {
        val store = InMemoryCacheStore()
        runOnce(satisfiedModel(), store, contracts = TestContracts.set(everyCategory.contracts[2]))
        assertEquals(setOf("must_achieve[0]"), store.snapshot("ch-1")!!.entries.keys)

        val edited = TestChapters.chapter(TestChapters.SAMPLE_TEXT + "\n\nMore.")
        val llm = FakeLlmClient().enqueueText("garbage")
        val report = completed(runOnce(llm, store, edited, TestContracts.set(everyCategory.contracts[2])))

        assertEquals(VerificationStatus.ERROR, report.results.single().status)
        assertTrue(store.snapshot("ch-1")!!.entries.isEmpty())
    }

    @Test
    fun `a missing section is an ERROR and drops its entry`() = runTest {
        val sectioned = TestChapters.sectioned(listOf("sec-a" to "Alpha $quote."))
        val scoped = TestContracts.set(
            TestContracts.contract("outline.sec-a", "Alpha", ContractCategory.OUTLINE, ContractScope.Section("sec-a")),
        )
        val store = InMemoryCacheStore()
        runOnce(satisfiedModel(), store, sectioned, scoped)
        assertEquals(1, store.snapshot("ch-1")!!.entries.size)

        val renamed = TestChapters.sectioned(listOf("sec-x" to "Alpha $quote."))
        val report = completed(runOnce(satisfiedModel(), store, renamed, scoped))

        assertEquals(VerificationStatus.ERROR, report.results.single().status)
        assertTrue(store.snapshot("ch-1")!!.entries.isEmpty())
    }

    @Test
    fun `useCache false neither reads nor writes`() = runTest {
        val store = InMemoryCacheStore()
        runOnce(satisfiedModel(), store)
        val savesBefore = store.saves

        val llm = satisfiedModel()
        val report = completed(runOnce(llm, store, options = VerifyOptions(useCache = false)))

        assertEquals(2, llm.requestCount)
        assertTrue(report.results.none { it.fromCache })
        assertEquals(savesBefore, store.saves)
    }

    @Test
    fun `duplicate contract paths are never cached`() = runTest {
        val store = InMemoryCacheStore()
        val dup = TestContracts.set(
            TestContracts.contract("must_occur[0]", "First"),
            TestContracts.contract("must_occur[0]", "Second"),
        )
        runOnce(satisfiedModel(), store, contracts = dup)
        val llm = satisfiedModel()
        runOnce(llm, store, contracts = dup)

        assertEquals(1, llm.requestCount)
        assertTrue(store.snapshot("ch-1")?.entries.isNullOrEmpty())
    }

    @Test
    fun `a cache that cannot be written produces one warning and the run completes`() = runTest {
        val failing = object : CacheStore {
            var saves = 0
            override suspend fun load(chapterId: String) = CacheLoadResult(ChapterCache(chapterId = chapterId))
            override suspend fun save(cache: ChapterCache) {
                saves++
                throw IOException("disk full")
            }
            override suspend fun retainChapters(chapterIds: Set<String>) = 0
        }

        val events = runOnce(satisfiedModel(), failing)

        val warnings = events.filterIsInstance<VerificationEvent.Warning>()
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().message.contains("disk full"))
        assertEquals(1, failing.saves, "no further attempts after the first failure")
        val report = completed(events)
        assertEquals(6, report.results.size)
        assertTrue(report.warnings.last().contains("disk full"))
    }

    @Test
    fun `load warnings from the store are reported`() = runTest {
        val store = JsonDirectoryCacheStore(tmp)
        java.nio.file.Files.writeString(tmp.resolve("ch-1.json"), "{broken")

        val events = runOnce(satisfiedModel(), store)

        assertTrue(events.filterIsInstance<VerificationEvent.Warning>().single().message.contains("will be rebuilt"))
        assertEquals(6, JsonDirectoryCacheStore(tmp).load("ch-1").cache.entries.size)
    }

    @Test
    fun `an empty contract set touches neither the model nor the cache`() = runTest {
        val store = InMemoryCacheStore()
        runOnce(satisfiedModel(), store)
        val savesBefore = store.saves

        runOnce(satisfiedModel(), store, contracts = TestContracts.set())

        assertEquals(savesBefore, store.saves)
        assertEquals(6, store.snapshot("ch-1")!!.entries.size)
    }

    @Test
    fun `an entry written for an ERROR by hand is not reused`() = runTest {
        val store = InMemoryCacheStore()
        val contract: Contract = everyCategory.contracts[1]
        val llm = satisfiedModel()
        store.put(
            ChapterCache(
                chapterId = "ch-1",
                entries = mapOf(
                    "must_occur[0]" to CacheEntry(
                        CacheKeys.fingerprint(contract, llm.descriptor, PromptBuilder.PROMPT_VERSION),
                        TextHasher(TypographicNormalizer()).hash(chapter.text),
                        VerificationStatus.ERROR,
                        Confidence.LOW,
                    ),
                ),
            )
        )

        val report = completed(runOnce(llm, store, contracts = TestContracts.set(contract)))

        assertEquals(1, llm.requestCount)
        assertEquals(VerificationStatus.SATISFIED, report.results.single().status)
        assertNull(report.results.single().error)
    }
}
