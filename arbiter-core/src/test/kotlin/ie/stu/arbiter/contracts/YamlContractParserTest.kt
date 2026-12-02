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

class YamlContractParserTest {

    private fun paths(yaml: String) = YamlContractParser.read(yaml).contracts.map { it.path.value }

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
    fun `list-of-maps items carry their index so paths are unique (F06)`() {
        val yaml = """
            must_occur:
              - beat: "Renick finds the letter"
              - beat: "Renick burns the letter"
              - "Mara leaves"
            must_establish:
              protagonist:
                - name: "Character's name introduced"
                - trait: "Character's main trait shown"
                - trait: "A second trait"
              world:
                - detail: "Key worldbuilding element"
        """.trimIndent()

        val contracts = YamlContractParser.read(yaml).contracts

        assertEquals(
            listOf(
                "must_occur[0].beat", "must_occur[1].beat", "must_occur[2]",
                "must_establish.protagonist[0].name", "must_establish.protagonist[1].trait",
                "must_establish.protagonist[2].trait", "must_establish.world[0].detail",
            ),
            contracts.map { it.path.value },
        )
        assertEquals(contracts.size, contracts.map { it.path }.toSet().size)
    }

    @Test
    fun `a list item map with several keys gives one contract per key`() {
        assertEquals(
            listOf("must_occur[0].beat", "must_occur[0].where", "must_occur[1]"),
            paths("must_occur:\n  - beat: \"x\"\n    where: \"y\"\n  - \"z\"\n"),
        )
    }

    @Test
    fun `nested lists and maps`() {
        val yaml = """
            state_after:
              renick:
                location: "At the tavern"
                knowledge:
                  - "The letter is forged"
                  - "Mara lied"
                emotional_state: "Hopeful but wary"
            must_occur:
              - - "inner a"
                - "inner b"
        """.trimIndent()

        assertEquals(
            listOf(
                "state_after.renick.location", "state_after.renick.knowledge[0]", "state_after.renick.knowledge[1]",
                "state_after.renick.emotional_state", "must_occur[0][0]", "must_occur[0][1]",
            ),
            paths(yaml),
        )
    }

    @Test
    fun `map keys are normalized into path segments`() {
        val yaml = """
            must_achieve:
              - POV grounding: "World filtered through Renick"
              - pov-voice: "Dry humour"
            state_after:
              Renick Val:
                location: "North road"
        """.trimIndent()

        assertEquals(
            listOf("must_achieve[0].pov_grounding", "must_achieve[1].pov_voice", "state_after.renick_val.location"),
            paths(yaml),
        )
    }

    @Test
    fun `unknown top-level keys warn with a suggestion and are skipped (F11)`() {
        val content = YamlContractParser.read(
            "must_ocur:\n  - \"Typo category\"\npacing:\n  - \"Keep it brisk\"\nmust_not:\n  - \"No exposition dump\"\n",
            "c.yaml",
        )

        assertEquals(listOf("must_not[0]"), content.contracts.map { it.path.value })
        assertEquals(2, content.warnings.size)
        val (typo, unknown) = content.warnings
        assertEquals(Severity.WARNING, typo.severity)
        assertEquals("c.yaml", typo.file)
        assertEquals(1, typo.line)
        assertTrue("did you mean 'must_occur'" in typo.message, typo.message)
        assertEquals(3, unknown.line)
        assertTrue("'pacing'" in unknown.message && "must_establish" in unknown.message, unknown.message)
        assertFalse("did you mean" in unknown.message)
    }

    @Test
    fun `category keys match case- and punctuation-insensitively`() {
        val contracts = YamlContractParser.read("Must Not:\n  - \"No dump\"\nMUST-OCCUR:\n  - \"x\"\n").contracts

        assertEquals(listOf("must_not[0]", "must_occur[0]"), contracts.map { it.path.value })
        assertEquals(listOf(ContractCategory.MUST_NOT, ContractCategory.MUST_OCCUR), contracts.map { it.category })
    }

    @Test
    fun `reserved keys are ignored and chapter is the declaration`() {
        val content = YamlContractParser.read(
            """
            chapter: ch-musykuvn-8x5a
            title: "The forged letter"
            meta:
              author: someone
            notes: |
              Free text the author keeps here.
            must_occur:
              - "Renick finds the letter"
            """.trimIndent(),
        )

        assertEquals(ChapterDeclaration("ch-musykuvn-8x5a", 1), content.chapter)
        assertEquals(listOf("must_occur[0]"), content.contracts.map { it.path.value })
        assertTrue(content.warnings.isEmpty(), content.warnings.toString())
    }

    @Test
    fun `numeric chapter declarations keep their text`() {
        assertEquals("3", YamlContractParser.read("chapter: 3\n").chapter?.value)
        assertEquals("03", YamlContractParser.read("chapter: \"03\"\n").chapter?.value)
    }

    @Test
    fun `an empty or structured chapter key warns and declares nothing`() {
        val empty = YamlContractParser.read("chapter:\nmust_occur:\n  - \"x\"\n")
        assertNull(empty.chapter)
        assertEquals(Severity.WARNING, empty.warnings.single().severity)
        assertTrue("is empty" in empty.warnings.single().message)

        val list = YamlContractParser.read("chapter: [1, 2]\n")
        assertNull(list.chapter)
        assertTrue("single chapter id" in list.warnings.single().message)
    }

