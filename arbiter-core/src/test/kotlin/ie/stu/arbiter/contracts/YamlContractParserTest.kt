package ie.stu.arbiter.contracts

import ie.stu.arbiter.ContractParseException
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class YamlContractParserTest {

    @Test
    fun `parses simple must_occur list`() {
        val yaml = """
            must_occur:
              - "Character enters the room"
              - "Character speaks first line"
        """.trimIndent()

        val contracts = YamlContractParser.parse(yaml)

        assertEquals(2, contracts.size)
        assertEquals(ContractCategory.MUST_OCCUR, contracts[0].category)
        assertEquals("must_occur[0]", contracts[0].path.value)
        assertEquals("Character enters the room", contracts[0].description)
        assertEquals("must_occur[1]", contracts[1].path.value)
        assertEquals("Character speaks first line", contracts[1].description)
    }

    @Test
    fun `parses nested must_establish structure`() {
        val yaml = """
            must_establish:
              protagonist:
                - name: "Character's name introduced"
                - trait: "Character's main trait shown"
              world:
                - detail: "Key worldbuilding element"
        """.trimIndent()

        val contracts = YamlContractParser.parse(yaml)

        assertEquals(3, contracts.size)
        assertTrue(contracts.all { it.category == ContractCategory.MUST_ESTABLISH })

        val paths = contracts.map { it.path.value }
        assertTrue("must_establish.protagonist.name" in paths)
        assertTrue("must_establish.protagonist.trait" in paths)
        assertTrue("must_establish.world.detail" in paths)
    }

    @Test
    fun `parses must_not category`() {
        val yaml = """
            must_not:
              - exposition_dump: "No unfiltered blocks of world history"
              - "Purple prose"
        """.trimIndent()

        val contracts = YamlContractParser.parse(yaml)

        assertEquals(2, contracts.size)
        assertTrue(contracts.all { it.category == ContractCategory.MUST_NOT })
    }

    @Test
    fun `parses state_after with nested structure`() {
        val yaml = """
            state_after:
              protagonist:
                location: "At the tavern"
                emotional_state: "Hopeful but wary"
        """.trimIndent()

        val contracts = YamlContractParser.parse(yaml)

        assertEquals(2, contracts.size)
        assertTrue(contracts.all { it.category == ContractCategory.STATE_AFTER })

        val locationContract = contracts.find { it.path.value == "state_after.protagonist.location" }
        assertEquals("At the tavern", locationContract?.description)
    }

    @Test
    fun `parses must_achieve with key-value pairs`() {
        val yaml = """
            must_achieve:
              - hook: "First line earns the second"
              - pov_grounding: "World filtered through character perspective"
        """.trimIndent()

        val contracts = YamlContractParser.parse(yaml)

        assertEquals(2, contracts.size)
        assertTrue(contracts.all { it.category == ContractCategory.MUST_ACHIEVE })
    }

    @Test
    fun `handles empty yaml gracefully`() {
        val yaml = ""

        val contracts = YamlContractParser.parse(yaml)

        assertTrue(contracts.isEmpty())
    }

    @Test
    fun `parses complete example from CLAUDE md`() {
        val yaml = """
            must_establish:
              protagonist:
                - name: "Character's name introduced"
                - trait: "Description of trait to establish"
              world:
                - detail: "Specific worldbuilding element"

            must_occur:
              - "Description of event or plot beat"
              - "Another required occurrence"

            must_achieve:
              - hook: "First line earns the second"
              - pov_grounding: "World filtered through character perspective"

            must_not:
              - exposition_dump: "No unfiltered blocks of world history"
              - "Other constraint description"

            state_after:
              character_name:
                location: "Where they are"
                emotional_state: "How they feel"
        """.trimIndent()

        val contracts = YamlContractParser.parse(yaml)

        // Count by category
        val byCategory = contracts.groupBy { it.category }
        assertEquals(3, byCategory[ContractCategory.MUST_ESTABLISH]?.size)
        assertEquals(2, byCategory[ContractCategory.MUST_OCCUR]?.size)
        assertEquals(2, byCategory[ContractCategory.MUST_ACHIEVE]?.size)
        assertEquals(2, byCategory[ContractCategory.MUST_NOT]?.size)
        assertEquals(2, byCategory[ContractCategory.STATE_AFTER]?.size)
    }

    @Test
    fun `records format, file and line in each contract's origin`() {
        val yaml = """
            must_occur:
              - "Character enters the room"
              - "Character speaks first line"
        """.trimIndent()

        val contracts = YamlContractParser.parse(yaml, "chapters/01/contracts.yaml")

        assertTrue(contracts.all { it.origin?.format == ContractFormat.YAML })
        assertTrue(contracts.all { it.origin?.file == "chapters/01/contracts.yaml" })
        assertEquals(listOf(2, 3), contracts.map { it.origin?.line })
    }

    @Test
    fun `malformed yaml throws ContractParseException with file and line`() {
        val yaml = """
            must_occur:
              - "unterminated
            must_not: [
        """.trimIndent()

        val e = assertFailsWith<ContractParseException> { YamlContractParser.parse(yaml, "bad.yaml") }

        assertEquals("bad.yaml", e.file)
        assertTrue(e.line != null && e.line!! >= 1)
        assertTrue(e.message!!.contains("bad.yaml"))
    }

    @Test
    fun `v1 behaviour kept until CON fixes it - unknown top-level keys become MUST_ACHIEVE`() {
        // Documents finding F11 for the CON workstream; CON replaces this expectation with a warning.
        val contracts = YamlContractParser.parse("pacing:\n  - \"Keep it brisk\"")

        assertEquals(ContractCategory.MUST_ACHIEVE, contracts.single().category)
    }

    @Test
    fun `outline key maps to the OUTLINE category`() {
        val contracts = YamlContractParser.parse("outline:\n  - \"Renick leaves town\"")

        assertEquals(ContractCategory.OUTLINE, contracts.single().category)
    }
}
