package ie.stu.arbiter.testing

import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.RunStats
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationSummary

/**
 * Builds [VerificationResult]s and [ChapterVerificationReport]s for formatter and report tests, without running
 * a verifier.
 *
 * ```kotlin
 * val report = TestReports.report(
 *     TestReports.result("must_occur[0]", VerificationStatus.SATISFIED, evidence = listOf(Evidence.unverified("q"))),
 *     TestReports.result("must_not[0]", VerificationStatus.VIOLATED),
 * )
 * ```
 */
object TestReports {

    /** A result for a contract at [path] (category inferred from the path, see [TestContracts.contract]). */
    fun result(
        path: String,
        status: VerificationStatus,
        confidence: Confidence = Confidence.HIGH,
        evidence: List<Evidence> = emptyList(),
        note: String? = null,
        fromCache: Boolean = false,
        durationMs: Long? = null,
        description: String = "Requirement for $path",
        category: ContractCategory? = null,
    ): VerificationResult {
        val contract = if (category != null) {
            TestContracts.contract(path, description, category)
        } else {
            TestContracts.contract(path, description)
        }
        return if (status == VerificationStatus.ERROR) {
            VerificationResult.error(contract, note ?: "Test error", durationMs)
        } else {
            VerificationResult(contract, status, confidence, evidence, note, fromCache, durationMs)
        }
    }

    /** Default run statistics for test reports. */
    fun stats(
        cacheHits: Int = 0,
        cacheMisses: Int = 0,
        llmCalls: Int = 0,
        durationMs: Long = 1_000,
    ): RunStats = RunStats(
        cacheHits = cacheHits,
        cacheMisses = cacheMisses,
        llmCalls = llmCalls,
        durationMs = durationMs,
        backend = "fake",
        model = "fake-model",
        promptVersion = "test",
    )

    /** A report over [results] with a computed summary. */
    fun report(
        vararg results: VerificationResult,
        chapter: ChapterRef = TestChapters.ref(),
        source: String = "test: ${chapter.id}",
        contractSources: List<String> = listOf("test"),
        stats: RunStats = stats(
            cacheHits = results.count { it.fromCache },
            cacheMisses = results.count { !it.fromCache },
            llmCalls = results.count { !it.fromCache },
        ),
        warnings: List<String> = emptyList(),
    ): ChapterVerificationReport = ChapterVerificationReport(
        chapter = chapter,
        source = source,
        contractSources = contractSources,
        results = results.toList(),
        summary = VerificationSummary.fromResults(results.toList()),
        stats = stats,
        warnings = warnings,
    )
}
