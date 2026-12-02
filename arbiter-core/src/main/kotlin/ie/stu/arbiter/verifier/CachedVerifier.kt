package ie.stu.arbiter.verifier

import ie.stu.arbiter.cache.CacheManager
import ie.stu.arbiter.cache.CachedVerification
import ie.stu.arbiter.cache.VerificationCacheData
import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.model.Chapter
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Result of a verification that indicates whether it came from cache.
 */
data class CachedVerificationResult(
    val result: VerificationResult,
    val fromCache: Boolean,
    val durationMs: Long = 0
)

/**
 * A verifier that caches results and only re-verifies when necessary.
 *
 * @param llmClient The LLM client for verification
 * @param cacheManager Manager for reading/writing cache files
 */
class CachedVerifier(
    private val llmClient: LlmClient,
    private val cacheManager: CacheManager = CacheManager()
) {
    private val verifier = Verifier(llmClient)

    /**
     * Verify all contracts for a chapter, using cached results where valid.
     *
     * @param chapter The chapter to verify
     * @param contractsPath Path to contracts file (for cache location)
     * @return A Flow of CachedVerificationResults
     */
    fun verifyChapter(
        chapter: Chapter,
        contractsPath: String
    ): Flow<CachedVerificationResult> = flow {
        val cache = cacheManager.loadCache(contractsPath)
        var updatedCache = cache

        for (contract in chapter.contracts) {
            val pathStr = contract.path.value

            if (cache.isValid(pathStr, contract, chapter.content)) {
                // Cache hit - use cached result
                val cached = cache.getCached(pathStr)!!
                val result = cachedToResult(cached, contract)
                emit(CachedVerificationResult(result, fromCache = true))
            } else {
                // Cache miss - verify with LLM
                val result = verifier.verifyContract(chapter.content, contract)
                val cachedVerification = CachedVerification.fromResult(result, contract)
                updatedCache = updatedCache.withVerification(pathStr, cachedVerification)
                emit(CachedVerificationResult(result, fromCache = false))
            }
        }

        // Save updated cache
        cacheManager.saveCache(contractsPath, updatedCache)
    }

    /**
     * Verify all contracts for a chapter and return a complete report.
     *
     * @param chapter The chapter to verify
     * @param contractsPath Path to contracts file (for cache location)
     * @return A report with cache statistics
     */
    suspend fun verifyChapterComplete(
        chapter: Chapter,
        contractsPath: String
    ): CachedVerificationReport {
        val cache = cacheManager.loadCache(contractsPath)
        var updatedCache = cache

        val results = mutableListOf<VerificationResult>()
        val timings = mutableMapOf<String, Long>()
        var cacheHits = 0
        var cacheMisses = 0

        for (contract in chapter.contracts) {
            val pathStr = contract.path.value

            if (cache.isValid(pathStr, contract, chapter.content)) {
                // Cache hit
                val cached = cache.getCached(pathStr)!!
                results.add(cachedToResult(cached, contract))
                timings[pathStr] = 0L  // Cache hits are instant
                cacheHits++
            } else {
                // Cache miss - verify with LLM
                val startTime = System.currentTimeMillis()
                val result = verifier.verifyContract(chapter.content, contract)
                val duration = System.currentTimeMillis() - startTime

                val cachedVerification = CachedVerification.fromResult(result, contract)
                updatedCache = updatedCache.withVerification(pathStr, cachedVerification)
                results.add(result)
                timings[pathStr] = duration
                cacheMisses++
            }
        }

        // Save updated cache
        cacheManager.saveCache(contractsPath, updatedCache)

        return CachedVerificationReport(
            draftPath = chapter.draftPath,
            contractsPath = chapter.contractsPath,
            results = results,
            summary = VerificationSummary.fromResults(results),
            cacheHits = cacheHits,
            cacheMisses = cacheMisses,
            timings = timings
        )
    }

    /**
     * Convert a cached verification back to a VerificationResult.
     */
    private fun cachedToResult(cached: CachedVerification, contract: Contract): VerificationResult {
        return VerificationResult(
            contract = contract,
            status = cached.status,
            confidence = cached.confidence,
            evidence = cached.evidence,
            note = cached.note
        )
    }
}

/**
 * Verification report that includes cache statistics.
 */
data class CachedVerificationReport(
    val draftPath: String,
    val contractsPath: String,
    val results: List<VerificationResult>,
    val summary: VerificationSummary,
    val cacheHits: Int,
    val cacheMisses: Int,
    val timings: Map<String, Long> = emptyMap()
) {
    val totalDurationMs: Long get() = timings.values.sum()
    /**
     * Convert to a standard ChapterVerificationReport.
     */
    fun toStandardReport(): ChapterVerificationReport {
        return ChapterVerificationReport(
            draftPath = draftPath,
            contractsPath = contractsPath,
            results = results,
            summary = summary
        )
    }
}
