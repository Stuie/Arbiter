package ie.stu.arbiter.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * What the Ollama client needs from `POST /api/show` (Ollama 0.35.1 shape, decision 0400).
 *
 * @property contextLength the model's maximum context (`model_info["<architecture>.context_length"]`), or null.
 * @property capabilities e.g. `completion`, `tools`, `thinking`; null when the server did not report them.
 * @property thinkLevels the string levels `think` accepts (gpt-oss: `low`, `medium`, `high`), from
 *   `thinking.values`; empty when the model only takes booleans, null when the server did not say.
 */
internal data class OllamaModelInfo(
    val contextLength: Int?,
    val capabilities: Set<String>?,
    val thinkLevels: List<String>?,
) {
    /** True / false when the capabilities are known; null otherwise. */
    val supportsThinking: Boolean? get() = capabilities?.contains(CAPABILITY_THINKING)

    /** False only when the capabilities are known and lack text completion (an embedding-only model). */
    val canComplete: Boolean get() = capabilities?.contains(CAPABILITY_COMPLETION) ?: true

    companion object {
        const val CAPABILITY_THINKING: String = "thinking"
        const val CAPABILITY_COMPLETION: String = "completion"

        /** Parses an `/api/show` body; unknown or missing fields become null. */
        fun parse(show: JsonObject): OllamaModelInfo {
            val capabilities = (show["capabilities"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase() }
                ?.toSet()
            val thinkLevels = (show["thinking"] as? JsonObject)?.let { thinking ->
                (thinking["values"] as? JsonArray)?.mapNotNull { value ->
                    val primitive = value as? JsonPrimitive ?: return@mapNotNull null
                    if (!primitive.isString || primitive.booleanOrNull != null) null else primitive.content.lowercase()
                }
            }
            return OllamaModelInfo(contextLength(show["model_info"] as? JsonObject), capabilities, thinkLevels)
        }

        private fun contextLength(modelInfo: JsonObject?): Int? {
            if (modelInfo == null) return null
            val architecture = (modelInfo["general.architecture"] as? JsonPrimitive)?.contentOrNull
            val direct = architecture?.let { modelInfo["$it.context_length"] as? JsonPrimitive }
            val primitive = direct ?: modelInfo.entries
                .firstOrNull { (key, _) -> key.endsWith(".context_length") && !key.contains("original") }
                ?.value as? JsonPrimitive
            val value = primitive?.intOrNull ?: primitive?.longOrNull?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
            return value?.takeIf { it > 0 }
        }
    }
}
