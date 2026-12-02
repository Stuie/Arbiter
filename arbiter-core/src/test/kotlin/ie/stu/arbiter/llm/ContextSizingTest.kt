package ie.stu.arbiter.llm

import ie.stu.arbiter.ContextWindowExceededException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ContextSizingTest {

    private fun plan(prompt: Int, output: Int = 8192, explicit: Int? = null, max: Int? = 131072, highWater: Int = 0) =
        ContextSizing.plan(prompt, output, explicit, max, highWater, "test-model")

    @Test
    fun `small requests get the 8192 floor`() {
        assertEquals(8192, plan(prompt = 100, output = 1000))
    }

    @Test
    fun `auto windows round prompt plus output up to a multiple of 1024`() {
        assertEquals(10240, plan(prompt = 1500, output = 8192)) // 9692 -> 10240
        assertEquals(9216, plan(prompt = 1024, output = 8192)) // exactly 9216
        assertEquals(9216, plan(prompt = 1, output = 9215))
    }

    @Test
    fun `auto windows are capped at the model's context length`() {
        assertEquals(131072, plan(prompt = 122_000, output = 8192)) // 130192 -> 131072
        assertEquals(4096, plan(prompt = 100, output = 1000, max = 4096)) // floor capped too
    }

    @Test
    fun `a request larger than the model's context is refused`() {
        val e = assertFailsWith<ContextWindowExceededException> { plan(prompt = 125_000, output = 8192) }
        assertEquals(133_192, e.requiredTokens)
        assertEquals(131_072, e.availableTokens)
        assertTrue(e.message!!.contains("test-model"))
    }

    @Test
    fun `an unknown model limit means no cap`() {
        assertEquals(1_000_448, plan(prompt = 1_000_000, output = 100, max = null))
    }

    @Test
    fun `explicit windows are used as given, capped at the model, and refused when too small`() {
        assertEquals(12345, plan(prompt = 100, output = 100, explicit = 12345))
        assertEquals(131072, plan(prompt = 100, output = 100, explicit = 200_000))
        val e = assertFailsWith<ContextWindowExceededException> { plan(prompt = 9000, output = 8192, explicit = 16384) }
        assertEquals(17192, e.requiredTokens)
        assertEquals(16384, e.availableTokens)
        assertTrue(e.message!!.contains("llm.context_tokens"))
    }

    @Test
    fun `the high-water mark keeps the window from shrinking but never past the cap`() {
        assertEquals(32768, plan(prompt = 100, output = 1000, highWater = 32768))
        assertEquals(40960, plan(prompt = 32000, output = 8192, highWater = 32768))
        assertEquals(16384, plan(prompt = 100, output = 1000, highWater = 32768, max = 16384))
    }

    @Test
    fun `explicit windows ignore the high-water mark`() {
        assertEquals(8192, plan(prompt = 100, output = 1000, explicit = 8192, highWater = 32768))
    }

    @Test
    fun `huge numbers do not overflow`() {
        assertFailsWith<ContextWindowExceededException> { plan(prompt = Int.MAX_VALUE, output = Int.MAX_VALUE) }
        assertEquals(Int.MAX_VALUE, plan(prompt = Int.MAX_VALUE - 10, output = 5, max = null))
    }
}