    @Test
    fun `empty leaves warn with their path and line`() {
        val content = YamlContractParser.read(
            "must_occur:\n  - \"\"\n  - \"Real one\"\n  -\nmust_establish:\n  name:\n",
            "c.yaml",
        )

        assertEquals(listOf("must_occur[1]"), content.contracts.map { it.path.value })
        assertEquals(
            listOf("Empty contract 'must_occur[0]' ignored", "Empty contract 'must_occur[2]' ignored", "Empty contract 'must_establish.name' ignored"),
            content.warnings.map { it.message },
        )
        assertTrue(content.warnings.all { it.severity == Severity.WARNING && it.file == "c.yaml" })
        assertEquals(2, content.warnings[0].line)
    }

    @Test
    fun `a category with no contracts is INFO`() {
        val content = YamlContractParser.read("must_not:\nmust_occur: []\n")

        assertTrue(content.contracts.isEmpty())
        assertEquals(listOf(Severity.INFO, Severity.INFO), content.warnings.map { it.severity })
        assertEquals(listOf(1, 2), content.warnings.map { it.line })
    }

    @Test
    fun `handles empty yaml gracefully`() {
        assertTrue(YamlContractParser.parse("").isEmpty())
        assertEquals(ContractFileContent.EMPTY, YamlContractParser.read("# just a comment\n"))
        assertEquals(ContractFileContent.EMPTY, YamlContractParser.read("~\n"))
    }

    @Test
    fun `parses complete example from CLAUDE md`() {
        val contracts = YamlContractParser.read(resource("contracts/claude-md-example.yaml"), "contracts.yaml").contracts

        assertEquals(
            listOf(
                "must_establish.protagonist[0].name",
                "must_establish.protagonist[1].trait",
                "must_establish.world[0].detail",
                "must_occur[0]",
                "must_occur[1]",
                "must_achieve[0].hook",
                "must_achieve[1].pov_grounding",
                "must_not[0].exposition_dump",
                "must_not[1]",
                "state_after.character_name.location",
                "state_after.character_name.knowledge[0]",
                "state_after.character_name.emotional_state",
            ),
            contracts.map { it.path.value },
        )
        val byCategory = contracts.groupingBy { it.category }.eachCount()
        assertEquals(3, byCategory[ContractCategory.MUST_ESTABLISH])
        assertEquals(2, byCategory[ContractCategory.MUST_OCCUR])
        assertEquals(2, byCategory[ContractCategory.MUST_ACHIEVE])
        assertEquals(2, byCategory[ContractCategory.MUST_NOT])
        assertEquals(3, byCategory[ContractCategory.STATE_AFTER])
        assertEquals("First line earns the second", contracts.single { it.path.value == "must_achieve[0].hook" }.description)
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
    fun `block scalars keep their text, trimmed`() {
        val contract = YamlContractParser.read("must_occur:\n  - |\n    Renick finds\n    the letter\n").contracts.single()

        assertEquals("Renick finds\nthe letter", contract.description)
        assertEquals(2, contract.origin?.line)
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
    fun `read never throws - malformed yaml is an unusable file with an ERROR and a sniffed chapter`() {
        val content = YamlContractParser.read("chapter: ch-2  # the storm\nmust_occur:\n  - \"unterminated\nmust_not: [\n", "bad.yaml")

        assertFalse(content.usable)
        assertTrue(content.contracts.isEmpty())
        val error = content.warnings.single()
        assertEquals(Severity.ERROR, error.severity)
        assertEquals("bad.yaml", error.file)
        assertTrue(error.message.startsWith("Malformed YAML"), error.message)
        assertEquals(ChapterDeclaration("ch-2", 1), content.chapter)
    }

    @Test
    fun `duplicate keys are malformed`() {
        val content = YamlContractParser.read("must_occur:\n  - \"a\"\nmust_occur:\n  - \"b\"\n")

        assertFalse(content.usable)
        assertEquals(Severity.ERROR, content.warnings.single().severity)
    }

    @Test
    fun `a document that is not a map is an ERROR`() {
        val content = YamlContractParser.read("- \"Renick finds the letter\"\n", "list.yaml")

        assertFalse(content.usable)
        assertTrue("must be a map of categories" in content.warnings.single().message)
        assertFailsWith<ContractParseException> { YamlContractParser.parse("- \"x\"\n", "list.yaml") }
    }

    @Test
    fun `keys that normalize to the same path keep the first and report an ERROR`() {
        val content = YamlContractParser.read("state_after:\n  Renick:\n    location: \"a\"\n  renick:\n    location: \"b\"\n", "c.yaml")

        assertEquals(listOf("a"), content.contracts.map { it.description })
        val error = content.warnings.single()
        assertEquals(Severity.ERROR, error.severity)
        assertEquals(5, error.line)
        assertTrue("Duplicate contract path 'state_after.renick.location'" in error.message, error.message)
        assertTrue("c.yaml:3" in error.message, error.message)
        assertTrue(content.usable)
    }

    @Test
    fun `outline key maps to the OUTLINE category`() {
        val contracts = YamlContractParser.parse("outline:\n  - \"Renick leaves town\"")

        assertEquals(ContractCategory.OUTLINE, contracts.single().category)
    }

    @Test
    fun `scalar values that are not strings become text`() {
        assertEquals(listOf("42", "true"), YamlContractParser.read("must_occur:\n  - 42\n  - true\n").contracts.map { it.description })
    }
}

/** Reads a test resource as UTF-8 text. */
internal fun resource(name: String): String =
    requireNotNull(YamlContractParserTest::class.java.classLoader.getResource(name)) { "missing resource $name" }.readText()
