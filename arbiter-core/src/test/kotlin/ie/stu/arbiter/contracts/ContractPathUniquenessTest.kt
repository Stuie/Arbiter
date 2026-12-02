package ie.stu.arbiter.contracts

import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Plan §4 CON acceptance: no duplicate contract paths are possible, whatever the input. */
class ContractPathUniquenessTest {

    private fun assertUnique(contracts: List<Contract>, context: String) {
        val duplicates = contracts.groupBy { it.path }.filterValues { it.size > 1 }.keys
        assertTrue(duplicates.isEmpty(), "duplicate paths $duplicates in:\n$context")
    }

    /** Keys chosen to collide after normalization (`Renick`, `renick`, `RENICK!`) and with list syntax. */
    private val keys = listOf("name", "trait", "Renick", "renick", "RENICK!", "pov grounding", "pov_grounding", "a.b", "x[0]", "beat")

    private fun yamlNode(random: Random, depth: Int, indent: String, out: StringBuilder) {
        when (if (depth >= 3) 0 else random.nextInt(3)) {
            0 -> out.append(" \"text ${random.nextInt(1000)}\"\n")
            1 -> {
                out.append('\n')
                repeat(1 + random.nextInt(3)) {
                    out.append(indent).append("-")
                    if (random.nextBoolean()) {
                        out.append(" \"item ${random.nextInt(1000)}\"\n")
                    } else {
                        // a list item that is a map, possibly with the same key as its siblings (finding F06)
                        out.append(" \"").append(keys[random.nextInt(keys.size)]).append("\":")
                        yamlNode(random, depth + 1, "$indent    ", out)
                    }
                }
            }
            else -> {
                out.append('\n')
                keys.shuffled(random).take(1 + random.nextInt(3)).forEach { key ->
                    out.append(indent).append('"').append(key).append("\":")
                    yamlNode(random, depth + 1, "$indent  ", out)
                }
            }
        }
    }

    @Test
    fun `random YAML documents never produce duplicate paths`() {
        val random = Random(20261201)
        repeat(300) {
            val yaml = StringBuilder()
            for (category in ContractCategory.entries.shuffled(random).take(1 + random.nextInt(4))) {
                yaml.append(category.key).append(':')
                yamlNode(random, 0, "  ", yaml)
            }
            val content = YamlContractParser.read(yaml.toString())
            assertTrue(content.usable, "unexpected parse failure ${content.warnings} for:\n$yaml")
            assertUnique(content.contracts, yaml.toString())
        }
    }

    @Test
    fun `random Markdown checklists never produce duplicate paths`() {
        val random = Random(42)
        val headings = listOf("## Must occur", "## must_occur", "### Protagonist", "### protagonist", "#### Inner life", "## Must not", "## Notes", "## Pacing")
        repeat(300) {
            val md = StringBuilder()
            repeat(1 + random.nextInt(8)) {
                md.append(headings[random.nextInt(headings.size)]).append('\n')
                repeat(random.nextInt(4)) {
                    val prefix = if (random.nextBoolean()) "${keys[random.nextInt(keys.size)]}: " else ""
                    md.append("- ").append(prefix).append("item ").append(random.nextInt(100)).append('\n')
                    if (random.nextInt(4) == 0) md.append("  - detail\n")
                }
            }
            assertUnique(MarkdownContractParser.read(md.toString()).contracts, md.toString())
        }
    }

    @Test
    fun `a repeated category heading continues its list instead of restarting it`() {
        val contracts = MarkdownContractParser.read("## Must occur\n- a\n## Must not\n- b\n## must_occur\n- c\n").contracts

        assertEquals(listOf("must_occur[0]", "must_not[0]", "must_occur[1]"), contracts.map { it.path.value })
    }

    @Test
    fun `merged sets from many overlapping files stay unique`() {
        val random = Random(7)
        repeat(100) {
            val parts = (1..4).map { file ->
                val md = buildString {
                    append("## Must occur\n")
                    repeat(random.nextInt(4)) { append("- beat ").append(it).append('\n') }
                    append("## State after\n")
                    repeat(random.nextInt(3)) { append("- ").append(keys[random.nextInt(keys.size)]).append(": state\n") }
                }
                val content = MarkdownContractParser.read(md, "f$file.md")
                ContractSet(content.contracts, content.warnings, listOf("f$file.md"))
            }
            val merged = ContractMerger.merge(parts)
            assertUnique(merged.contracts, parts.toString())
            val dropped = parts.sumOf { it.contracts.size } - merged.contracts.size
            assertEquals(dropped, merged.warnings.count { it.severity == Severity.ERROR })
        }
    }
}
