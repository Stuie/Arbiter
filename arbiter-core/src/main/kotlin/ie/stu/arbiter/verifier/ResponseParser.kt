package ie.stu.arbiter.verifier

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Parses LLM responses into VerificationResult objects.
 */
object ResponseParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * Parse an LLM response into a VerificationResult.
     *
     * @param response The raw LLM response text
     * @param contract The contract being verified
     * @return A VerificationResult, with fallback values if parsing fails
     */
    fun parse(response: String, contract: Contract): VerificationResult {
        return try {
            val jsonStr = extractJson(response)
            val parsed = json.decodeFromString<LlmVerificationResponse>(jsonStr)

            VerificationResult(
                contract = contract,
                status = parseStatus(parsed.status),
                confidence = parseConfidence(parsed.confidence),
                evidence = parsed.evidence?.takeIf { it.isNotBlank() && it != "null" },
                note = parsed.note?.takeIf { it.isNotBlank() && it != "null" }
            )
        } catch (e: Exception) {
            // Fallback for malformed responses
            VerificationResult(
                contract = contract,
                status = VerificationStatus.NOT_FOUND,
                confidence = Confidence.LOW,
                evidence = null,
                note = "Failed to parse LLM response: ${e.message}"
            )
        }
    }

    /**
     * Extract JSON from a response that might be wrapped in markdown code blocks.
     */
    private fun extractJson(response: String): String {
        val trimmed = response.trim()

        // Handle markdown code blocks
        val codeBlockPattern = """```(?:json)?\s*([\s\S]*?)\s*```""".toRegex()
        val match = codeBlockPattern.find(trimmed)
        if (match != null) {
            return match.groupValues[1].trim()
        }

        // Try to find JSON object directly
        val jsonObjectPattern = """\{[\s\S]*\}""".toRegex()
        val jsonMatch = jsonObjectPattern.find(trimmed)
        if (jsonMatch != null) {
            return jsonMatch.value
        }

        return trimmed
    }

    private fun parseStatus(status: String): VerificationStatus {
        return try {
            VerificationStatus.valueOf(status.uppercase().trim())
        } catch (e: Exception) {
            VerificationStatus.NOT_FOUND
        }
    }

    private fun parseConfidence(confidence: String): Confidence {
        return try {
            Confidence.valueOf(confidence.uppercase().trim())
        } catch (e: Exception) {
            Confidence.LOW
        }
    }

    @Serializable
    private data class LlmVerificationResponse(
        val status: String,
        val confidence: String,
        val evidence: String? = null,
        val note: String? = null
    )
}
