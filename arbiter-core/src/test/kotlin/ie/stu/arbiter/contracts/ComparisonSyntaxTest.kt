package ie.stu.arbiter.contracts

import ie.stu.arbiter.book.Placement
import ie.stu.arbiter.model.Comparison
import ie.stu.arbiter.model.ContractCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `see`, `ask` and `decide` in chapter files (decision 1010), and `across` in book files (decision 1011). */
class ComparisonSyntaxTest {

    private fun md(text: String, file: String = "c.md") = MarkdownContractParser.read(text.trimIndent() + "\n", file)
    private fun yaml(text: String, file: String = "c.yaml") = YamlContractParser.read(text.trimIndent() + "\n", file)

    @Test
    fun `a trailing see in Markdown refers to other chapters and leaves the description`() {
        val content = md(
            """
            ## Must occur
            - Ilse keeps the promise she made to her brother (see 3)
            - The lighthouse is white with a red lamp room (see "The Ferry", 5)
              - ask: How is the lighthouse described?
              - decide: Is it described the same way?
            - Mara finds the letter
            """,
        )
        val (promise, lighthouse, letter) = content.contracts
        assertEquals("Ilse keeps the promise she made to her brother", promise.description)
        assertEquals(Comparison(see = "3"), promise.comparison)
        assertEquals("The lighthouse is white with a red lamp room", lighthouse.description)
        assertEquals(Comparison("\"The Ferry\", 5", "How is the lighthouse described?", "Is it described the same way?"), lighthouse.comparison)
        assertNull(letter.comparison)
        assertTrue(content.warnings.isEmpty(), content.warnings.toString())
    }

    @Test
    fun `ask without see in a chapter file is ignored with a warning`() {
        val content = md(
            """
            ## Must occur
            - Mara finds the letter
              - ask: Where is the letter?
            """,
        )
        assertNull(content.contracts.single().comparison)
        assertEquals("Mara finds the letter", content.contracts.single().description)
        assertEquals(listOf(ComparisonSyntax.QUESTIONS_WITHOUT_SEE), content.warnings.map { it.message })
    }

    @Test
    fun `a YAML map with text and see is one contract`() {
        val content = yaml(
            """
            must_occur:
              - Ilse keeps the promise she made to her brother
              - text: The lighthouse is white with a red lamp room
                see: [2, The Ferry]
                ask: How is the lighthouse described?
            must_establish:
              protagonist:
                text: kept as a path segment, as before
            """,
        )
        val paths = content.contracts.map { it.path.value }
        assertEquals(listOf("must_occur[0]", "must_occur[1]", "must_establish.protagonist.text"), paths)
        assertEquals(Comparison("2, The Ferry", "How is the lighthouse described?"), content.contracts[1].comparison)
        assertEquals("The lighthouse is white with a red lamp room", content.contracts[1].description)
    }

    @Test
    fun `across belongs in a book file`() {
        val markdown = md("## Across chapters\n- Orrin's limp is the same throughout\n## Must occur\n- Mara finds the letter")
        assertEquals(listOf("must_occur[0]"), markdown.contracts.map { it.path.value })
        assertEquals(listOf(ComparisonSyntax.ACROSS_IN_CHAPTER), markdown.warnings.map { it.message })
        val y = yaml("across:\n  - Orrin's limp is the same throughout\nmust_occur:\n  - Mara finds the letter")
        assertEquals(listOf("must_occur[0]"), y.contracts.map { it.path.value })
        assertEquals(listOf(ComparisonSyntax.ACROSS_IN_CHAPTER), y.warnings.map { it.message })
    }

    @Test
    fun `a Markdown book file reads across comparisons with their scope and references`() {
        val content = md(
            """
            ---
            book: true
            ---
            ## Across chapters
            - Captain Orrin's limp is described the same way throughout
            ### In 4 to 24
            - Ilse keeps the promise she made to her brother (see 3)
            ### Somewhere in 2 to 5
            - Not a scope
            ## Must occur
            - The forger is named (see 2)
            """,
            "book.md",
        )
        val book = content.book!!.contracts
        assertEquals(listOf("across[0]", "across[1]", "must_occur[0]"), book.map { it.contract.path.value })
        assertEquals(ContractCategory.ACROSS, book[0].contract.category)
        assertEquals(Placement.EVERYWHERE, book[0].placement)
        assertEquals("4 to 24", book[1].placement.selection.text)
        assertEquals(Comparison(see = "3"), book[1].contract.comparison)
        // `see` applies only to across in a book file; a placement under across is not a scope.
        assertNull(book[2].contract.comparison)
        assertEquals("The forger is named", book[2].contract.description)
        val messages = content.warnings.map { it.message }
        assertTrue(messages.any { it.startsWith("Heading 'Somewhere in 2 to 5' is ignored with its items") }, messages.toString())
        assertTrue(messages.any { "apply only to 'across' comparisons" in it }, messages.toString())
    }

    @Test
    fun `a YAML book file reads across comparisons and rejects placements on them`() {
        val content = yaml(
            """
            book: true
            across:
              - Captain Orrin's limp is described the same way throughout
              - text: Ilse keeps the promise she made to her brother
                in: 4..24
                see: 3
                decide: Is the promise kept?
              - text: Not a scope
                somewhere_in: 2..5
            must_occur:
              - text: The forger is named
                first_in: 6
                see: 2
            """,
            "book.yaml",
        )
        val book = content.book!!.contracts
        assertEquals(listOf("across[0]", "across[1]", "must_occur[0]"), book.map { it.contract.path.value })
        assertEquals(Comparison(see = "3", decide = "Is the promise kept?"), book[1].contract.comparison)
        assertEquals("4..24", book[1].placement.selection.text)
        assertNull(book[2].contract.comparison)
        val messages = content.warnings.map { it.message }
        assertTrue(messages.any { it == "Contract 'across[2]' ignored: ${BookFileReader.ACROSS_SCOPE}" }, messages.toString())
        assertTrue(messages.any { it.startsWith("'see' of 'must_occur[0]' ignored") }, messages.toString())
    }
}
