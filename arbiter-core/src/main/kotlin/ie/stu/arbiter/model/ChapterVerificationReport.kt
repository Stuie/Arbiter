package ie.stu.arbiter.model

import ie.stu.arbiter.ingest.ChapterRef
import kotlinx.serialization.Serializable

/**
 * Counts of results by status.
 *
 * Invariant: `total == satisfied + partial + notFound + violated + errors + skipped`.
 */
@Serializable
data class VerificationSummary(
    val total: Int,
    val satisfied: Int,
    val partial: Int,
    val notFound: Int,
    val violated: Int,
    val errors: Int,
    val skipped: Int = 0,
) {
    /** Results that need attention: neither [VerificationStatus.SATISFIED] nor [VerificationStatus.SKIPPED]. */
    val problems: Int get() = total - satisfied - skipped

    /** Results the text did not (fully) meet: partial, not found and violated (errors excluded). */
    val failed: Int get() = partial + notFound + violated

    companion object {
        /** Summarises [results]. */
        fun fromResults(results: List<VerificationResult>): VerificationSummary = VerificationSummary(
            total = results.size,
            satisfied = results.count { it.status == VerificationStatus.SATISFIED },
            partial = results.count { it.status == VerificationStatus.PARTIAL },
            notFound = results.count { it.status == VerificationStatus.NOT_FOUND },
            violated = results.count { it.status == VerificationStatus.VIOLATED },
            errors = results.count { it.status == VerificationStatus.ERROR },
            skipped = results.count { it.status == VerificationStatus.SKIPPED },
        )
    }
}

/**
 * Cost and provenance of one chapter's verification run.
 *
 * @property cacheHits results reused from the cache.
 * @property cacheMisses contracts that needed an LLM verdict in this run (including ones that ended in ERROR).
 * @property llmCalls `LlmClient.complete` calls made, including retries.
 * @property promptTokens total prompt tokens reported by the backend, or null if it reported none.
 * @property outputTokens total output tokens reported by the backend, or null if it reported none.
 * @property durationMs wall-clock time of the whole run for this chapter.
 * @property backend `LlmDescriptor.backend`, e.g. `ollama`.
 * @property model `LlmDescriptor.model`, e.g. `gpt-oss:20b`.
 * @property promptVersion the verifier's prompt version (part of cache keys).
 */
@Serializable
data class RunStats(
    val cacheHits: Int,
    val cacheMisses: Int,
    val llmCalls: Int,
    val promptTokens: Long? = null,
    val outputTokens: Long? = null,
    val durationMs: Long,
    val backend: String,
    val model: String,
    val promptVersion: String,
)

/**
 * The complete result of verifying one chapter. This is the JSON report format (`--format json`).
 *
 * @property schemaVersion report schema version; 2 for Arbiter v2 (v1 reports had no such field).
 * @property chapter which chapter was verified.
 * @property source human-readable description of where the chapter came from, e.g.
 *   `neo: My Novel (C:/…/book-abc)`; the verifier copies `ManuscriptChapter.sourceDescription`.
 * @property contractSources human-readable descriptions of where the contracts came from
 *   (copied from `ContractSet.sources`).
 * @property results one result per contract, in the order of `ContractSet.contracts` (not completion order).
 * @property summary counts over [results].
 * @property stats cost and provenance of the run.
 * @property warnings chapter ingest warnings, contract warnings and verifier warnings, as display strings.
 */
@Serializable
data class ChapterVerificationReport(
    val schemaVersion: Int = 2,
    val chapter: ChapterRef,
    val source: String,
    val contractSources: List<String>,
    val results: List<VerificationResult>,
    val summary: VerificationSummary,
    val stats: RunStats,
    val warnings: List<String> = emptyList(),
)
