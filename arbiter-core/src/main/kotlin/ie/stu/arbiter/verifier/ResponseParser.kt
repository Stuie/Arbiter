package ie.stu.arbiter.verifier

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A usable answer for one contract, before Arbiter's evidence check.
 *
 * @property status the status the verdict maps to (MUST_NOT polarity already applied).
 * @property confidence the model's confidence ([Confidence.LOW] when missing or unknown).
 * @property quotes up to [PromptBuilder.MAX_QUOTES] non-blank quotes, as written, in order.
 * @property note the model's note, or null when blank.
 */
data class ParsedAnswer(
    val status: VerificationStatus,
    val confidence: Confidence,
    val quotes: List<String>,
    val note: String?,
) {
    /** The result for [contract], with unverified evidence (the [EvidenceVerifier] locates it). */
    fun toResult(contract: Contract, durationMs: Long?): VerificationResult = VerificationResult(
        contract = contract,
        status = status,
        confidence = confidence,
        evidence = quotes.map(Evidence::unverified),
        note = note,
        durationMs = durationMs,
    )
}

/** What a reply said about one contract. */
sealed interface ItemOutcome {
    /** A valid answer. */
    data class Answered(val answer: ParsedAnswer) : ItemOutcome

    /** No usable answer, because of [reason] (author-facing). */
    data class Unusable(val reason: String) : ItemOutcome
}

/**
 * A parsed batch reply.
 *
 * @property outcomes the outcome for each prompt id the reply answered.
 * @property replyError why the reply as a whole was unusable, or null when it parsed.
 */
data class BatchReply(val outcomes: Map<String, ItemOutcome>, val replyError: String?) {
    /** The outcome for prompt id [id]; an [ItemOutcome.Unusable] when the reply did not answer it. */
    fun outcomeFor(id: String): ItemOutcome =
        outcomes[id] ?: ItemOutcome.Unusable(replyError ?: "The model's reply did not include this contract.")

    companion object {
        /** A reply that could not be used at all. */
        fun unusable(reason: String): BatchReply = BatchReply(emptyMap(), reason)
    }
}

/**
 * Parses replies to prompt v2 (decision 0501).
 *
 * The expected shape is `{"results": [{"id", "quotes", "verdict", "confidence", "note"}]}` ([PromptBuilder.responseSchema]),
 * but backends without structured output may wrap it in a code fence or prose, return a bare array, or (for a
 * single contract) a bare result object; all of these are accepted. Results are matched to contracts by prompt id
 * (case-insensitive), or by contract path if the model echoed the name instead. The first result for an id wins.
 *
 * Nothing is guessed: a reply that is not JSON, a result with no verdict, or a verdict that is not valid for the
 * contract's category (for example `satisfied` for a MUST_NOT contract) is reported as unusable, which the verifier
 * retries or turns into an ERROR result (finding F10). It never becomes NOT_FOUND.
 */
object ResponseParser {

    private val json = Json { isLenient = true }

    /** Parses [reply] to a prompt that contained [items]. */
    fun parse(reply: String, items: List<PromptItem>): BatchReply {
        val root = parseJson(reply)
            ?: return BatchReply.unusable("The model's reply was not valid JSON.")
        val results: List<JsonElement> = when {
            root is JsonArray -> root
            root is JsonObject && root["results"] is JsonArray -> root["results"] as JsonArray
            root is JsonObject && ("verdict" in root || "status" in root) -> listOf(root)
            else -> return BatchReply.unusable("The model's reply had no \"results\" list.")
        }

        val byId = items.associateBy { it.id.lowercase() }
        val byPath = items.associateBy { it.contract.path.value }
        val outcomes = LinkedHashMap<String, ItemOutcome>()
        for (element in results) {
            val obj = element as? JsonObject ?: continue
            val rawId = obj.string("id")?.trim()
            val item = rawId?.let { byId[it.lowercase()] ?: byPath[it] }
                ?: items.singleOrNull()?.takeIf { results.size == 1 }
                ?: continue
            if (item.id !in outcomes) outcomes[item.id] = parseItem(obj, item.contract)
        }
        return BatchReply(outcomes, replyError = null)
    }

    private fun parseItem(obj: JsonObject, contract: Contract): ItemOutcome {
        val answer = obj.string("verdict") ?: obj.string("status")
            ?: return ItemOutcome.Unusable("The model's answer had no verdict.")
        val verdict = Verdict.parse(answer, contract.category)
            ?: return ItemOutcome.Unusable(
                "The model answered '$answer', which is not a valid answer for a ${contract.category.key} contract."
            )
        val confidence = obj.string("confidence")?.trim()?.uppercase()
            ?.let { c -> Confidence.entries.firstOrNull { it.name == c } }
            ?: Confidence.LOW
        val note = obj.string("note")?.trim()?.takeUnless { it.isEmpty() || it.lowercase() in EMPTY_NOTES }
        return ItemOutcome.Answered(ParsedAnswer(verdict.status, confidence, quotes(obj), note))
    }

    /** `quotes` (array or string), falling back to `evidence`; trimmed, blanks and duplicates dropped, at most 3. */
    private fun quotes(obj: JsonObject): List<String> {
        val raw = obj["quotes"]?.takeUnless { it is JsonNull } ?: obj["evidence"] ?: return emptyList()
        val values = when (raw) {
            is JsonArray -> raw.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            is JsonPrimitive -> listOfNotNull(raw.takeIf { it.isString }?.content)
            else -> emptyList()
        }
        return values.map { it.trim() }
            .filter { it.isNotEmpty() && it.lowercase() !in EMPTY_NOTES }
            .distinct()
            .take(PromptBuilder.MAX_QUOTES)
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** The JSON value in [reply], tolerating code fences and surrounding prose; null when there is none. */
    internal fun parseJson(reply: String): JsonElement? {
        val trimmed = reply.trim()
        val candidates = buildList {
            add(trimmed)
            CODE_FENCE.find(trimmed)?.let { add(it.groupValues[1].trim()) }
            val start = trimmed.indexOfFirst { it == '{' || it == '[' }
            val end = trimmed.indexOfLast { it == '}' || it == ']' }
            if (start >= 0 && end > start) add(trimmed.substring(start, end + 1))
        }
        for (candidate in candidates.distinct()) {
            if (candidate.isEmpty()) continue
            val element = try {
                json.parseToJsonElement(candidate)
            } catch (e: SerializationException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            }
            if (element is JsonObject || element is JsonArray) return element
        }
        return null
    }

    private val CODE_FENCE = Regex("```(?:json)?\\s*([\\s\\S]*?)\\s*```")
    private val EMPTY_NOTES = setOf("null", "none", "n/a")
}
