package ie.stu.arbiter.build

import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Self-test for the live-LLM test gate (plan §2.10). Never talks to a model.
 */
class LiveLlmGateTest {

    @Test
    fun `build passes the live-LLM flag through as a system property`() {
        val value = System.getProperty("arbiter.liveLlm")
        assertTrue(value == "true" || value == "false", "arbiter.liveLlm should be 'true' or 'false' but was '$value'")
    }

    @Test
    @EnabledIfSystemProperty(named = "arbiter.liveLlm", matches = "true")
    fun `gated tests run only when the gate is open`() {
        assertEquals("true", System.getProperty("arbiter.liveLlm"))
    }
}
