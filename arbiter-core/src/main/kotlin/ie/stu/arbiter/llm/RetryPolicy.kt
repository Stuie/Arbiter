package ie.stu.arbiter.llm

/**
 * How an [LlmClient] retries transient failures: connection errors, HTTP 5xx and HTTP 429 (decision 0406).
 *
 * A request is tried at most [maxAttempts] times. Between attempts the client waits for the server's
 * `Retry-After` (or `retry-after-ms`) hint when it gives one, up to [maxRetryAfterMillis]; otherwise it backs off
 * exponentially from [initialBackoffMillis], doubling each time, capped at [maxBackoffMillis]. A server hint
 * longer than [maxRetryAfterMillis] (for example a spend cap that resets in an hour) is not waited for: the
 * failure is reported at once.
 *
 * A whole-request timeout (`llm.timeout_seconds`) is never retried: the server was busy with the request, and
 * sending it again would repeat the work and multiply the wait.
 *
 * @property maxAttempts total attempts including the first; at least 1.
 * @property initialBackoffMillis wait after the first failed attempt.
 * @property maxBackoffMillis upper bound for the exponential backoff.
 * @property maxRetryAfterMillis longest server-requested wait the client honours.
 */
data class RetryPolicy(
    val maxAttempts: Int = 3,
    val initialBackoffMillis: Long = 1_000,
    val maxBackoffMillis: Long = 8_000,
    val maxRetryAfterMillis: Long = 60_000,
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be at least 1" }
        require(initialBackoffMillis >= 0 && maxBackoffMillis >= 0 && maxRetryAfterMillis >= 0) {
            "backoff and retry-after limits must not be negative"
        }
    }

    /** Backoff before attempt `failedAttempts + 1`, when the server gave no hint. */
    fun backoffMillis(failedAttempts: Int): Long {
        val shift = (failedAttempts - 1).coerceIn(0, 30)
        return (initialBackoffMillis shl shift).coerceAtMost(maxBackoffMillis).coerceAtLeast(0)
    }

    companion object {
        /** Three attempts with 1 s and 2 s backoff (plan §4 LLM: "at most 3 attempts"). */
        val DEFAULT: RetryPolicy = RetryPolicy()

        /** A single attempt; used by `health()` so a down server is reported at once. */
        val NONE: RetryPolicy = RetryPolicy(maxAttempts = 1)
    }
}
