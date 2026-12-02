package ie.stu.arbiter.cache

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.time.Instant

/*
 * v1 cache model, kept compiling but UNUSED since Phase 1 (decision 0102): nothing reads or writes
 * `arbiter-cache.yaml` any more, and its reuse rule is unsound (findings F03, F04, F05). The VER workstream
 * replaces everything in `cache/` with cache v2 (decision 0008); `computeHash` may be reused.
 */

/**
 * v1: a cached verification result for a single contract.
 */
@Serializable
data class CachedVerification(
    val status: VerificationStatus,
    val confidence: Confidence,
    val evidence: String?,
    val evidenceHash: String?,
    val contractHash: String,
    val note: String?,
    val verifiedAt: String  // ISO-8601 timestamp
) {
    companion object {
        /** Captures [result] for [contract]; keeps only the first evidence quote (v1 had a single string). */
        fun fromResult(result: VerificationResult, contract: Contract): CachedVerification {
            val evidence = result.evidence.firstOrNull()?.quote
            return CachedVerification(
                status = result.status,
                confidence = result.confidence,
                evidence = evidence,
                evidenceHash = evidence?.let { computeHash(it) },
                contractHash = computeHash(contract.description),
                note = result.note,
                verifiedAt = Instant.now().toString()
            )
        }
    }
}

/**
 * v1: the full verification cache for a chapter.
 */
@Serializable
data class VerificationCacheData(
    val version: Int = 1,
    val verifications: Map<String, CachedVerification> = emptyMap()
) {
    /**
     * Check if a cached verification is still valid (v1 rule).
     *
     * A cached result is valid if:
     * 1. The contract description hasn't changed (same hash)
     * 2. There is evidence text AND it still exists in the current prose
     *
     * Contracts with no specific evidence (whole-chapter checks) always re-verify.
     */
    fun isValid(contractPath: String, contract: Contract, currentProse: String): Boolean {
        val cached = verifications[contractPath] ?: return false

        // Contract description changed - re-verify
        if (cached.contractHash != computeHash(contract.description)) {
            return false
        }

        // No evidence means whole-chapter contract - always re-verify
        val evidence = cached.evidence ?: return false

        // Evidence must still exist exactly in prose
        return currentProse.contains(evidence)
    }

    /**
     * Get the cached result for a contract path.
     */
    fun getCached(contractPath: String): CachedVerification? {
        return verifications[contractPath]
    }

    /**
     * Create a new cache with an updated verification.
     */
    fun withVerification(contractPath: String, cached: CachedVerification): VerificationCacheData {
        return copy(verifications = verifications + (contractPath to cached))
    }

    /**
     * Create a new cache with multiple updated verifications.
     */
    fun withVerifications(updates: Map<String, CachedVerification>): VerificationCacheData {
        return copy(verifications = verifications + updates)
    }
}

/**
 * Compute a SHA-256 hash of the given text (UTF-8), as 64 lower-case hex characters.
 */
fun computeHash(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val hashBytes = digest.digest(text.toByteArray(Charsets.UTF_8))
    return hashBytes.joinToString("") { "%02x".format(it) }
}
