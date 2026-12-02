package ie.stu.arbiter.verifier

import ie.stu.arbiter.llm.LlmRequest
import ie.stu.arbiter.llm.LlmResponse
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Builds prompt-v2 replies for verifier tests and reads back what a request asked. */
internal object Replies {

    /** One answer, independent of the prompt id it will be given. */
    data class Answer(
        val verdict: String,
        val quotes: List<String> = emptyList(),
        val confidence: String = "high",
        val note: String = "",
    )

    fun answer(verdict: String, vararg quotes: String, confidence: String = "high", note: String = "") =
        Answer(verdict, quotes.toList(), confidence, note)

    /** One result object for prompt id [id]. */
    fun item(id: String, answer: Answer): JsonObject = buildJsonObject {
        put("id", id)
        putJsonArray("quotes") { answer.quotes.forEach { add(JsonPrimitive(it)) } }
        put("verdict", answer.verdict)
        put("confidence", answer.confidence)
        put("note", answer.note)
    }

    fun item(id: String, verdict: String, vararg quotes: String, confidence: String = "high", note: String = ""): JsonObject =
        item(id, Answer(verdict, quotes.toList(), confidence, note))

    /** `{"results": [items]}` as text. */
    fun results(vararg items: JsonObject): String = buildJsonObject { put("results", JsonArray(items.toList())) }.toString()

    private val CONTRACT = Regex("<contract id=\"(c\\d+)\" name=\"([^\"]*)\"")

    /** The (prompt id, contract path) pairs in [request], in prompt order. */
    fun contractsIn(request: LlmRequest): List<Pair<String, String>> =
        CONTRACT.findAll(request.user).map { it.groupValues[1] to unescape(it.groupValues[2]) }.toList()

    /** The contract paths [request] asked about. */
    fun pathsIn(request: LlmRequest): List<String> = contractsIn(request).map { it.second }

    /** The ids the request's response schema allows. */
    fun schemaIds(request: LlmRequest): List<String> =
        request.responseSchema!!["properties"]!!.jsonObject["results"]!!.jsonObject["items"]!!.jsonObject["properties"]!!
            .jsonObject["id"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content }

    /** The verdicts the request's response schema allows. */
    fun schemaVerdicts(request: LlmRequest): List<String> =
        request.responseSchema!!["properties"]!!.jsonObject["results"]!!.jsonObject["items"]!!.jsonObject["properties"]!!
            .jsonObject["verdict"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content }

    /**
     * A FakeLlmClient handler that answers every contract in a request with [answers] (by contract path); contracts
     * for which it returns null are left out of the reply.
     */
    fun answering(answers: (path: String) -> Answer?): suspend (LlmRequest) -> LlmResponse = { request ->
        val items = contractsIn(request).mapNotNull { (id, path) -> answers(path)?.let { item(id, it) } }
        LlmResponse(text = results(*items.toTypedArray()), finishReason = LlmResponse.FINISH_STOP)
    }

    private fun unescape(value: String) =
        value.replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
}
