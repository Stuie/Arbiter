package ie.stu.arbiter.cache

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import kotlinx.serialization.Serializable

/**
 * Version of the cache file format written by [JsonDirectoryCacheStore]. Files with any other version are
 * ignored (and rebuilt). Version 1 was the prototype's `arbiter-cache.yaml`, which is never read (decision 0008).
 */
const val CACHE_SCHEMA_VERSION: Int = 2

/**
 * The cached results of one chapter: the content of one cache file.
 *
 * @property schemaVersion [CACHE_SCHEMA_VERSION] for files this build writes.
 * @property chapterId the `ChapterRef.id` the entries belong to.
 * @property entries cached results keyed by contract path (`ContractPath.value`).
 */
@Serializable
data class ChapterCache(
    val schemaVersion: Int = CACHE_SCHEMA_VERSION,
    val chapterId: String,
    val entries: Map<String, CacheEntry> = emptyMap(),
)

/**
 * One cached verdict for one contract path.
 *
 * Only real verdicts are cached: never `VerificationStatus.ERROR` or `VerificationStatus.SKIPPED`.
 *
 * @property fingerprint what produced the verdict (contract text, backend and model, prompt version); any
 *   difference from the current run makes the entry a miss.
 * @property textHash [TextHasher] hash of the text the verdict was produced on: the whole chapter, or the
 *   section for section-scoped contracts.
 * @property status the verdict.
 * @property confidence the confidence after Arbiter's evidence check.
 * @property evidence the quotes as the model wrote them, with whether each was located in the text at the time.
 *   Spans are not stored: they are re-located in the current text whenever the entry is reused.
 * @property note the result's note (including any note Arbiter added).
 * @property verifiedAt ISO-8601 instant the verdict was produced, for diagnostics.
 * @property readings `VerificationResult.readings`: empty when the verdict was read once. A cached PARTIAL or
 *   VIOLATED verdict with no readings has not had its second reading yet (it was cached before re-checks existed, with re-checks
 *   off, or before a re-check could finish), so a run with re-checks on reads it again (decision 0504).
 */
@Serializable
data class CacheEntry(
    val fingerprint: CacheFingerprint,
    val textHash: String,
    val status: VerificationStatus,
    val confidence: Confidence,
    val evidence: List<CachedQuote> = emptyList(),
    val note: String? = null,
    val verifiedAt: String? = null,
    val readings: List<VerificationStatus> = emptyList(),
) {
    companion object {
        /**
         * The entry for a fresh [result], or null when the result must not be cached (ERROR).
         *
         * @param fingerprint the run's fingerprint for the result's contract.
         * @param textHash the hash of the scoped text the verdict was produced on.
         * @param verifiedAt ISO-8601 timestamp.
         */
        fun of(
            result: VerificationResult,
            fingerprint: CacheFingerprint,
            textHash: String,
            verifiedAt: String?,
        ): CacheEntry? {
            if (result.status == VerificationStatus.ERROR || result.status == VerificationStatus.SKIPPED) return null
            return CacheEntry(
                fingerprint = fingerprint,
                textHash = textHash,
                status = result.status,
                confidence = result.confidence,
                evidence = result.evidence.map { CachedQuote(it.quote, it.verified) },
                note = result.note,
                verifiedAt = verifiedAt,
                readings = result.readings,
            )
        }
    }
}

/**
 * Identifies everything other than the chapter text that a verdict depends on (plan §4 VER, decision 0008).
 *
 * @property contract [CacheKeys.contractFingerprint]: a hash of the contract's category, scope and description.
 * @property llm [CacheKeys.llmFingerprint]: `backend/model`, readable on purpose.
 * @property prompt the verifier's prompt version (`PromptBuilder.PROMPT_VERSION`).
 */
@Serializable
data class CacheFingerprint(
    val contract: String,
    val llm: String,
    val prompt: String,
)

/**
 * A quote stored with a cached verdict.
 *
 * @property quote the quote exactly as the model wrote it.
 * @property verified whether it was located in the text when the verdict was produced.
 */
@Serializable
data class CachedQuote(
    val quote: String,
    val verified: Boolean,
)
