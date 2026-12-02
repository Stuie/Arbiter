package ie.stu.arbiter.verifier

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Phase 1 stand-in: parses replies to the v1 prompt (replaced by VER's structured-output parser).
 *
 * Changed from v1: a reply that cannot be parsed, or names an unknown status, becomes an
 * [VerificationStatus.ERROR] result instead of a fake NOT_FOUND (finding F10). Evidence quotes are returned
 * unverified; the verifier locates them.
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
     * @return the parsed result, or an ERROR result explaining why the reply was unusable
     */
    fun parse(response: String, contract: Contract): VerificationResult {
        val parsed = try {
            json.decodeFromString<LlmVerificationResponse>(extractJson(response))
        } catch (e: Exception) {
            return VerificationResult.error(contract, "Could not parse the model's reply: ${e.message?.lineSequence()?.first()}")
        }
        val status = parseStatus(parsed.status)
            ?: return VerificationResult.error(contract, "The model's reply has an unknown status '${parsed.status}'")
        return VerificationResult(
            contract = contract,
            status = status,
            confidence = parseConfidence(parsed.confidence),
            evidence = listOfNotNull(parsed.evidence?.takeIf { it.isNotBlank() && it != "null" }?.let(Evidence::unverified)),
            note = parsed.note?.takeIf { it.isNotBlank() && it != "null" },
        )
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

    private fun parseStatus(status: String): VerificationStatus? {
        val parsed = VerificationStatus.entries.firstOrNull { it.name == status.uppercase().trim() }
        return parsed?.takeIf { it != VerificationStatus.ERROR }
    }

    private fun parseConfidence(confidence: String): Confidence =
        Confidence.entries.firstOrNull { it.name == confidence.uppercase().trim() } ?: Confidence.LOW

    @Serializable
    private data class LlmVerificationResponse(
        val status: String,
        val confidence: String = "low",
        val evidence: String? = null,
        val note: String? = null,
    )
}
