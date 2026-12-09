package ie.stu.arbiter.verifier

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus

/**
 * Second and third readings of problem verdicts (decision 0504).
 *
 * At a sampling temperature above 0, the same question can get a different verdict at another seed. So a PARTIAL or
 * VIOLATED verdict is read again at the next seed:
 * - if the second reading also finds a problem (any of PARTIAL, NOT_FOUND or VIOLATED), the first reading stands;
 * - if it finds none, a third reading at the seed after that decides. The side two of the three readings take
 *   (a problem, or none) is reported, with its confidence at most MEDIUM and a note listing the readings.
 *
 * Satisfied verdicts are never read again, so re-reading can dismiss a false alarm, but never invent a problem.
 * NOT_FOUND verdicts are not read again either. Measured live, they were most of the verdicts read again, nearly all
 * of them correct (shares of book contracts that rightly find nothing), and reading them again broke more than it
 * fixed.
 */
object Readings {

    /** The statuses read a second time. A later reading of any problem status ([VerificationStatus.isProblem]) agrees. */
    val RECHECKED: Set<VerificationStatus> = setOf(VerificationStatus.PARTIAL, VerificationStatus.VIOLATED)

    /** True when [result] is a problem verdict that has not had its second reading. */
    fun needsSecond(result: VerificationResult): Boolean = result.status in RECHECKED && result.readings.isEmpty()

    /** The seed for reading [reading] (1 for the first) when the first uses [seed]; null (no seed sent) stays null. */
    fun seed(seed: Int?, reading: Int): Int? = seed?.plus(reading - 1)

    /**
     * The verdict once [second] has read [first] (a [RECHECKED] status) again, or null when the two disagree (one
     * finds a problem, the other none) and a third reading must decide. Neither may be an ERROR.
     */
    fun afterSecond(first: VerificationResult, second: VerificationResult): VerificationResult? {
        require(first.status in RECHECKED) { "only PARTIAL and VIOLATED verdicts are read again, not ${first.status}" }
        require(second.status != VerificationStatus.ERROR) { "an ERROR is not a reading" }
        if (!second.status.isProblem) return null
        return first.copy(
            readings = listOf(first.status, second.status),
            fromCache = false,
            durationMs = total(first, second),
        )
    }

    /**
     * The verdict after a [third] reading broke the tie between [first] (a problem) and [second] (none). The side two
     * readings take wins: [first] when [third] finds a problem, else the more confident of [second] and [third].
     */
    fun afterThird(first: VerificationResult, second: VerificationResult, third: VerificationResult): VerificationResult {
        require(second.status != VerificationStatus.ERROR && third.status != VerificationStatus.ERROR) { "an ERROR is not a reading" }
        require(first.status in RECHECKED && !second.status.isProblem) { "a third reading breaks a tie" }
        val chosen = if (third.status.isProblem) first else listOf(second, third).minBy { it.confidence.ordinal }
        val readings = listOf(first.status, second.status, third.status)
        val lowered = chosen.confidence == Confidence.HIGH
        val note = "Arbiter: read three times (${readings.joinToString(", ") { word(it) }}), and two of the three agree." +
            if (lowered) " Confidence was lowered to medium." else ""
        return chosen.copy(
            confidence = if (lowered) Confidence.MEDIUM else chosen.confidence,
            note = listOfNotNull(chosen.note?.takeIf { it.isNotBlank() }, note).joinToString(" "),
            readings = readings,
            fromCache = false,
            durationMs = total(first, second, third),
        )
    }

    private fun total(vararg results: VerificationResult): Long? =
        results.mapNotNull { it.durationMs }.takeIf { it.isNotEmpty() }?.sum()

    private fun word(status: VerificationStatus): String = status.name.lowercase().replace('_', ' ')
}
