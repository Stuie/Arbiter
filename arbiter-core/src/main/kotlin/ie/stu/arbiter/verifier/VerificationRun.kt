package ie.stu.arbiter.verifier

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.LlmOutputTruncatedException
import ie.stu.arbiter.book.BookPlanner
import ie.stu.arbiter.cache.CacheDecision
import ie.stu.arbiter.cache.CacheEntry
import ie.stu.arbiter.cache.CacheKeys
import ie.stu.arbiter.cache.CachePolicy
import ie.stu.arbiter.cache.CacheStore
import ie.stu.arbiter.cache.ChapterCache
import ie.stu.arbiter.cache.TextHasher
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.isBackendUnavailable
import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.llm.LlmResponse
import ie.stu.arbiter.llm.ReasoningEffort
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.model.RunStats
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationSummary
import kotlinx.coroutines.flow.FlowCollector
import java.io.IOException
import java.time.Clock
import kotlin.time.TimeSource

/**
 * The state of one [DefaultChapterVerifier] run. Not reusable and not thread-safe: one instance per collection.
 *
 * Contracts are tracked by their position in the contract set (paths are meant to be unique but nothing enforces
 * it), and results are reported in contract-set order.
 */
internal class VerificationRun(
    private val llm: LlmClient,
    private val store: CacheStore?,
    private val evidence: EvidenceVerifier,
    private val hasher: TextHasher,
    private val clock: Clock,
    private val chapter: ManuscriptChapter,
    private val contracts: ContractSet,
    private val options: VerifyOptions,
    private val out: FlowCollector<VerificationEvent>,
) {
    private val ref = chapter.ref
    private val list: List<Contract> = contracts.contracts
    private val total = list.size
    private val results = arrayOfNulls<VerificationResult>(total)
    private val scopes = arrayOfNulls<ScopedText>(total)
    private val textHashes = HashMap<String?, String>()
    private val runWarnings = LinkedHashSet<String>()
    private val started = TimeSource.Monotonic.markNow()

    private var emitted = 0
    private var cacheHits = 0
    private var skipped = 0
    private var llmCalls = 0
    private var promptTokens: Long? = null
    private var outputTokens: Long? = null

    /** The chapter's cache entries while caching is on; null when it is off. */
    private var entries: MutableMap<String, CacheEntry>? = null

    /** False once a save has failed: the run carries on without saving (one warning). */
    private var cacheWritable = true

    /** Paths that occur more than once in the set; their results are never cached (one entry per path). */
    private val duplicatePaths: Set<String> =
        list.groupingBy { it.path.value }.eachCount().filterValues { it > 1 }.keys

    /** Runs the verification, emitting every event of the [ChapterVerifier.verify] contract. */
    suspend fun execute() {
        out.emit(VerificationEvent.Started(ref, total))
        if (total == 0) {
            out.emit(VerificationEvent.Completed(ref, report()))
            return
        }
        if (chapter.text.isBlank()) {
            // An unwritten chapter: there is nothing to judge, so no model is asked and nothing is cached
            // (decision 0915). Its contracts wait, as SKIPPED, until the chapter has text.
            for (i in list.indices) {
                skipped++
                record(i, VerificationResult.skipped(list[i]), fresh = false)
            }
            out.emit(VerificationEvent.Completed(ref, report()))
            return
        }
        if (store != null) loadCache(store)

        val pending = ArrayList<Int>()
        for (i in list.indices) {
            val contract = list[i]
            val scope = ScopedText.of(chapter, contract)
            if (scope == null) {
                val sectionId = (contract.scope as ContractScope.Section).sectionId
                record(i, VerificationResult.error(contract, "This chapter has no section '$sectionId'."), fresh = true)
                continue
            }
            scopes[i] = scope
            val hit = lookup(i)
            if (hit != null) {
                cacheHits++
                record(i, hit, fresh = false)
            } else {
                pending += i
            }
        }

        for (batch in BatchPlanner.plan(pending, options) { list[it].category }) {
            val failure = runCall(batch.items, batch.effort)
            if (failure != null) {
                out.emit(VerificationEvent.Failed(ref, failure, if (emitted == 0) null else report()))
                return
            }
        }
        out.emit(VerificationEvent.Completed(ref, report()))
    }

    // ---------------------------------------------------------------- LLM calls

    /**
     * Verifies the contracts at [positions] in one call and records their results; contracts the reply did not
     * answer usably are retried on their own when the call had more than one, and so are all of them when the
     * call's reply was cut off twice (decision 0910). Returns the exception when the backend became unavailable
     * (the run must stop), else null.
     */
    private suspend fun runCall(positions: List<Int>, effort: ReasoningEffort?): ArbiterException? {
        val items = PromptItem.forBatch(positions.map { list[it] })
        out.emit(VerificationEvent.BatchStarted(ref, items.map { it.contract.path }))

        val outcome = call(items, effort)
        outcome.warnings.forEach { warn(it) }
        val share = outcome.durationMs / positions.size
        when (outcome) {
            is CallOutcome.BackendDown -> return outcome.error
            is CallOutcome.Failed -> {
                if (outcome.truncated && positions.size > 1) {
                    warn(
                        "The model's answer for a batch of contracts was cut off twice, so those contracts were " +
                            "checked one at a time.",
                    )
                    for (pos in positions) {
                        runCall(listOf(pos), effort)?.let { return it }
                    }
                } else {
                    for (pos in positions) record(pos, VerificationResult.error(list[pos], outcome.message, share), fresh = true)
                }
            }
            is CallOutcome.Replied -> {
                val reply = ResponseParser.parse(outcome.text, items)
                val retry = ArrayList<Int>()
                items.forEachIndexed { k, item ->
                    val pos = positions[k]
                    when (val itemOutcome = reply.outcomeFor(item.id)) {
                        is ItemOutcome.Answered -> {
                            val result = itemOutcome.answer.toResult(item.contract, share)
                            record(pos, evidence.verify(result, scopes[pos]!!), fresh = true)
                        }
                        is ItemOutcome.Unusable ->
                            if (positions.size > 1) {
                                retry += pos
                            } else {
                                record(pos, VerificationResult.error(item.contract, itemOutcome.reason, share), fresh = true)
                            }
                    }
                }
                for (pos in retry) {
                    runCall(listOf(pos), effort)?.let { return it }
                }
            }
        }
        return null
    }

    /**
     * Sends one request. A reply cut off at the output limit is retried once with a larger budget and the next
     * seed: a reasoning loop that used up the budget would otherwise often repeat itself (decision 0910).
     */
    private suspend fun call(items: List<PromptItem>, effort: ReasoningEffort?): CallOutcome {
        val mark = TimeSource.Monotonic.markNow()
        var budget = options.llmOptions.maxOutputTokens ?: OutputBudget.forCall(items.size, effort)
        var llmOptions = options.llmOptions
        var truncations = 0
        while (true) {
            val request = PromptBuilder.request(
                chapter,
                items,
                llmOptions.copy(reasoning = effort, maxOutputTokens = budget),
            )
            llmCalls++
            try {
                val response = llm.complete(request)
                countTokens(response)
                return CallOutcome.Replied(response.text, response.warnings, mark.elapsedNow().inWholeMilliseconds)
            } catch (e: LlmOutputTruncatedException) {
                e.outputTokens?.let { outputTokens = (outputTokens ?: 0L) + it }
                e.promptTokens?.let { promptTokens = (promptTokens ?: 0L) + it }
                if (++truncations < 2) {
                    budget = OutputBudget.forRetry(budget)
                    llmOptions = llmOptions.copy(seed = llmOptions.seed?.let { it + 1 })
                    warn("A reply from the model was cut off at its output limit and was asked for again with a larger budget.")
                    continue
                }
                return CallOutcome.Failed(
                    "The model ran out of output tokens before finishing its answer, even with a budget of $budget tokens.",
                    mark.elapsedNow().inWholeMilliseconds,
                    truncated = true,
                )
            } catch (e: ArbiterException) {
                if (e.isBackendUnavailable) return CallOutcome.BackendDown(e, mark.elapsedNow().inWholeMilliseconds)
                return CallOutcome.Failed(
                    e.message ?: e::class.simpleName ?: "The LLM call failed.",
                    mark.elapsedNow().inWholeMilliseconds,
                )
            }
        }
    }

    private fun countTokens(response: LlmResponse) {
        response.promptTokens?.let { promptTokens = (promptTokens ?: 0L) + it }
        response.outputTokens?.let { outputTokens = (outputTokens ?: 0L) + it }
    }

    private sealed interface CallOutcome {
        val durationMs: Long
        val warnings: List<String> get() = emptyList()

        data class Replied(val text: String, override val warnings: List<String>, override val durationMs: Long) : CallOutcome
        data class Failed(val message: String, override val durationMs: Long, val truncated: Boolean = false) : CallOutcome
        data class BackendDown(val error: ArbiterException, override val durationMs: Long) : CallOutcome
    }

    // ---------------------------------------------------------------- results and cache

    /**
     * Stores [result] for the contract at [pos], updates and saves the cache when [fresh], then emits it. The save
     * comes first so a collector that stops on this event still finds the result cached.
     */
    private suspend fun record(pos: Int, result: VerificationResult, fresh: Boolean) {
        results[pos] = result
        if (fresh) updateCache(pos, result)
        emitted++
        out.emit(VerificationEvent.ContractVerified(ref, result, emitted, total))
    }

    private suspend fun loadCache(store: CacheStore) {
        val loaded = try {
            store.load(ref.id)
        } catch (e: IOException) {
            warn("Could not read the verification cache (${e.message ?: e::class.simpleName}); every contract will be re-verified.")
            return
        }
        loaded.warnings.forEach { warn(it) }
        val map = loaded.cache.entries.toMutableMap()
        entries = map
        // Prune entries for contracts that no longer exist, unless the contract set is incomplete because a
        // contract file failed to load (then its contracts' entries must survive until the file is fixed).
        // Entries of book contracts are kept: a run without the book (a broken book file, a single-file check)
        // must not throw away their results (decision 1006).
        if (!contracts.hasErrors) {
            val current = list.mapTo(HashSet()) { it.path.value }
            if (map.keys.removeIf { it !in current && !BookPlanner.isDerived(ContractPath(it)) }) saveCache()
        }
    }

    private fun lookup(pos: Int): VerificationResult? {
        val map = entries ?: return null
        val contract = list[pos]
        if (contract.path.value in duplicatePaths) return null
        val scope = scopes[pos]!!
        val decision = CachePolicy.decide(
            entry = map[contract.path.value],
            contract = contract,
            expected = fingerprint(contract),
            textHash = textHash(scope),
            locate = { quote -> evidence.locate(quote, scope) },
        )
        return (decision as? CacheDecision.Hit)?.result
    }

    private suspend fun updateCache(pos: Int, result: VerificationResult) {
        val map = entries ?: return
        val path = list[pos].path.value
        if (path in duplicatePaths) return
        val scope = scopes[pos]
        val entry = scope?.let { CacheEntry.of(result, fingerprint(list[pos]), textHash(it), clock.instant().toString()) }
        val changed = if (entry != null) {
            map[path] = entry
            true
        } else {
            map.remove(path) != null
        }
        if (changed) saveCache()
    }

    private suspend fun saveCache() {
        val map = entries ?: return
        if (!cacheWritable) return
        try {
            store!!.save(ChapterCache(chapterId = ref.id, entries = map.toMap()))
        } catch (e: IOException) {
            cacheWritable = false
            warn("Could not save the verification cache (${e.message ?: e::class.simpleName}); results from this run will not be reused.")
        }
    }

    private fun fingerprint(contract: Contract) =
        CacheKeys.fingerprint(contract, llm.descriptor, PromptBuilder.PROMPT_VERSION)

    private fun textHash(scope: ScopedText): String =
        textHashes.getOrPut(scope.sectionId) { hasher.hash(scope.text) }

    // ---------------------------------------------------------------- reporting

    /** Emits a [VerificationEvent.Warning] the first time [message] occurs in this run. */
    private suspend fun warn(message: String) {
        if (runWarnings.add(message)) out.emit(VerificationEvent.Warning(ref, message))
    }

    /** The report over the results so far, in contract-set order. */
    private fun report(): ChapterVerificationReport {
        val done = results.filterNotNull()
        return ChapterVerificationReport(
            chapter = ref,
            source = chapter.sourceDescription,
            contractSources = contracts.sources,
            results = done,
            summary = VerificationSummary.fromResults(done),
            stats = RunStats(
                cacheHits = cacheHits,
                cacheMisses = total - cacheHits - skipped,
                llmCalls = llmCalls,
                promptTokens = promptTokens,
                outputTokens = outputTokens,
                durationMs = started.elapsedNow().inWholeMilliseconds,
                backend = llm.descriptor.backend,
                model = llm.descriptor.model,
                promptVersion = PromptBuilder.PROMPT_VERSION,
            ),
            warnings = chapter.warnings + contracts.warnings.map { it.render() } + runWarnings,
        )
    }
}
