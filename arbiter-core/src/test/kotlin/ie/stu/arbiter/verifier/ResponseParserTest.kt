package ie.stu.arbiter.verifier

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ResponseParserTest {

    private val sampleContract = Contract(
        path = ContractPath("must_establish.protagonist.name"),
        description = "Character's name introduced",
        category = ContractCategory.MUST_ESTABLISH
    )

    @Test
    fun `parses valid JSON response`() {
        val response = """
            {
              "status": "satisfied",
              "confidence": "high",
              "evidence": "Renick Val wiped the sweat from his forehead",
              "note": null
            }
        """.trimIndent()

        val result = ResponseParser.parse(response, sampleContract)

        assertEquals(VerificationStatus.SATISFIED, result.status)
        assertEquals(Confidence.HIGH, result.confidence)
        assertEquals("Renick Val wiped the sweat from his forehead", result.evidence)
        assertNull(result.note)
    }

    @Test
    fun `parses JSON wrapped in markdown code block`() {
        val response = """
            ```json
            {
              "status": "partial",
              "confidence": "medium",
              "evidence": "The character is mentioned",
              "note": "Name implied but not stated"
            }
            ```
        """.trimIndent()

        val result = ResponseParser.parse(response, sampleContract)

        assertEquals(VerificationStatus.PARTIAL, result.status)
        assertEquals(Confidence.MEDIUM, result.confidence)
        assertEquals("The character is mentioned", result.evidence)
        assertEquals("Name implied but not stated", result.note)
    }

    @Test
    fun `parses JSON with surrounding text`() {
        val response = """
            Here is my analysis:
            {
              "status": "not_found",
              "confidence": "low",
              "evidence": null,
              "note": "No mention of character name"
            }
            That concludes my review.
        """.trimIndent()

        val result = ResponseParser.parse(response, sampleContract)

        assertEquals(VerificationStatus.NOT_FOUND, result.status)
        assertEquals(Confidence.LOW, result.confidence)
        assertNull(result.evidence)
        assertEquals("No mention of character name", result.note)
    }

    @Test
    fun `handles violated status`() {
        val response = """
            {
              "status": "violated",
              "confidence": "high",
              "evidence": "Character is named differently",
              "note": "Name contradicts requirement"
            }
        """.trimIndent()

        val result = ResponseParser.parse(response, sampleContract)

        assertEquals(VerificationStatus.VIOLATED, result.status)
    }

    @Test
    fun `handles malformed JSON gracefully`() {
        val response = "This is not valid JSON at all"

        val result = ResponseParser.parse(response, sampleContract)

        assertEquals(VerificationStatus.NOT_FOUND, result.status)
        assertEquals(Confidence.LOW, result.confidence)
        assertNull(result.evidence)
        assertEquals(sampleContract, result.contract)
    }

    @Test
    fun `handles empty response gracefully`() {
        val response = ""

        val result = ResponseParser.parse(response, sampleContract)

        assertEquals(VerificationStatus.NOT_FOUND, result.status)
        assertEquals(Confidence.LOW, result.confidence)
    }

    @Test
    fun `handles case-insensitive status values`() {
        val response = """
            {
              "status": "SATISFIED",
              "confidence": "HIGH",
              "evidence": "Found it",
              "note": null
            }
        """.trimIndent()

        val result = ResponseParser.parse(response, sampleContract)

        assertEquals(VerificationStatus.SATISFIED, result.status)
        assertEquals(Confidence.HIGH, result.confidence)
    }

    @Test
    fun `filters out string null values for evidence`() {
        val response = """
            {
              "status": "not_found",
              "confidence": "low",
              "evidence": "null",
              "note": "null"
            }
        """.trimIndent()

        val result = ResponseParser.parse(response, sampleContract)

        assertNull(result.evidence)
        assertNull(result.note)
    }
}
