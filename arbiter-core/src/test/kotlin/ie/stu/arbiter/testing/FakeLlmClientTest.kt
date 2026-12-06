package ie.stu.arbiter.testing

import ie.stu.arbiter.LlmConnectionException
import ie.stu.arbiter.llm.LlmHealth
import ie.stu.arbiter.llm.LlmRequest
import ie.stu.arbiter.llm.LlmResponse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class FakeLlmClientTest {

    @Test
    fun `answers from the queue in order, then from the handler`() = runTest {
        val llm = FakeLlmClient()
            .enqueueText("one")
            .enqueue(LlmResponse("two", promptTokens = 5))
            .respondWith { LlmResponse("echo: ${it.user}") }

        assertEquals("one", llm.complete(LlmRequest(null, "a")).text)
        assertEquals(5, llm.complete(LlmRequest(null, "b")).promptTokens)
        assertEquals("echo: c", llm.complete(LlmRequest(null, "c")).text)
        assertEquals(listOf("a", "b", "c"), llm.requests.map { it.user })
        assertEquals("c", llm.lastRequest!!.user)
        assertEquals(0, llm.pendingResponses)
    }

    @Test
    fun `throws scripted errors and fails loudly when unscripted`() = runTest {
        val llm = FakeLlmClient().enqueueError(LlmConnectionException("down"))

        assertFailsWith<LlmConnectionException> { llm.complete(LlmRequest(null, "a")) }
        assertFailsWith<AssertionError> { llm.complete(LlmRequest(null, "b")) }
        assertEquals(2, llm.requestCount)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `latency uses virtual time and records the request first`() = runTest {
        val llm = FakeLlmClient().enqueueText("slow")
        llm.latency = 30.seconds

        val call = async { llm.complete(LlmRequest(null, "a")) }
        advanceTimeBy(1.seconds)
        assertEquals(1, llm.requestCount)
        assertFalse(call.isCompleted)
        assertEquals("slow", call.await().text)
    }

    @Test
    fun `health is configurable and close is recorded`() = runTest {
        val llm = FakeLlmClient()
        assertTrue(llm.health().isReady)
        llm.health = LlmHealth(reachable = false, modelAvailable = false, message = "down")
        assertFalse(llm.health().reachable)
        assertEquals(2, llm.healthChecks)

        llm.close()
        assertTrue(llm.closed)
        assertFailsWith<IllegalStateException> { llm.complete(LlmRequest(null, "a")) }
    }

    @Test
    fun `reset clears requests and queue`() = runTest {
        val llm = FakeLlmClient().enqueueText("x")
        llm.reset()
        assertEquals(0, llm.pendingResponses)
        assertEquals(0, llm.requestCount)
    }

    @Test
    fun `test contracts infer categories from paths`() {
        assertEquals(ie.stu.arbiter.model.ContractCategory.MUST_NOT, TestContracts.contract("must_not[0]").category)
        assertEquals(ie.stu.arbiter.model.ContractCategory.STATE_AFTER, TestContracts.contract("state_after.renick.location").category)
        assertEquals(ie.stu.arbiter.model.ContractCategory.MUST_OCCUR, TestContracts.contract("beat").category)
        assertEquals(ie.stu.arbiter.model.ContractCategory.entries.size, TestContracts.oneOfEach().contracts.size)
    }
}
