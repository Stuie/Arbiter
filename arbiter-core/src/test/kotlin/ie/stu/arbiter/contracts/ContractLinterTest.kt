package ie.stu.arbiter.contracts

import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractFormat
import ie.stu.arbiter.model.ContractOrigin
import ie.stu.arbiter.testing.TestContracts.contract
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContractLinterTest {

    private val linter = ContractLinter()

    private fun lint(vararg contracts: ie.stu.arbiter.model.Contract) = linter.lint(contracts.toList())

    @Test
    fun `clean contracts give no warnings`() {
        assertTrue(
            lint(
                contract("must_occur[0]", "Renick finds the forged letter"),
                contract("must_not[0]", "No exposition dump about the war"),
                contract("must_not[1]", "Exposition dump about the war's causes"),
            ).isEmpty()
        )
    }

    @Test
    fun `duplicate paths are an ERROR`() {
        val warnings = lint(
            contract("must_occur[0]", "Renick finds the letter", origin = ContractOrigin(ContractFormat.YAML, "a.yaml", 2)),
            contract("must_occur[0]", "Mara leaves the tavern", origin = ContractOrigin(ContractFormat.YAML, "b.yaml", 3)),
        )

        val error = warnings.single()
        assertEquals(Severity.ERROR, error.severity)
        assertEquals("b.yaml", error.file)
        assertEquals(3, error.line)
        assertTrue("a.yaml:2" in error.message)
    }

    @Test
    fun `empty descriptions warn`() {
        val warning = lint(contract("must_occur[0]", "   ")).single()
        assertEquals(Severity.WARNING, warning.severity)
        assertTrue(warning.message.startsWith("must_occur[0]: empty description"))
    }

    @Test
    fun `duplicate descriptions warn, ignoring case, spacing and end punctuation`() {
        val warnings = lint(
            contract("must_occur[0]", "Renick finds the letter"),
            contract("must_occur[1]", "renick  finds the LETTER."),
            contract("state_after[0]", "Renick finds the letter!"),
        )

        assertEquals(2, warnings.size)
        assertTrue(warnings.all { it.severity == Severity.WARNING && "same requirement as must_occur[0]" in it.message })
        assertTrue(warnings[0].message.startsWith("must_occur[1]:"))
    }

    @Test
    fun `very short and very long descriptions are INFO, except outline`() {
        val long = (1..61).joinToString(" ") { "word$it" }
        val warnings = lint(
            contract("must_establish[0]", "Renick's name"),
            contract("must_establish[1]", long),
            contract("outline.chapter", "Arrival"),
            contract("outline.sec-1", (1..70).joinToString(" ") { "card$it" }),
            contract("must_occur[0]", "Exactly three words"),
            contract("must_occur[1]", (1..60).joinToString(" ") { "w$it" }),
        )

        assertEquals(listOf("must_establish[0]", "must_establish[1]"), warnings.map { it.message.substringBefore(':') })
        assertTrue(warnings.all { it.severity == Severity.INFO })
        assertTrue("very short (2 words)" in warnings[0].message)
        assertTrue("very long (61 words)" in warnings[1].message)
    }

    @Test
    fun `thresholds are configurable`() {
        assertTrue(ContractLinter(minWords = 1).lint(listOf(contract("must_occur[0]", "Arrival"))).isEmpty())
        assertFailsWith<IllegalArgumentException> { ContractLinter(minWords = 5, maxWords = 4) }
    }

    @Test
    fun `must_not phrased as a goal warns`() {
        val goals = listOf(
            "Keep the pacing tight throughout",
            "Show, don't tell the backstory",
            "The reader should feel the cold",
            "Renick needs to stay calm here",
            "Always end scenes on a question",
        )
        val fine = listOf(
            "No exposition dump about the war",
            "Avoid head-hopping between characters",
            "Don’t name the villain yet",
            "Never mention the war directly",
            "Exposition dump about the war",
            "Reveal the killer's identity early",
            "Make no mention of the war",
            "The reader must not learn the name",
            "Info dumps that stall the scene",
        )
        for (text in goals) {
            assertTrue(ContractLinter.readsAsGoal(text), text)
            val warning = lint(contract("must_not[0]", text, ContractCategory.MUST_NOT)).single()
            assertEquals(Severity.WARNING, warning.severity)
            assertTrue("must NOT appear" in warning.message)
        }
        for (text in fine) assertFalse(ContractLinter.readsAsGoal(text), text)
        assertTrue(lint(contract("must_achieve[0]", "Keep the pacing tight throughout", ContractCategory.MUST_ACHIEVE)).isEmpty())
    }

    @Test
    fun `warnings carry the contract's file and line`() {
        val warning = lint(
            contract("must_occur[0]", "Short", origin = ContractOrigin(ContractFormat.MARKDOWN, "c.md", 7)),
        ).single()

        assertEquals("c.md", warning.file)
        assertEquals(7, warning.line)
        assertEquals("c.md:7: info: must_occur[0]: very short (1 word); a fuller description helps the model judge it", warning.render())
    }

    @Test
    fun `counts words with inner apostrophes and hyphens as one`() {
        assertEquals(4, ContractLinter.countWords("Renick’s well-known don't-care attitude"))
    }

    @Test
    fun `a description that mentions another chapter without see gets a note`() {
        val mentions = ie.stu.arbiter.model.Contract(
            ie.stu.arbiter.model.ContractPath("must_occur[0]"), "Ilse keeps the promise she made in chapter 3", ie.stu.arbiter.model.ContractCategory.MUST_OCCUR,
        )
        val warnings = lint(mentions)
        assertEquals(1, warnings.size, warnings.toString())
        assertEquals(Severity.INFO, warnings.single().severity)
        assertTrue("add '(see 3)'" in warnings.single().message, warnings.single().message)
        val compared = mentions.copy(comparison = ie.stu.arbiter.model.Comparison(see = "3"))
        assertTrue(lint(compared).isEmpty())
    }
}
