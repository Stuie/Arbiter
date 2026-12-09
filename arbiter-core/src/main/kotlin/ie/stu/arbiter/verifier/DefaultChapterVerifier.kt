package ie.stu.arbiter.verifier

import java.io.IOException
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.cache.CachePolicy
import ie.stu.arbiter.cache.CacheKeys
import ie.stu.arbiter.cache.CacheDecision
import ie.stu.arbiter.cache.CacheStore
import ie.stu.arbiter.cache.TextHasher
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.text.QuoteLocator
import ie.stu.arbiter.text.TextNormalizer
import ie.stu.arbiter.text.TolerantQuoteLocator
import ie.stu.arbiter.text.TypographicNormalizer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.Clock

/**
 * The v2 [ChapterVerifier]: one code path for every front end (findings F16-F20, F32; decisions 0500-0503).
 *
 * For each run it:
 * 0. for a chapter with no text yet, emits `Started`, one SKIPPED `ContractVerified` per contract and `Completed`,
 *    without asking the model or touching the cache (decision 0915); otherwise
 * 1. emits `Started`, loads the chapter's cache (when [cache] is set and `VerifyOptions.useCache`), and emits a
 *    `ContractVerified` for every cache hit ([ie.stu.arbiter.cache.CachePolicy]) and every contract whose section
 *    does not exist (ERROR), before any LLM call;
 * 2. plans the remaining contracts into calls with [BatchPlanner] (by reasoning tier, at most
 *    `VerifyOptions.maxBatchSize` per call, or one per call for SINGLE);
 * 3. for each call emits `BatchStarted`, sends prompt v2 ([PromptBuilder]) with a JSON Schema, and parses the reply
 *    ([ResponseParser]); a reply cut off at the output limit is retried once with twice the budget;
 * 4. checks each answer's evidence ([EvidenceVerifier]), saves the cache, then emits `ContractVerified`; contracts
 *    a batch reply left out (or answered unusably) are retried once on their own;
 * 5. with `VerifyOptions.recheck`, holds back each PARTIAL or VIOLATED verdict, including a
 *    cached one that never had a second reading, and asks about them again at the next seed, then a third time
 *    where the two readings disagree ([Readings], decision 0504); each call emits `BatchStarted` with its reading;
 * 6. turns every per-contract failure into an ERROR result (never a fake NOT_FOUND), and ends with `Completed`, or
 *    with `Failed` and a partial report when the backend becomes unavailable.
 *
 * The cache is saved after every result, before the result is emitted, so a crash, a backend failure or a
 * cancelled collector never loses completed work (F07). The event contract is the one on [ChapterVerifier.verify].
 *
 * @param llm the model client.
 * @param cache where results are cached; null for no caching.
 * @param normalizer normalizes text for cache hashes ([TypographicNormalizer] by default; decision 0204).
 * @param quoteLocator locates evidence quotes ([TolerantQuoteLocator] over [normalizer] by default; decision 0205).
 * @param clock timestamps cache entries.
 */
class DefaultChapterVerifier(
    private val llm: LlmClient,
    private val cache: CacheStore? = null,
    normalizer: TextNormalizer = TypographicNormalizer(),
    quoteLocator: QuoteLocator = TolerantQuoteLocator(normalizer),
    private val clock: Clock = Clock.systemUTC(),
) : ChapterVerifier {

    private val evidence = EvidenceVerifier(quoteLocator)
    private val hasher = TextHasher(normalizer)

    override fun verify(
        chapter: ManuscriptChapter,
        contracts: ContractSet,
        options: VerifyOptions,
    ): Flow<VerificationEvent> = flow {
        VerificationRun(
            llm = llm,
            store = cache?.takeIf { options.useCache },
            evidence = evidence,
            hasher = hasher,
            clock = clock,
            chapter = chapter,
            contracts = contracts,
            options = options,
            out = this,
        ).execute()
    }

    override suspend fun cached(chapter: ManuscriptChapter, contracts: List<Contract>, options: VerifyOptions): Map<String, VerificationResult> {
        val store = cache?.takeIf { options.useCache } ?: return emptyMap()
        if (contracts.isEmpty() || chapter.text.isBlank()) return emptyMap()
        val entries = try {
            store.load(chapter.ref.id).cache.entries
        } catch (e: IOException) {
            return emptyMap()
        }
        val hashes = HashMap<String?, String>()
        val out = LinkedHashMap<String, VerificationResult>()
        for (contract in contracts) {
            val scope = ScopedText.of(chapter, contract) ?: continue
            val decision = CachePolicy.decide(
                entry = entries[contract.path.value],
                contract = contract,
                expected = CacheKeys.fingerprint(contract, llm.descriptor, PromptBuilder.PROMPT_VERSION),
                textHash = hashes.getOrPut(scope.sectionId) { hasher.hash(scope.text) },
                locate = { quote -> evidence.locate(quote, scope) },
            )
            if (decision is CacheDecision.Hit) out[contract.path.value] = decision.result
        }
        return out
    }

    companion object {
        /** The prompt version reported in `RunStats.promptVersion` and used in cache fingerprints. */
        const val PROMPT_VERSION: String = PromptBuilder.PROMPT_VERSION
    }
}
