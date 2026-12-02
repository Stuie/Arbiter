package ie.stu.arbiter.cache

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VerificationCacheTest {

    private val sampleContract = Contract(
        path = ContractPath("must_establish.protagonist.name"),
        description = "Character's name introduced",
        category = ContractCategory.MUST_ESTABLISH
    )

    private val sampleProse = """
        Renick Val wiped the sweat from his forehead as he approached the tavern.
        The sun beat down mercilessly on the dusty road.
    """.trimIndent()

    @Test
    fun `cache hit when evidence exists in prose and contract unchanged`() {
        val cached = CachedVerification(
            status = VerificationStatus.SATISFIED,
            confidence = Confidence.HIGH,
            evidence = "Renick Val wiped the sweat from his forehead",
            evidenceHash = computeHash("Renick Val wiped the sweat from his forehead"),
            contractHash = computeHash(sampleContract.description),
            note = null,
            verifiedAt = Instant.now().toString()
        )

        val cache = VerificationCacheData(
            verifications = mapOf(sampleContract.path.value to cached)
        )

        assertTrue(cache.isValid(sampleContract.path.value, sampleContract, sampleProse))
    }

    @Test
    fun `cache miss when evidence no longer in prose`() {
        val cached = CachedVerification(
            status = VerificationStatus.SATISFIED,
            confidence = Confidence.HIGH,
            evidence = "This text no longer exists in the prose",
            evidenceHash = computeHash("This text no longer exists in the prose"),
            contractHash = computeHash(sampleContract.description),
            note = null,
            verifiedAt = Instant.now().toString()
        )

        val cache = VerificationCacheData(
            verifications = mapOf(sampleContract.path.value to cached)
        )

        assertFalse(cache.isValid(sampleContract.path.value, sampleContract, sampleProse))
    }

    @Test
    fun `cache miss when contract description changed`() {
        val cached = CachedVerification(
            status = VerificationStatus.SATISFIED,
            confidence = Confidence.HIGH,
            evidence = "Renick Val wiped the sweat from his forehead",
            evidenceHash = computeHash("Renick Val wiped the sweat from his forehead"),
            contractHash = computeHash("Old contract description"),
            note = null,
            verifiedAt = Instant.now().toString()
        )

        val cache = VerificationCacheData(
            verifications = mapOf(sampleContract.path.value to cached)
        )

        assertFalse(cache.isValid(sampleContract.path.value, sampleContract, sampleProse))
    }

    @Test
    fun `cache miss when no evidence (whole-chapter contract)`() {
        val cached = CachedVerification(
            status = VerificationStatus.SATISFIED,
            confidence = Confidence.MEDIUM,
            evidence = null,
            evidenceHash = null,
            contractHash = computeHash(sampleContract.description),
            note = "Overall tone is consistent",
            verifiedAt = Instant.now().toString()
        )

        val cache = VerificationCacheData(
            verifications = mapOf(sampleContract.path.value to cached)
        )

        // Whole-chapter contracts always re-verify
        assertFalse(cache.isValid(sampleContract.path.value, sampleContract, sampleProse))
    }

    @Test
    fun `cache miss when contract not in cache`() {
        val cache = VerificationCacheData()

        assertFalse(cache.isValid(sampleContract.path.value, sampleContract, sampleProse))
    }

    @Test
    fun `withVerification adds new entry`() {
        val cache = VerificationCacheData()

        val cached = CachedVerification(
            status = VerificationStatus.SATISFIED,
            confidence = Confidence.HIGH,
            evidence = "test",
            evidenceHash = computeHash("test"),
            contractHash = computeHash("desc"),
            note = null,
            verifiedAt = Instant.now().toString()
        )

        val updated = cache.withVerification("test.path", cached)

        assertEquals(cached, updated.getCached("test.path"))
        assertEquals(1, updated.verifications.size)
    }

    @Test
    fun `computeHash produces consistent results`() {
        val text = "Hello, World!"
        val hash1 = computeHash(text)
        val hash2 = computeHash(text)

        assertEquals(hash1, hash2)
        assertEquals(64, hash1.length) // SHA-256 produces 64 hex chars
    }

    @Test
    fun `computeHash produces different results for different text`() {
        val hash1 = computeHash("Hello")
        val hash2 = computeHash("World")

        assertTrue(hash1 != hash2)
    }

    @Test
    fun `fromResult keeps the first evidence quote of a v2 result`() {
        val result = VerificationResult(
            contract = sampleContract,
            status = VerificationStatus.SATISFIED,
            confidence = Confidence.HIGH,
            evidence = listOf(
                Evidence.located("Renick Val wiped the sweat", TextSpan(0, 26)),
                Evidence.unverified("second quote"),
            ),
        )

        val cached = CachedVerification.fromResult(result, sampleContract)

        assertEquals("Renick Val wiped the sweat", cached.evidence)
        assertEquals(computeHash("Renick Val wiped the sweat"), cached.evidenceHash)
        assertEquals(computeHash(sampleContract.description), cached.contractHash)
    }
}
