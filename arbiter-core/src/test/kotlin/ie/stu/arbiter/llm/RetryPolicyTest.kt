package ie.stu.arbiter.llm

import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class RetryPolicyTest {

    @Test
    fun `default policy makes three attempts with exponential backoff`() {
        val policy = RetryPolicy.DEFAULT
        assertEquals(3, policy.maxAttempts)
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 8_000L), (1..5).map { policy.backoffMillis(it) })
        assertEquals(1, RetryPolicy.NONE.maxAttempts)
    }

    @Test
    fun `invalid policies are rejected`() {
        assertFailsWith<IllegalArgumentException> { RetryPolicy(maxAttempts = 0) }
        assertFailsWith<IllegalArgumentException> { RetryPolicy(initialBackoffMillis = -1) }
    }

    @Test
    fun `retry-after hints are read in seconds or milliseconds`() {
        assertEquals(1500L, LlmHttp.retryAfterMillis(headersOf("retry-after-ms", "1500")))
        assertEquals(7000L, LlmHttp.retryAfterMillis(headersOf("Retry-After", "7")))
        assertEquals(500L, LlmHttp.retryAfterMillis(headersOf("retry-after", "0.5")))
        assertNull(LlmHttp.retryAfterMillis(headersOf("Retry-After", "Wed, 21 Oct 2026 07:28:00 GMT")))
        assertNull(LlmHttp.retryAfterMillis(headersOf()))
    }

    @Test
    fun `error bodies are read in the Ollama and OpenAI-Anthropic shapes`() {
        assertEquals("model not found", ErrorDetail.parse("""{"error":"model not found"}""").message)
        val nested = ErrorDetail.parse("""{"error":{"message":"bad","type":"invalid_request_error","code":"c","param":"p"}}""")
        assertEquals(ErrorDetail("bad", "invalid_request_error", "c", "p"), nested)
        assertEquals("plain text", ErrorDetail.parse("plain text").message)
        assertEquals("no details", ErrorDetail.parse("").display())
    }
}
