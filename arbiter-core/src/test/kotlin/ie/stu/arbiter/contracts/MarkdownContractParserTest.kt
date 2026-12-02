package ie.stu.arbiter.contracts

import ie.stu.arbiter.ContractParseException
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarkdownContractParserTest {

    private fun read(md: String, file: String? = "c.md") = MarkdownContractParser.read(md.trimIndent() + "\n", file)

    private fun pathsAndDescriptions(md: String) = read(md).contracts.map { it.path.value to it.description }

    @Test
    fun `parses the plan's example checklist`() {
        val content = MarkdownContractParser.read(resource("contracts/equivalent/chapter.md"), "chapter.md")

        assertEquals(ChapterDeclaration("ch-musykuvn-8x5a", 2), content.chapter)
        assertEquals(
            listOf(
                "must_establish[0]" to "Renick's name",
                "must_establish[1].trait" to "stubborn but fair",
                "must_occur[0]" to "Renick finds the forged letter",
                "must_occur[1]" to "Mara refuses to help: she owes the guild money; she says so out loud",
                "must_not[0]" to "Exposition dump about the war",
                "state_after[0].renick" to "in the tavern; knows the letter is forged",
                "outline[0]" to "Renick leaves town before dawn",
            ),
            content.contracts.map { it.path.value to it.description },
        )
        assertTrue(content.warnings.isEmpty(), content.warnings.toString())
        assertTrue(content.contracts.all { it.origin?.format == ContractFormat.MARKDOWN && it.origin?.file == "chapter.md" })
        assertEquals(listOf(5, 6, 8, 9, 13, 15, 17), content.contracts.map { it.origin?.line })
    }

    @Test
    fun `headings match categories case- and punctuation-insensitively`() {
        val contracts = read(
            """
            # Must not
            - a thing to avoid here
            ## must_occur
            - an event happens here
            ### MUST NOT:
            - another thing to avoid
            #### State-After
            - Renick: north road
            """,
        ).contracts

        assertEquals(
            listOf(ContractCategory.MUST_NOT, ContractCategory.MUST_OCCUR, ContractCategory.MUST_NOT, ContractCategory.STATE_AFTER),
            contracts.map { it.category },
        )
        assertEquals(listOf("must_not[0]", "must_occur[0]", "must_not[1]", "state_after[0].renick"), contracts.map { it.path.value })
    }

    @Test
    fun `checkbox markers are stripped and ordered lists count as items`() {
        assertEquals(
            listOf("must_occur[0]" to "Unchecked", "must_occur[1]" to "Checked", "must_occur[2]" to "Upper", "must_occur[3]" to "Numbered", "must_occur[4]" to "Paren"),
            pathsAndDescriptions(
                """
                ## Must occur
                - [ ] Unchecked
                * [x] Checked
                + [X] Upper
                1. Numbered
                2) Paren
                """,
            ),
        )
    }

    @Test
    fun `nested bullets become details of their parent`() {
        assertEquals(
            listOf(
                "must_occur[0]" to "Mara refuses: she owes money; she is scared",
                "must_occur[1]" to "Renick's traits: stubborn; fair",
                "must_occur[2].beat" to "the letter: forged",
                "must_occur[3]" to "only children here",
            ),
            pathsAndDescriptions(
                """
                ## Must occur
                - Mara refuses
                  - she owes money
                    - she is scared
                - Renick's traits:
                  - [ ] stubborn
                  - fair
                - beat: the letter
                    1. forged
                -
                  - only children here
                """,
            ),
        )
    }

    @Test
    fun `continuation lines join their item`() {
        assertEquals(
            listOf("must_occur[0]" to "Renick finds the letter and reads it twice", "must_occur[1]" to "Mara leaves: through the back door"),
            pathsAndDescriptions(
                """
                ## Must occur
                - Renick finds the letter
                and reads it twice
                - Mara leaves
                  - through the back
                    door
                """,
            ),
        )
    }

    @Test
    fun `key prefixes - single word, optional emphasis, colon then space`() {
        assertEquals(
            listOf(
                "must_achieve[0].hook" to "First line earns the second",
                "must_achieve[1].pov_grounding" to "Filtered through Renick",
                "must_achieve[2].voice" to "Dry",
                "must_achieve[3]" to "Mara says: leave now",
                "must_achieve[4]" to "See http://example.com for the style",
                "must_achieve[5]" to "Meet at 10:30 sharp",
            ),
            pathsAndDescriptions(
                """
                ## Must achieve
                - hook: First line earns the second
                - **POV_grounding**: Filtered through Renick
                - **voice:** Dry
                - Mara says: leave now
                - See http://example.com for the style
                - Meet at 10:30 sharp
                """,
            ),
        )
    }

    @Test
    fun `sub-headings become path segments like YAML map keys`() {
        assertEquals(
            listOf(
                "must_establish[0]",
                "must_establish.protagonist[0].name",
                "must_establish.protagonist.inner_life[0]",
                "must_establish.world[0]",
                "must_establish.protagonist[1]",
                "must_occur[0]",
            ),
            read(
                """
                ## Must establish
                - Direct item
                ### Protagonist
                - name: Renick
                #### Inner life
                - Fear of debt
                ### World
                - The salt flats
                ### protagonist
                - Continues the protagonist list
                ## Must occur
                - Back at category level
                """,
            ).contracts.map { it.path.value },
        )
    }

    @Test
    fun `unknown headings warn with a suggestion and their items are skipped`() {
        val content = read(
            """
            ## Must ocur
            - typo section item
              - and its detail
            ## Pacing
            - unknown section item
            ## Must occur
            - real item
            """,
        )

        assertEquals(listOf("must_occur[0]"), content.contracts.map { it.path.value })
        assertEquals(2, content.warnings.size)
        assertTrue("did you mean 'must_occur'" in content.warnings[0].message, content.warnings[0].message)
        assertEquals(1, content.warnings[0].line)
        assertTrue("'Pacing'" in content.warnings[1].message)
        assertEquals(4, content.warnings[1].line)
        assertTrue(content.warnings.all { it.severity == Severity.WARNING && it.file == "c.md" })
    }

    @Test
    fun `reserved headings are ignored silently, including inside a category`() {
        val content = read(
            """
            ## Notes
            - a note, not a contract
            ### Deeper notes
            - still ignored
            ## Must occur
            - first
            ### Notes
            - ignored note inside the category
            ### Second part
            - second
            """,
        )

        assertEquals(listOf("must_occur[0]", "must_occur.second_part[0]"), content.contracts.map { it.path.value })
        assertTrue(content.warnings.isEmpty(), content.warnings.toString())
    }

    @Test
    fun `the first heading may be a document title`() {
        val content = read(
            """
            # Chapter 3: The Storm
            Some introduction for the author.
            ## Must occur
            - the storm breaks
            """,
        )

        assertEquals(listOf("must_occur[0]"), content.contracts.map { it.path.value })
        assertTrue(content.warnings.isEmpty(), content.warnings.toString())
    }

    @Test
    fun `stray text and orphan items warn once per paragraph or section`() {
        val content = read(
            """
            - orphan before any category
            - another orphan
            ## Must occur
            These are the beats:
            more of the same paragraph
            - the beat

            A trailing paragraph.
            """,
        )

        assertEquals(listOf("must_occur[0]"), content.contracts.map { it.path.value })
        assertEquals(
            listOf(1 to "List item outside any contract category heading ignored", 4 to "Text that is not a list item ignored (each contract is one list item)", 8 to "Text that is not a list item ignored (each contract is one list item)"),
            content.warnings.map { it.line to it.message },
        )
    }

    @Test
    fun `empty items warn and still take their index`() {
        val content = read(
            """
            ## Must occur
            - [ ]
            - real
            - trait:
            """,
        )

        assertEquals(listOf("must_occur[1]"), content.contracts.map { it.path.value })
        assertEquals(
            listOf("Empty contract 'must_occur[0]' ignored", "Empty contract 'must_occur[2].trait' ignored"),
            content.warnings.map { it.message },
        )
        assertEquals(listOf(2, 4), content.warnings.map { it.line })
    }

    @Test
    fun `comments, code blocks and thematic breaks are ignored`() {
        val content = read(
            """
            ## Must occur
            <!-- - commented out item -->
            - kept <!-- inline comment --> item
            <!--
            - multi-line
            -->
            ```
            - code, not a contract
            ```
            ---
            * * *
            - last
            """,
        )

        assertEquals(listOf("kept  item", "last"), content.contracts.map { it.description })
        assertEquals(listOf(3, 12), content.contracts.map { it.origin?.line })
        assertTrue(content.warnings.isEmpty(), content.warnings.toString())
    }

    @Test
    fun `front matter - chapter as number, reserved keys, other tools' keys, typos`() {
        val content = read(
            """
            ---
            chapter: 3
            title: The Storm
            tags: [draft]
            chaptre: 4
            ---
            ## Must occur
            - x y z
            """,
        )

        assertEquals(ChapterDeclaration("3", 2), content.chapter)
        val warning = content.warnings.single()
        assertEquals(5, warning.line)
        assertTrue("did you mean 'chapter'" in warning.message, warning.message)
        assertEquals(8, content.contracts.single().origin?.line)
    }

    @Test
    fun `no front matter means no declaration`() {
        assertNull(read("## Must occur\n- x").chapter)
    }

    @Test
    fun `an empty chapter in front matter warns`() {
        val content = read("---\nchapter:\n---\n## Must occur\n- x")
        assertNull(content.chapter)
        assertTrue("is empty" in content.warnings.single().message)
    }

    @Test
    fun `unclosed front matter warns and the file is read as Markdown`() {
        val content = read("---\nchapter: 3\n## Must occur\n- x")

        assertNull(content.chapter)
        assertEquals(listOf("must_occur[0]"), content.contracts.map { it.path.value })
        assertEquals(1, content.warnings.first().line)
        assertTrue("never closed" in content.warnings.first().message)
    }

    @Test
    fun `malformed front matter makes the file unusable but keeps the sniffed chapter`() {
        val content = read("---\nchapter: ch-2\ntitle: [unterminated\n---\n## Must occur\n- x")

        assertFalse(content.usable)
        assertTrue(content.contracts.isEmpty())
        assertEquals(Severity.ERROR, content.warnings.single().severity)
        assertTrue(content.warnings.single().message.startsWith("Malformed front matter"))
        assertEquals(ChapterDeclaration("ch-2", 2), content.chapter)
        assertFailsWith<ContractParseException> { MarkdownContractParser.parse("---\nchapter: [\n---\n", "bad.md") }
    }

    @Test
    fun `parse returns contracts and handles CRLF and BOM`() {
        val contracts = MarkdownContractParser.parse("﻿## Must occur\r\n- first\r\n- second\r\n")

        assertEquals(listOf("first", "second"), contracts.map { it.description })
        assertEquals(listOf(2, 3), contracts.map { it.origin?.line })
    }

    @Test
    fun `an empty file has nothing`() {
        assertEquals(ContractFileContent.EMPTY, MarkdownContractParser.read(""))
    }
}
