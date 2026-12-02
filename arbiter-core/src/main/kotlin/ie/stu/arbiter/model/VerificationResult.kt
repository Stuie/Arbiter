package ie.stu.arbiter.model

import kotlinx.serialization.Serializable

/**
 * The result of verifying a single contract against prose content.
 */
@Serializable
data class VerificationResult(
    val contract: Contract,
    val status: VerificationStatus,
    val confidence: Confidence,
    val evidence: String? = null,
    val note: String? = null
)

/**
 * The verification status of a contract.
 */
@Serializable
enum class VerificationStatus {
    /** The requirement is clearly and fully met */
    SATISFIED,

    /** The requirement is implied or partially met */
    PARTIAL,

    /** No evidence for or against the requirement */
    NOT_FOUND,

    /** The prose contradicts the requirement */
    VIOLATED;

    /** Severity level for sorting (higher = worse) */
    val severity: Int get() = when (this) {
        VIOLATED -> 3
        NOT_FOUND -> 2
        PARTIAL -> 1
        SATISFIED -> 0
    }
}

/**
 * The confidence level of a verification result.
 */
@Serializable
enum class Confidence {
    /** Clear, unambiguous evidence */
    HIGH,

    /** Reasonable interpretation but some ambiguity */
    MEDIUM,

    /** Uncertain or requires significant inference */
    LOW
}

/**
 * A complete verification report for a chapter.
 */
@Serializable
data class ChapterVerificationReport(
    val draftPath: String,
    val contractsPath: String,
    val results: List<VerificationResult>,
    val summary: VerificationSummary
)

/**
 * Summary statistics for a verification report.
 */
@Serializable
data class VerificationSummary(
    val total: Int,
    val satisfied: Int,
    val partial: Int,
    val notFound: Int,
    val violated: Int
) {
    companion object {
        fun fromResults(results: List<VerificationResult>): VerificationSummary {
            return VerificationSummary(
                total = results.size,
                satisfied = results.count { it.status == VerificationStatus.SATISFIED },
                partial = results.count { it.status == VerificationStatus.PARTIAL },
                notFound = results.count { it.status == VerificationStatus.NOT_FOUND },
                violated = results.count { it.status == VerificationStatus.VIOLATED }
            )
        }
    }
}
