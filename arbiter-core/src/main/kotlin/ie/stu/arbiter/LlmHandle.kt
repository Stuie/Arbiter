package ie.stu.arbiter

import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.verifier.ChapterVerifier

/**
 * The facade's LLM client and the verifier built on it, created on first use (decision 0804).
 *
 * Creating a client does no network I/O but can fail (a missing API-key variable, an invalid base URL), and most
 * facade operations (`chapters`, `contracts`, `lint`, `doctor`'s other checks) need no model at all. A failed
 * creation is not remembered, so the next use tries again and fails the same way.
 */
internal class LlmHandle private constructor(
    private var created: Pair<LlmClient, ChapterVerifier>?,
    private val create: (() -> Pair<LlmClient, ChapterVerifier>)?,
) {
    private var closed = false

    /** The client, created now if needed. */
    @Synchronized
    fun client(): LlmClient = get().first

    /** The verifier, created now if needed. */
    @Synchronized
    fun verifier(): ChapterVerifier = get().second

    /** Marks the handle closed and returns the client to close, if one was created. */
    @Synchronized
    fun close(): LlmClient? {
        closed = true
        return created?.first
    }

    private fun get(): Pair<LlmClient, ChapterVerifier> {
        check(!closed) { "This Arbiter has been closed" }
        return created ?: requireNotNull(create).invoke().also { created = it }
    }

    companion object {
        /** A handle over an existing [client] and [verifier]. */
        fun of(client: LlmClient, verifier: ChapterVerifier): LlmHandle = LlmHandle(client to verifier, null)

        /** A handle that calls [create] on first use. */
        fun lazy(create: () -> Pair<LlmClient, ChapterVerifier>): LlmHandle = LlmHandle(null, create)
    }
}
