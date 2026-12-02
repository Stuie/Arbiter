package ie.stu.arbiter.testing

import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.llm.LlmDescriptor
import ie.stu.arbiter.llm.LlmHealth
import ie.stu.arbiter.llm.LlmRequest
import ie.stu.arbiter.llm.LlmResponse
import kotlinx.coroutines.delay
import kotlin.time.Duration

/**
 * A scriptable in-memory [LlmClient] for tests. Never touches the network.
 *
 * Each [complete] call:
 * 1. records the request (see [requests]), before any delay, so cancelled calls are recorded too;
 * 2. waits [latency] (a suspending `delay`, so it is cancellable and virtual-time friendly under `runTest`);
 * 3. answers with the next scripted entry if the queue is non-empty (a response is returned, an exception is
 *    thrown), otherwise with [handler] if one is set, otherwise fails the test with an [AssertionError].
 *
 * ```kotlin
 * val llm = FakeLlmClient()
 *     .enqueueText("""{"status":"satisfied","confidence":"high"}""")
 *     .enqueueError(LlmConnectionException("down"))
 * // or answer by inspecting the request:
 * val echo = FakeLlmClient { request -> LlmResponse(text = request.user.take(10)) }
 * ```
 *
 * Thread-safe. Calling [complete] after [close] throws [IllegalStateException].
 *
 * @param descriptor what the client reports as backend/model (default backend `fake`, model `fake-model`).
 * @param handler answers requests once the scripted queue is empty; may throw.
 */
class FakeLlmClient(
    override val descriptor: LlmDescriptor = LlmDescriptor(backend = "fake", model = "fake-model", baseUrl = null),
    handler: (suspend (LlmRequest) -> LlmResponse)? = null,
) : LlmClient {

    private sealed interface Scripted {
        data class Reply(val response: LlmResponse) : Scripted
        data class Failure(val error: Throwable) : Scripted
    }

    private val lock = Any()
    private val queue = ArrayDeque<Scripted>()
    private val recorded = mutableListOf<LlmRequest>()

    /** Answers requests once the scripted queue is empty. */
    @Volatile
    var handler: (suspend (LlmRequest) -> LlmResponse)? = handler

    /** What [health] returns (default: reachable, model available, 128k context, reasoning supported). */
    @Volatile
    var health: LlmHealth = LlmHealth(
        reachable = true,
        modelAvailable = true,
        modelContextLength = 131_072,
        supportsReasoning = true,
    )

    /** Delay applied to every [complete] call. */
    @Volatile
    var latency: Duration = Duration.ZERO

    /** True once [close] has been called. */
    @Volatile
    var closed: Boolean = false
        private set

    /** Number of [health] calls so far. */
    @Volatile
    var healthChecks: Int = 0
        private set

    /** Every request received so far, in order (a snapshot). */
    val requests: List<LlmRequest> get() = synchronized(lock) { recorded.toList() }

    /** Number of [complete] calls so far. */
    val requestCount: Int get() = synchronized(lock) { recorded.size }

    /** The most recent request, or null. */
    val lastRequest: LlmRequest? get() = synchronized(lock) { recorded.lastOrNull() }

    /** Scripted entries not yet consumed. */
    val pendingResponses: Int get() = synchronized(lock) { queue.size }

    /** Queues [responses] to be returned in order. */
    fun enqueue(vararg responses: LlmResponse): FakeLlmClient = apply {
        synchronized(lock) { responses.forEach { queue.addLast(Scripted.Reply(it)) } }
    }

    /** Queues replies with the given [texts] (no token counts). */
    fun enqueueText(vararg texts: String): FakeLlmClient =
        enqueue(*texts.map { LlmResponse(text = it, finishReason = LlmResponse.FINISH_STOP) }.toTypedArray())

    /** Queues an exception to be thrown by the next unanswered call. */
    fun enqueueError(error: Throwable): FakeLlmClient = apply {
        synchronized(lock) { queue.addLast(Scripted.Failure(error)) }
    }

    /** Sets the [handler] used once the queue is empty. */
    fun respondWith(handler: suspend (LlmRequest) -> LlmResponse): FakeLlmClient = apply { this.handler = handler }

    /** Clears recorded requests and scripted entries (keeps [handler], [health] and [latency]). */
    fun reset(): FakeLlmClient = apply {
        synchronized(lock) {
            recorded.clear()
            queue.clear()
        }
    }

    override suspend fun complete(request: LlmRequest): LlmResponse {
        check(!closed) { "FakeLlmClient.complete called after close()" }
        val callNumber = synchronized(lock) {
            recorded += request
            recorded.size
        }
        if (latency > Duration.ZERO) delay(latency)
        return when (val next = synchronized(lock) { queue.removeFirstOrNull() }) {
            is Scripted.Reply -> next.response
            is Scripted.Failure -> throw next.error
            null -> handler?.invoke(request)
                ?: throw AssertionError("FakeLlmClient: no scripted response for request #$callNumber and no handler set")
        }
    }

    override suspend fun health(): LlmHealth {
        healthChecks++
        return health
    }

    override suspend fun close() {
        closed = true
    }
}
