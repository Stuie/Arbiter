package ie.stu.arbiter.llm

import ie.stu.arbiter.testing.TestChapters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TokenEstimatorTest {

    private val estimator = ConservativeTokenEstimator

    /**
     * Texts whose real gpt-oss:20b token counts were measured on Ollama 0.35.1 (decision 0404): prompt_eval_count
     * minus the 67-token template overhead.
     */
    private val measured = mapOf(
        ("Le vieux capitaine regardait la mer depuis la fenêtre de l’auberge. « Il viendra demain, » dit-elle, " +
            "sans lever les yeux de son livre de comptes. Les mouettes tournaient au-dessus du port, et l’odeur du sel " +
            "montait jusqu’aux toits d’ardoise. ").repeat(8) to 537,
        ("老船长从客栈的窗户望着大海。“他明天会来的，”她说，头也没抬。海鸥在港口上空盘旋，咸咸的气味一直飘到石板屋顶。").repeat(8) to 456,
        "Ledger 1847-03-12: 3,417 crowns; 0x7f3a9c; ref #A9-22/b; total=98231.55 (+4.5%) [x] {y} <z> ~~ ** __ ".repeat(12) to 673,
        "The bard sang 🎶 and the crowd cheered 🎉🍻 while Renick frowned 😒. ".repeat(10) to 211,
    )

    @Test
    fun `estimates stay at least 20 percent above measured gpt-oss counts`() {
        for ((text, actual) in measured) {
            val estimate = estimator.estimateText(text)
            assertTrue(estimate >= actual * 1.2, "estimate $estimate for ${text.take(20)}… should be >= 1.2 x $actual")
        }
    }

    @Test
    fun `english prose is over-estimated but not wildly`() {
        // Measured ratio for synthetic English prose was 4.65 characters per token.
        val text = TestChapters.SAMPLE_TEXT.repeat(50)
        val estimate = estimator.estimateText(text)
        val realisticCount = text.length / 4.65
        assertTrue(estimate > realisticCount * 1.2, "estimate $estimate vs about $realisticCount")
        assertTrue(estimate < realisticCount * 2.5, "estimate $estimate vs about $realisticCount")
    }

    @Test
    fun `character classes are costed as documented`() {
        assertEquals(0, estimator.estimateText(""))
        assertEquals(2, estimator.estimateText("word")) // 1 x 1.1, rounded up
        assertEquals(3, estimator.estimateText("words")) // ceil(5/4) = 2 -> 2.2 -> 3
        assertEquals(2, estimator.estimateText("123")) // 1 digit group
        assertEquals(3, estimator.estimateText("1234")) // 2 groups
        assertEquals(3, estimator.estimateText("a b")) // single spaces are free: 2 tokens -> 2.2 -> 3
        assertEquals(4, estimator.estimateText("a\n\nb")) // a line break costs a token: 3 -> 3.3 -> 4
        assertEquals(2, estimator.estimateText("—")) // a dash is one token
        assertEquals(4, estimator.estimateText("😀")) // one emoji (a surrogate pair) is 3 tokens, counted once
        assertEquals(3, estimator.estimateText("海鸥")) // 2 x 1.25 = 2.5 -> 2.75 -> 3
        assertEquals(4, estimator.estimateText("привет")) // one Cyrillic run: ceil(6/2) = 3 -> 3.3 -> 4
        assertEquals(3, estimator.estimateText("fenêtre")) // accented Latin letters stay in the word run: ceil(7/4) = 2 -> 2.2 -> 3
    }

    @Test
    fun `prompt estimates add template and per-message overhead`() {
        val user = "Chapter text goes here."
        val withoutSystem = estimator.estimatePrompt(LlmRequest(system = null, user = user))
        assertEquals(ConservativeTokenEstimator.TEMPLATE_OVERHEAD + ConservativeTokenEstimator.MESSAGE_OVERHEAD + estimator.estimateText(user), withoutSystem)
        val withSystem = estimator.estimatePrompt(LlmRequest(system = "Be strict.", user = user))
        assertEquals(withoutSystem + ConservativeTokenEstimator.MESSAGE_OVERHEAD + estimator.estimateText("Be strict."), withSystem)
    }

    @Test
    fun `estimates grow with the text`() {
        val short = estimator.estimateText(TestChapters.SAMPLE_TEXT)
        val long = estimator.estimateText(TestChapters.SAMPLE_TEXT.repeat(3))
        assertTrue(long > short * 2)
    }
}
