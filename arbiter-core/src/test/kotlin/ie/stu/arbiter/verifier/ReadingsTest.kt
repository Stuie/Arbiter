package ie.stu.arbiter.verifier

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationStatus.NOT_FOUND
import ie.stu.arbiter.model.VerificationStatus.PARTIAL
import ie.stu.arbiter.model.VerificationStatus.SATISFIED
import ie.stu.arbiter.model.VerificationStatus.VIOLATED
import ie.stu.arbiter.testing.TestContracts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The rules for second and third readings (decision 0504). */
class ReadingsTest {

    private val contract = TestContracts.contract("must_occur[0]")

    private fun reading(status: VerificationStatus, confidence: Confidence = Confidence.HIGH, note: String? = null, ms: Long? = 10) =
        VerificationResult(contract, status, confidence, note = note, durationMs = ms)

    @Test
    fun `only partial and violated verdicts without readings are read again`() {
        assertFalse(Readings.needsSecond(reading(NOT_FOUND)), "a not-found verdict is read once")
        assertTrue(Readings.needsSecond(reading(PARTIAL)))
        assertTrue(Readings.needsSecond(reading(VIOLATED)))
        assertFalse(Readings.needsSecond(reading(SATISFIED)))
        assertFalse(Readings.needsSecond(VerificationResult.error(contract, "unusable")))
        assertFalse(Readings.needsSecond(VerificationResult.skipped(contract)))
        assertFalse(Readings.needsSecond(reading(PARTIAL).copy(readings = listOf(PARTIAL, PARTIAL))))
    }

    @Test
    fun `each reading takes the next seed, and no seed stays no seed`() {
        assertEquals(42, Readings.seed(42, 1))
        assertEquals(43, Readings.seed(42, 2))
        assertEquals(44, Readings.seed(42, 3))
        assertNull(Readings.seed(null, 2))
    }

    @Test
    fun `a second reading that also finds a problem keeps the first verdict as it was`() {
        val first = reading(VIOLATED, note = "the model's note").copy(fromCache = true)
        val decided = Readings.afterSecond(first, reading(NOT_FOUND, Confidence.MEDIUM))!!
        assertEquals(VIOLATED, decided.status)
        assertEquals(Confidence.HIGH, decided.confidence)
        assertEquals("the model's note", decided.note)
        assertEquals(listOf(VIOLATED, NOT_FOUND), decided.readings)
        assertFalse(decided.fromCache)
        assertEquals(20, decided.durationMs)
    }

    @Test
    fun `a second reading that finds no problem asks for a third`() {
        assertNull(Readings.afterSecond(reading(VIOLATED), reading(SATISFIED)))
        assertFailsWith<IllegalArgumentException> { Readings.afterSecond(reading(SATISFIED), reading(NOT_FOUND)) }
        assertFailsWith<IllegalArgumentException> { Readings.afterSecond(reading(NOT_FOUND), reading(NOT_FOUND)) }
        assertFailsWith<IllegalArgumentException> { Readings.afterSecond(reading(VIOLATED), VerificationResult.error(contract, "x")) }
    }

    @Test
    fun `a second reading of any problem agrees with the first`() {
        assertEquals(listOf(PARTIAL, NOT_FOUND), Readings.afterSecond(reading(PARTIAL), reading(NOT_FOUND))!!.readings)
        assertEquals(PARTIAL, Readings.afterSecond(reading(PARTIAL), reading(VIOLATED))!!.status)
        assertEquals(VIOLATED, Readings.afterThird(reading(VIOLATED), reading(SATISFIED), reading(NOT_FOUND)).status)
    }

    @Test
    fun `when the third reading finds no problem, the more confident of the two passing readings is reported`() {
        val second = reading(SATISFIED, Confidence.LOW, note = "second")
        val third = reading(SATISFIED, Confidence.HIGH, note = "third")
        val decided = Readings.afterThird(reading(VIOLATED), second, third)
        assertEquals(SATISFIED, decided.status)
        assertEquals(Confidence.MEDIUM, decided.confidence, "two of three is at most medium")
        assertEquals(listOf(VIOLATED, SATISFIED, SATISFIED), decided.readings)
        assertEquals(
            "third Arbiter: read three times (violated, satisfied, satisfied), and two of the three agree. Confidence was lowered to medium.",
            decided.note,
        )
        assertEquals(30, decided.durationMs)
    }

    @Test
    fun `when the third reading finds a problem, the first verdict is reported`() {
        val first = reading(PARTIAL, Confidence.LOW)
        val decided = Readings.afterThird(first, reading(SATISFIED), reading(NOT_FOUND))
        assertEquals(PARTIAL, decided.status)
        assertEquals(Confidence.LOW, decided.confidence, "a low confidence stays low")
        assertEquals("Arbiter: read three times (partial, satisfied, not found), and two of the three agree.", decided.note)
        assertEquals(listOf(PARTIAL, SATISFIED, NOT_FOUND), decided.readings)
    }

    @Test
    fun `durations are summed over the readings that have one`() {
        val decided = Readings.afterThird(reading(VIOLATED, ms = null), reading(SATISFIED, ms = 5), reading(SATISFIED, ms = null))
        assertEquals(5, decided.durationMs)
        assertNull(Readings.afterSecond(reading(PARTIAL, ms = null), reading(NOT_FOUND, ms = null))!!.durationMs)
    }
}
