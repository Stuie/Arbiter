package ie.stu.arbiter.verifier

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.VerificationStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        assertEquals(listOf(Evidence.unverified("Renick Val wiped the sweat from his forehead")), result.evidence)
        assertNull(result.note)
        assertNull(result.error)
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
        assertEquals("The character is mentioned", result.evidence.single().quote)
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
        assertTrue(result.evidence.isEmpty())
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
    fun `malformed JSON becomes an ERROR result, not a fake not_found`() {
        val result = ResponseParser.parse("This is not valid JSON at all", sampleContract)

        assertEquals(VerificationStatus.ERROR, result.status)
        assertEquals(Confidence.LOW, result.confidence)
        assertTrue(result.evidence.isEmpty())
        assertNotNull(result.error)
        assertEquals(sampleContract, result.contract)
    }

    @Test
    fun `empty response becomes an ERROR result`() {
        val result = ResponseParser.parse("", sampleContract)

        assertEquals(VerificationStatus.ERROR, result.status)
        assertEquals(Confidence.LOW, result.confidence)
        assertNotNull(result.error)
    }

    @Test
    fun `unknown status becomes an ERROR result naming the status`() {
        val result = ResponseParser.parse("""{"status": "kinda", "confidence": "high"}""", sampleContract)

        assertEquals(VerificationStatus.ERROR, result.status)
        assertTrue(result.error!!.contains("kinda"))
    }

    @Test
    fun `the model cannot claim the ERROR status itself`() {
        val result = ResponseParser.parse("""{"status": "error", "confidence": "high"}""", sampleContract)

        assertEquals(VerificationStatus.ERROR, result.status)
        assertTrue(result.error!!.contains("unknown status"))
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
    fun `unknown or missing confidence falls back to low`() {
        assertEquals(Confidence.LOW, ResponseParser.parse("""{"status": "partial", "confidence": "sure"}""", sampleContract).confidence)
        assertEquals(Confidence.LOW, ResponseParser.parse("""{"status": "partial"}""", sampleContract).confidence)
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

        assertTrue(result.evidence.isEmpty())
        assertNull(result.note)
    }
}
