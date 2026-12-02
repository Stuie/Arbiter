package ie.stu.arbiter.llm

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.util.Collections

/** A scripted HTTP server for LLM client tests: routes by path suffix and records every request. */
internal class MockHttp {
    private val recorded = Collections.synchronizedList(mutableListOf<HttpRequestData>())
    private val routes = mutableListOf<Pair<String, suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData>>()

    /** Requests received so far, in order. */
    val requests: List<HttpRequestData> get() = synchronized(recorded) { recorded.toList() }

    /** Requests whose path ends with [suffix]. */
    fun requestsTo(suffix: String): List<HttpRequestData> = requests.filter { it.url.encodedPath.endsWith(suffix) }

    /** Answers requests whose path ends with [suffix] with [handler] (later routes win). */
    fun on(suffix: String, handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): MockHttp {
        routes.add(0, suffix to handler)
        return this
    }

    /** Answers requests to [suffix] from [replies] in order; the last reply repeats. */
    fun sequence(suffix: String, vararg replies: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): MockHttp {
        var index = 0
        return on(suffix) { request ->
            val reply = replies[minOf(index, replies.size - 1)]
            index++
            reply(request)
        }
    }

    val engine: MockEngine = MockEngine { request ->
        recorded += request
        val handler = routes.firstOrNull { (suffix, _) -> request.url.encodedPath.endsWith(suffix) }?.second
            ?: error("No mock route for ${request.method.value} ${request.url}")
        handler(request)
    }
}

internal fun MockRequestHandleScope.json(
    body: String,
    status: HttpStatusCode = HttpStatusCode.OK,
    extraHeaders: Map<String, String> = emptyMap(),
): HttpResponseData = respond(
    body,
    status,
    headers {
        append(HttpHeaders.ContentType, "application/json")
        extraHeaders.forEach { (name, value) -> append(name, value) }
    },
)

internal fun HttpRequestData.bodyText(): String = (body as TextContent).text

internal fun HttpRequestData.bodyJson(): JsonObject = Json.parseToJsonElement(bodyText()).jsonObject

internal fun HttpRequestData.header(name: String): String? = headers[name]
